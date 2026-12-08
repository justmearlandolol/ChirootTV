# Chiroot TV ↔ Phone Sync Protocol v2 — Device-Bound Authorization

> **Review-only design.** No SQL in this package has run, no Edge Function exists in Supabase, and no client has been changed. This document supersedes the historical account-JWT proposal in [`SYNC_PROTOCOL.md`](SYNC_PROTOCOL.md). It is not production approval.

## 1. Security properties and boundaries

| Boundary | Required property |
|---|---|
| Playback | The TV remains the sole Media3/ExoPlayer authority. The phone reports intent; it never owns playback state. |
| Account identity | A normal Supabase Auth user JWT proves the account only. It is never accepted by `tv_*` RLS/RPC as a device identity. |
| Device identity | An enrolled device has a separate 256-bit random credential, held only in platform-secure storage. The database stores only a keyed HMAC-SHA-256 value, credential version, expiry, and revocation time. |
| Data API + Realtime identity | A trusted issuer verifies the account session and credential, then mints a five-minute, imported-key-signed device JWT. It contains `sub`, `role=authenticated`, `aud=authenticated`, the canonical project Auth `iss`, `exp`, `jti`, `chiroot_device_id`, `chiroot_device_kind`, and `chiroot_device_version`. |
| Database enforcement | RLS and RPCs compare every device claim to the live `tv_devices` row. The account user id is not a substitute for the claimed device id/kind/version. |
| Pairing | A per-TV 256-bit pairing nonce authorizes one active phone device to one live TV session for a bounded grant period. It is not a device credential. |
| Secrets | Service-role key, issuer signing JWK, credential pepper, attestation roots, normal access/refresh tokens, raw credentials, and raw pairing/enrollment nonces never appear in clients, Logcat, analytics, URLs, screenshots, or documentation examples. |

The security objective is **device authority**, not merely account isolation: a same-account phone cannot write a TV session, renew the TV lease, claim the TV's device id, or process commands. It can control only a TV for which its *own active phone device id* has an active grant.

## 2. Verified Supabase token model and deployment gate

This design was checked against the upstream Supabase Auth/Realtime source and documentation on 2026-12-08:

1. Supabase accepts externally minted JWTs signed by an **imported project JWT signing key** for Data API access. Such a JWT must carry at minimum an authenticated Postgres role, subject, and future expiry; the v2 issuer also supplies the normal project issuer/audience claims and a `kid` matching the imported ES256 key.
2. Supabase does not expose a generated asymmetric private signing key. A production issuer must generate/import a dedicated ES256 private JWK, retain that private JWK only as an Edge/server secret, and configure its public key in the project signing-key set. A legacy shared JWT secret is not acceptable for this feature.
3. Realtime applies JWT claims to RLS authorization. For Postgres Changes, row `SELECT` policy determines delivery; publication membership alone grants no access. The project must test its exact Realtime version/configuration in staging before deployment.
4. A Custom Access Token Hook changes Auth-issued user-session claims, but does not by itself establish a cryptographic TV/phone factor. It is therefore not used as the device-credential issuer.

**Hard deployment gate:** the proposed Edge issuer must not be deployed until a staging project proves that the imported-key device JWT is accepted by both REST and the selected Realtime subscription path, including `role=authenticated`, issuer/audience, `kid`, and token refresh/reconnect behavior. The issuer must use the exact project Auth issuer (`https://<project-ref>.supabase.co/auth/v1`), not an invented issuer string.

## 3. Secure enrollment and credential lifecycle

### Phone enrollment

1. Phone presents a **normal account session** to the issuer. A device JWT is explicitly rejected at this endpoint.
2. Issuer applies durable, atomic, fail-closed abuse limits (account, device, privacy-preserving source bucket, endpoint, concurrent attempts, and total enrolled-device cap).
3. Issuer generates a 32-byte credential using CSPRNG; persists `HMAC-SHA-256(DEVICE_CREDENTIAL_PEPPER, rawCredential)` through a service-only RPC; returns the raw credential only in the TLS response.
4. Phone stores it in Android Keystore-backed encrypted storage. It never puts it in shared preferences, a database, backup, an intent, logs, telemetry, or a QR payload.
5. Phone exchanges the normal account session + its own credential for a five-minute device JWT whenever it needs REST or Realtime access.

A newly enrolled phone remains unpaired and cannot read a TV session or enqueue a command.

### TV enrollment — fail closed

A phone/user JWT cannot choose `device_kind='tv'`. TV enrollment is two-stage:

1. After the existing authenticated QR-login TV flow has a normal account session, TV requests a one-time five-minute enrollment challenge. Only the keyed hash reaches `tv_enrollment_challenges`.
2. TV creates/uses a hardware-backed Android Keystore signing key with that raw challenge as its Android Key Attestation challenge and sends the attestation chain plus public JWK to the issuer over TLS.
3. Server verifies the Android attestation chain, challenge, public-key binding, expected TV app package and release signing-certificate digest, hardware-backed security level, verified boot/device-lock conditions where available, and replay/validity policy. It also requires an on-TV local confirmation before the new device may begin a session.
4. Only then does the service-only RPC consume the challenge atomically, create a TV row, and return its one-time credential. Unsupported/unverifiable devices are rejected; there is no weaker `device_kind` request-body fallback.

Android Key Attestation does not itself prove a hardware form factor. The server must make that limitation explicit in its accepted-device policy; the critical authorization guarantee remains that no phone credential can become an existing TV's id or credential.

### Renewal, rotation, expiry, and revocation

- **Issue/renew:** normal account session + matching unexpired device credential → a five-minute device JWT.
- **Rotation:** current device credential is required. The issuer atomically replaces the HMAC, increments `credential_version`, and returns the new raw credential once. Any old JWT fails RLS immediately because the claim version no longer equals the live row.
- **Device revoke:** the account-device manager may revoke a device; an active TV may revoke a paired phone grant. Device revoke sets `revoked_at`, revokes related grants, and revokes the TV session if the revoked device is the TV. The old credential no longer issues a JWT.
- **Expiry:** an expired credential/device/grant/session is denied even if delayed cleanup has not run.
- **Cleanup:** a server-only scheduled retention task may later archive/delete expired command, challenge, grant, session, and device rows. Cleanup is not an access-control mechanism and is not part of this review deployment.

## 4. Device-JWT use and secure storage

| Platform | Raw device credential | Device JWT | Normal account tokens |
|---|---|---|---|
| Android TV | Keystore-backed encrypted storage, non-exportable where device support permits | memory only; refresh before expiry/reconnect | existing Auth secure storage; never copied to phone |
| Phone | Keystore-backed encrypted storage | memory only; refresh before expiry/reconnect | phone Auth secure storage |

The device JWT is sent only as `Authorization: Bearer` to Supabase REST/RPC and as the Realtime auth token. The publishable API key remains a separate public API-routing key. A service-role key is never shipped to either client.

On credential loss, secure-storage reset, token-renewal failure, or attestation failure, the client clears only its local device-token state, displays a re-enroll/re-pair action, and preserves existing local TV playback. It must not print an exception containing headers, JSON request bodies, credentials, JWTs, or nonces.

## 5. Pairing and ownership lifecycle

1. A live, device-bound TV invokes `tv_begin_pairing` with the SHA-256 hash of a new 32-byte pairing nonce. The TV holds/displays the raw nonce only as a short-lived QR payload and never saves it in the database.
2. QR represents the intended TV device id and raw nonce using a v2 payload; no credential, access token, or refresh token is present.
3. A device-bound phone scans it and sends only the nonce hash to `tv_pair_remote`.
4. The RPC locks and verifies the target TV id, common account owner, TV kind/current credential, nonce hash, five-minute expiry, and a live 90-second TV session lease. It then consumes the nonce and upserts a 30-day phone→TV grant.
5. Grant access is specific to `(tv_device_id, phone_device_id)`. Re-pairing changes no device credential. A revoked/expired phone first needs credential recovery, then a new pairing scan.
6. The TV can call `tv_revoke_remote(phone_device_id)` to revoke one remote. Account-level device revocation is issuer-admin only, never a direct table update.

A phone has no session UPDATE RLS policy and no RPC accepting another device id for heartbeat. A TV heartbeat derives the row id only from its own JWT claim.

## 6. Session, command, and acknowledgement lifecycle

### TV session and heartbeat

- TV creates/updates only the session whose `tv_device_id` equals its claimed active TV device id.
- `tv_device_heartbeat()` updates only the claimed device; when the claimant is a TV, it renews only that TV's session to `now + 90 seconds`.
- Phone heartbeat only updates its own phone device timestamp. It cannot extend a TV lease.
- Session state is published only after actual Media3 state has changed. It includes a monotonic state version and last successfully applied command id/sender.

### Remote command

1. Phone creates a UUID command id and calls `tv_enqueue_command`. It does **not** insert directly into `tv_commands`.
2. RPC derives user, sender id, and sender credential version from the current device JWT; it verifies active phone, active matching grant, live intended session, allowed command name, JSON-object arguments, and non-negative expected version. Server time supplies `created_at`.
3. Duplicate retries with the same id are reported as duplicates only for the same sender/session. Colliding ids are rejected.
4. TV receives a Realtime command event, fetches/claims it with `tv_claim_command` immediately before work, and persists the id to its durable local command journal **before** touching `MusicPlayerManager`/Media3.
5. `tv_claim_command` locks and rechecks TV identity, live lease, ten-second age, duplicate status, phone grant, phone revocation/expiry, and the stored sender credential version. Revoking/rotating the sender between enqueue and processing blocks it.
6. The TV validates operation-specific arguments and state version, applies once through its existing player/queue authority, finalizes the command, then writes the TV-only session snapshot/version/`last_cmd_id`.
7. Phone receives that TV snapshot as the acknowledgement. It never renders optimistic playback as authoritative.

The crash contract is intentionally **at-most-once for non-idempotent remote effects**. After a command is claimed, the TV never auto-replays it after process death; it consults its durable journal, reconciles player state, and either finalizes or reports a failed/ambiguous command. This avoids duplicate Next/Previous/queue mutation at the cost of requiring the phone to retry with a fresh command after an ambiguous failure.

## 7. REST and Realtime revocation semantics

| Event | REST/RPC | New Realtime subscription | Existing Realtime socket / already delivered data |
|---|---|---|---|
| Grant revoked | Next command/session RLS check fails immediately against live grant row | Join/read is denied | Connection is not assumed to be forcibly closed; future protected row delivery must be blocked by RLS and verified in staging. Past payloads cannot be recalled. |
| Credential rotated | Old device JWT version mismatch fails immediately | Old token cannot authorize subscription | Socket may stay transport-connected; client refreshes/reconnects with the new credential/JWT. Old token cannot pass fresh RLS checks. |
| Device/session revoked or expired | RLS/RPC fails immediately | Join/read is denied | Same bounded behavior: no forced socket-kick promise; client closes/reconnects and server RLS protects future data. |
| Signing key emergency revocation | New API/Reatime validation is expected to reject revoked key | Rejected | Application-side JWT-verification caches may lag; Supabase product validation behavior and emergency playbook require staging/incident validation. |

“Immediate” therefore means the **next database authorization evaluation** uses live device/grant/session data. It does **not** mean the server can erase state already delivered to a compromised client or guarantee that a WebSocket is physically disconnected at the instant of row change. The five-minute JWT, explicit refresh/reconnect before expiry, and fail-closed refresh error path bound lingering transport use. Stage tests must prove that a revoked/rotated device receives no subsequent `tv_sessions` or `tv_commands` rows under the project’s actual Realtime path.

No custom public Broadcast channel is used. The candidate SQL adds only `tv_sessions` and `tv_commands` to `supabase_realtime`; it excludes credential, challenge, and grant tables. RLS limits session delivery to its claimed TV or active paired phone, and command delivery to the sender or intended TV. A different account and an unpaired same-account phone are denied. Because Postgres Changes has special DELETE/RLS limitations, cleanup must not delete these published rows while subscriptions exist; physical archival/deletion requires a separate publication-drain maintenance flow.

## 8. Failure recovery and client behavior

| Condition | Required behavior |
|---|---|
| Device JWT near expiry | Refresh using normal account session + locally protected credential, then update Realtime auth and reconnect. Do not log token or retry a command automatically. |
| Token issuer/rate limiter unavailable | Fail closed; leave existing local TV playback untouched. Phone shows unavailable/offline; no direct account-JWT fallback to `tv_*` data. |
| TV offline/lease expired | Phone shows TV-reported stale/offline state. Enqueue fails; it does not queue an unbounded command for later replay. |
| Network interruption | Reconnect with fresh device JWT, refetch allowed session snapshot, subscribe once, then reconcile version/last command id. Do not recreate the TV player. |
| Command timeout or ambiguous claimed result | Phone waits for TV snapshot; if absent, show failure/unknown and require an explicit new user action. TV consults local journal; never blind-replays. |
| Phone credential lost/revoked | Clear local token state and require new device enrollment + QR pairing. Never try to recover credentials from logs, server rows, or another device. |
| TV credential lost/revoked | Keep current local playback running; require the reviewed TV attestation/local-confirmation enrollment flow before remote control resumes. |

## 9. Required client implementation constraints (future work)

- Native Java Android TV architecture stays intact; no WebView and no second player.
- The future TV command worker must be single-owner, unsubscribe/reconnect safely, use stable database UUIDs rather than UI positions, validate command args, and coordinate with the existing `MusicPlayerManager`/queue APIs.
- The future phone remote displays only TV-reported state, deduplicates subscription handlers, and never accesses a service-role secret.
- Logging redaction must cover authorization headers, JSON payloads containing secret material, QR payloads, credentials, and refresh tokens.
- No client implementation is included or implied by this review package.
