# Milestone F — Production Remote-Sync Migration Review Package

**Status:** REVIEW ONLY — **DO NOT EXECUTE**  
**Migration under review:** [`20261204000000_chiroot_tv_remote_sync.sql`](../migrations/20261204000000_chiroot_tv_remote_sync.sql)  
**Exact SQL diff:** [`PHASE_F_REMOTE_SYNC_MIGRATION.diff`](PHASE_F_REMOTE_SYNC_MIGRATION.diff)  
**Protocol source:** [`SYNC_PROTOCOL.md`](SYNC_PROTOCOL.md)  
**Existing review:** [`MIGRATION_REVIEW.md`](MIGRATION_REVIEW.md)  
**Date:** 2026-12-08

No migration, policy, publication, function, table, or production data has been changed while preparing this package.

## 1. Executive decision summary

The migration is additive: it introduces only new `tv_*` tables, indexes, RLS policies, triggers, two RPCs, and Realtime publication memberships. It does not alter the existing Chiroot music, playlist, auth, profile, storage, or QR-login objects.

**Cross-account authorization is strong in the proposed SQL:** policies consistently constrain rows to `auth.uid()` and the command insert policy additionally requires a matching active phone device and active grant.

**Important approval finding — TV-only authority is not fully enforceable by the current RLS policy.** A TV and a paired phone authenticate with the same account JWT. Therefore, the current `tv_sessions_update_own` policy permits *any authenticated device of that owner* to update the session row directly. The protocol tells the phone never to do so, but this is an application convention rather than a database-enforced device boundary.

The same account-level limitation also means a phone can call the current heartbeat RPC for an owned TV device id. It cannot access another account's TV, but it can spoof the owned TV's heartbeat.

**Recommendation:** do not approve deployment as an unconditional production authorization until the owner explicitly accepts this same-account limitation or authorizes a revised device-authentication design. No revision is made in this package; the SQL diff is the exact existing proposal, unchanged.

## 2. Exact migration diff

The companion [`PHASE_F_REMOTE_SYNC_MIGRATION.diff`](PHASE_F_REMOTE_SYNC_MIGRATION.diff) is the complete, line-for-line unified diff from an empty schema migration file to the exact SQL proposal in this repository. It contains all 391 SQL lines, without omissions or generated substitutions. The reviewed source SHA-256 is `99ab1efabbbcd0c680d6ae2107500ec294c58b96461d35068caa7370e1fde7af`.

The migration performs:

1. `create extension if not exists pgcrypto`.
2. Creates `public.tv_devices`, `public.tv_sessions`, `public.tv_remote_grants`, and `public.tv_commands`.
3. Adds indexes, enables RLS, and defines policies only for those new tables.
4. Creates the `tv_touch_updated_at` trigger function, `tv_pair_remote` RPC, and `tv_device_heartbeat` RPC.
5. Adds `tv_sessions`, `tv_devices`, and `tv_commands` to the `supabase_realtime` publication if absent.

It contains no `ALTER` of existing application tables, no mutation of existing RLS policies, no storage changes, and no migration of current data.

## 3. Tables, relationships, constraints, and indexes

| Object | Ownership/relationships | Constraints and indexes | Operational role |
|---|---|---|---|
| `tv_devices` | `user_id → auth.users(id) ON DELETE CASCADE` | PK `id`; `device_kind IN ('tv','phone')`; label length 1–80; optional 64-char hex nonce hash; index `(user_id, device_kind, created_at DESC)` | Registered TV or phone device; stores pairing nonce hash, heartbeat, and revocation timestamp. |
| `tv_sessions` | `tv_device_id → tv_devices ON DELETE CASCADE`; `user_id → auth.users ON DELETE CASCADE` | PK `id`; `UNIQUE(tv_device_id)`; state/repeat/volume checks; index `(user_id, updated_at DESC)` | One current, TV-authoritative playback snapshot: metadata, position, queue, state version, and last applied command. |
| `tv_remote_grants` | TV id and phone id each FK to `tv_devices`; `user_id → auth.users ON DELETE CASCADE` | PK `id`; `UNIQUE(tv_device_id, phone_device_id)`; `CHECK(tv_device_id <> phone_device_id)`; index `(phone_device_id, revoked_at)` | Owner-account pairing grant, soft-revoked by `revoked_at`. |
| `tv_commands` | `session_id → tv_sessions ON DELETE CASCADE`; `sender_device_id → tv_devices ON DELETE CASCADE` | PK `id`; command length 1–40; append-only by absence of UPDATE/DELETE policies; index `(session_id, created_at DESC)` | Phone-to-TV command log with idempotency id, expected state version, and JSON arguments. |

All foreign-key cascades affect only new `tv_*` rows when an owning user/device/session is deleted. No existing playlist/song relationship is referenced or changed.

## 4. RLS operation matrix

`Owner` below means a client with `auth.uid() = row.user_id`. The database has no independent TV-versus-phone credential; a device is identified by a row id but both device kinds share the owner's JWT.

| Table / operation | Anonymous | Different authenticated account | Owner TV client | Owner phone client | Database-enforced conditions |
|---|---|---|---|---|---|
| `tv_devices` SELECT | Denied | Denied | Allowed | Allowed | `user_id = auth.uid()` |
| `tv_devices` INSERT | Denied | Denied | Allowed | Allowed | `user_id = auth.uid()` |
| `tv_devices` UPDATE/revoke | Denied | Denied | Allowed | Allowed | Existing/new row owner only; no DELETE policy |
| `tv_sessions` SELECT | Denied | Denied | Allowed | Allowed | `user_id = auth.uid()` |
| `tv_sessions` INSERT | Denied | Denied | Allowed for active owned TV device | Can insert if it supplies an active owned TV device id | Owner + `tv_devices.device_kind='tv'` + not revoked |
| `tv_sessions` UPDATE | Denied | Denied | Allowed | **Also allowed — material limitation** | `user_id = auth.uid()` only; no `device_kind` proof in JWT/RLS |
| `tv_sessions` DELETE | Denied | Denied | Denied | Denied | No DELETE policy |
| `tv_remote_grants` SELECT | Denied | Denied | Allowed | Allowed | `user_id = auth.uid()` |
| `tv_remote_grants` INSERT | Denied | Denied directly | Denied directly | Denied directly | Only `tv_pair_remote` is intended to insert |
| `tv_remote_grants` UPDATE/revoke | Denied | Denied | Allowed | Allowed | `user_id = auth.uid()` |
| `tv_commands` SELECT | Denied | Denied | Allowed for own session | Allowed for own session | Session exists with `user_id = auth.uid()` |
| `tv_commands` INSERT | Denied | Denied | Denied unless it represents a valid phone device | Allowed only with an active paired phone device | Same-account session + active owned `phone` device + active grant for target TV |
| `tv_commands` UPDATE/DELETE | Denied | Denied | Denied | Denied | No UPDATE/DELETE policy; append-only |

### Paired-device conclusion

A random unauthenticated caller and another account cannot read a session, pair, heartbeat, or insert a command. A same-account phone must possess a valid active device row and active grant to insert a command. However, direct session-update and heartbeat spoofing remain same-account application-trust limitations as noted above.

## 5. RPC authorization analysis

### `tv_pair_remote(p_tv_device_id, p_pair_nonce, p_phone_device_id, p_phone_label)`

Database checks, in order:

1. Requires `auth.uid()`; anonymous callers receive an `unauthorized` JSON result.
2. Requires a non-null TV id and a nonce length from 16 to 128 characters.
3. Hashes the raw nonce with SHA-256; only the hash is stored at rest.
4. Locks (`FOR UPDATE`) an active TV device belonging to that authenticated account and requiring `device_kind='tv'`.
5. Requires matching nonce hash and unexpired `pair_expires_at`.
6. Clears the nonce hash and expiry before creating/reviving a grant, making the nonce single-use.
7. Reuses an owner phone device only when its id and kind match; otherwise creates a new phone device row.
8. Upserts the TV/phone grant, clearing its `revoked_at` state when re-pairing.
9. Finds or creates the single TV session.
10. Is `SECURITY DEFINER`, has a fixed `search_path`, is granted only to `authenticated`, and explicitly revoked from `anon` and `public`.

**Review note:** the reused `p_phone_device_id` query does not require `revoked_at IS NULL`. The subsequent command policy still blocks a revoked phone, but the RPC can return a successful pairing result that references such a phone. A future revised migration should decide whether re-pairing is allowed to reactivate that device explicitly or should require a fresh phone row.

### `tv_device_heartbeat(p_device_id)`

Database checks:

1. Requires authenticated `auth.uid()` and non-null device id.
2. Updates only an owned, non-revoked device row.
3. Returns a JSON `ok` flag based on whether a row was updated.
4. Is `SECURITY DEFINER`, has fixed `search_path`, is granted only to `authenticated`, and revoked from `anon`/`public`.

**Review note:** it does not assert `device_kind='tv'`, nor can it cryptographically prove which same-account device originated the request. Thus a phone can heartbeat an owned TV row. Cross-account heartbeats remain denied.

### Remote-command authorization (`INSERT public.tv_commands`)

The SQL policy enforces all three conditions atomically:

1. The targeted session belongs to `auth.uid()`.
2. `sender_device_id` is an owned, active device whose `device_kind='phone'`.
3. An active `tv_remote_grants` row connects that phone device to the TV owning the target session.

There is no direct command RPC. The client inserts through PostgREST under its own user JWT; RLS evaluates the three checks. `cmd_id` is the table primary key and must be persisted/processed by the TV as the idempotency key.

## 6. Ownership, expiry, revocation, and unauthorized access

| Concern | Existing proposal behavior | Review assessment |
|---|---|---|
| Cross-account ownership | Every policy/RPC derives access from `auth.uid()` | Enforced by database/RLS. |
| Pairing nonce | SHA-256 hash only; 5-minute expiry by protocol; single-use wipe in pairing RPC | Stronger than storing raw nonce; same-account QR recipient can pair during validity. |
| Command staleness | Protocol directs TV to ignore commands older than 10 seconds and duplicate `last_cmd_id` | **Application-enforced**; no SQL trigger/check validates age or deduplicates execution. |
| Remote revocation | `tv_remote_grants.revoked_at`; command INSERT requires active grant | Future commands denied. Existing command rows remain audit history. |
| Device revocation | `tv_devices.revoked_at`; command INSERT requires active phone device | Future command inserts denied; cascades preserve existing semantics only on actual deletion. |
| Session expiry | No `expires_at` / TTL column is defined for `tv_sessions` or grants | Requires an explicit product retention/cleanup decision before approval. |
| Disconnect/reconnect | Heartbeat updates `last_seen_at`; protocol uses 60-second online threshold and re-fetches session after reconnect | Connectivity status is advisory; playback remains local on TV. |
| Unauthorized Realtime | RLS controls rows visible via Postgres Changes | Cross-account rows should not be delivered; same-account scope remains as above. |

## 7. Realtime publication and subscription security

The proposed SQL adds only `tv_sessions`, `tv_devices`, and `tv_commands` to `supabase_realtime`; it does not expose old tables.

Clients subscribe through Postgres Changes with the publishable key plus their own authenticated JWT. The channel itself is not a custom privileged broadcast channel; row visibility relies on the table RLS policies.

Proposed filters from `SYNC_PROTOCOL.md` are:

- TV/phone session state: `UPDATE tv_sessions`, `id=eq.<session_id>`.
- TV command intake: `INSERT tv_commands`, `session_id=eq.<session_id>`.
- Device status: `UPDATE tv_devices`, constrained to the own device/user.

Security properties:

- Anonymous callers have no SELECT/INSERT policies for these tables.
- Another user account cannot subscribe to owner rows through RLS.
- A phone cannot insert commands without both active phone-device and grant rows.
- Publication membership does not itself grant database access.

Caveat: Realtime authorization inherits the same-account device-authority limitation of the table policies. It does not turn the device id into a secret or a separate credential.

## 8. Pairing and command lifecycle (per `SYNC_PROTOCOL.md`)

### Pairing

1. TV creates an owned `tv_devices` row and generates a 32-byte random raw nonce.
2. TV stores only its SHA-256 hash plus a five-minute expiry on that device row.
3. TV displays `chiroot-remote:v1:<tv_device_id>:<raw_nonce>` as a QR payload.
4. A phone already signed in to the same Chiroot account scans it and calls `tv_pair_remote`.
5. The RPC validates account ownership, device kind, nonce hash, and expiry under a row lock.
6. The RPC wipes the nonce, creates/reuses the phone device, upserts the grant, and creates/returns the TV session.
7. The phone subscribes to the returned session state. The TV starts/reconciles its session subscription.

### Command

1. Phone reads the latest `tv_sessions.version` and creates a UUID command id.
2. Phone inserts an append-only `tv_commands` row with session id, phone device id, command, arguments, and `version_expect`.
3. RLS validates owner account, active phone device, and active grant before insertion.
4. TV receives the matching Realtime INSERT, rejects duplicate ids and stale commands, and validates arguments.
5. TV alone applies the operation to existing `MusicPlayerManager` / Media3. It does not create another player.
6. TV updates the single session snapshot only after applying the command, increments version when state changed, and records `last_cmd_id`/sender.
7. Phone receives the session UPDATE, uses matching `last_cmd_id` as acknowledgement, and renders TV-reported state. It never treats its own optimistic state as authoritative.
8. On reconnect, each device re-fetches the session before resubscribing; playback is never restarted merely because a phone reconnects.

### Revocation and offline handling

- Revoking a grant/device makes future command INSERTs fail RLS.
- The TV continues local Media3 playback while the phone is disconnected.
- Commands older than ten seconds are ignored by TV application logic; a phone marks unacknowledged commands failed after its timeout.
- Heartbeat is intended every 30 seconds; a last-seen age beyond 60 seconds is shown as disconnected.

## 9. Impact assessment

### Existing data and features

Confirmed unaffected by this SQL diff:

- `songs`, `playlists`, `playlist_items`, likes, profiles, QR-login tables, and all current RLS policies.
- Supabase Auth users/tokens and current JWT-refresh behavior.
- Storage buckets/objects and public audio/artwork URLs.
- Existing `PlaybackService`, `MusicPlayerManager`, queue, playlist, and MediaSession behavior until a client deliberately starts using the new endpoints.

### New operational impact

- Realtime replication receives three additional low-volume tables.
- Heartbeats write once per device every 30 seconds; the update trigger also changes `updated_at`.
- Commands are append-only and require a future retention policy to avoid unbounded growth.
- New foreign-key cascades only clean up new `tv_*` rows.
- `pgcrypto` is enabled at project scope; the rollback should not drop it because another current/future feature may use it.

## 10. Rollback plan — do not run without a separate approved incident/change request

Rollback is only appropriate if the feature has been deployed and must be removed. It deletes remote-sync state (devices, sessions, grants, commands) but does not touch existing music, playlist, auth, or storage data.

Proposed rollback order:

```sql
-- 1. Remove new tables from publication before dropping them.
alter publication supabase_realtime drop table if exists public.tv_commands;
alter publication supabase_realtime drop table if exists public.tv_sessions;
alter publication supabase_realtime drop table if exists public.tv_devices;

-- 2. Remove only the new triggers/functions.
drop trigger if exists tv_sessions_touch on public.tv_sessions;
drop trigger if exists tv_devices_touch on public.tv_devices;
drop function if exists public.tv_device_heartbeat(uuid);
drop function if exists public.tv_pair_remote(uuid, text, uuid, text);
drop function if exists public.tv_touch_updated_at();

-- 3. Drop dependent new state in child-to-parent order.
drop table if exists public.tv_commands;
drop table if exists public.tv_remote_grants;
drop table if exists public.tv_sessions;
drop table if exists public.tv_devices;

-- Do not drop extension pgcrypto automatically.
```

Before any rollback: disable/ship no further remote clients, record the exact deployment version, export only the new `tv_*` audit rows if required, and validate publication/table existence. This plan intentionally does not delete or modify any old Chiroot object.

## 11. Required decision before execution

Please choose one of the following explicitly:

1. **Approve the exact existing migration** with acceptance that same-account device identity is application-enforced; or
2. **Request a revised migration design** to add a stronger device-bound authorization mechanism, explicit session/grant retention, and the revoked-phone pairing clarification.

Until that decision, this migration must remain unexecuted and no RLS/publication change should be deployed.
