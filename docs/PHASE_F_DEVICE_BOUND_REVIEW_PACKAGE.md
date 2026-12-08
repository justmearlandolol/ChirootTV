# Milestone F — v2 Device-Bound Remote Sync Review Package

> **Status: review-only; NOT approved to deploy.** This package changes no production schema, RLS policy, Realtime publication, Edge Function, secret, data, Android client, or PR state. It supersedes the *design* of the historical account-JWT remote proposal; that historical SQL remains unexecuted and must not be applied.

## 1. Scope and artifact inventory

| Artifact | Review purpose | Execution status |
|---|---|---|
| [`review/remote_sync_device_bound_v2.sql`](review/remote_sync_device_bound_v2.sql) | Additive candidate schema, RLS, RPC, narrow Realtime publication, and service-only issuer RPCs | Never run; intentionally kept outside `migrations/` |
| [`review/tv-device-token-issuer.ts`](review/tv-device-token-issuer.ts) | Edge issuer source/design for enrollment, token mint, rotation, revoke, attestation/rate-limit integration | Never deployed; contains fail-closed review gates |
| [`SYNC_PROTOCOL_DEVICE_BOUND.md`](SYNC_PROTOCOL_DEVICE_BOUND.md) | Full secure lifecycle, precise REST/Realtime revocation semantics, recovery, and future-client contract | Documentation only |
| [`SYNC_PROTOCOL.md`](SYNC_PROTOCOL.md) | Historical v1 document, now explicitly marked non-deployable | Documentation only |

**Candidate SQL SHA-256:** `406d8979f60998966f1a7531fce312c7698d949df414c918701ba5b9c7e477ac`

Recalculate this checksum after **any** SQL edit. It identifies the review artifact only; it is not approval to execute it.

The preceding original review package remains useful as historical audit evidence:

- original unexecuted proposal: [`PHASE_F_MIGRATION_REVIEW_PACKAGE.md`](PHASE_F_MIGRATION_REVIEW_PACKAGE.md)
- original exact diff/checksum: [`PHASE_F_REMOTE_SYNC_MIGRATION.diff`](PHASE_F_REMOTE_SYNC_MIGRATION.diff)

Neither is authorization to apply the v1 design.

## 2. Architecture decision

The rejected v1 model could isolate different Supabase accounts but could not tell a same-account phone from a same-account TV using an ordinary user JWT. v2 makes this distinction database/RPC-enforced:

1. Each enrolled TV/phone receives a unique random 256-bit device credential held only in secure storage.
2. The database holds only a one-way peppered HMAC, credential version, expiry, revocation state, and device kind.
3. A reviewed server-side issuer validates a normal account session **and** that device credential, then mints a five-minute JWT signed with a privately controlled ES256 key imported into the project JWT signing-key set.
4. The token carries signed device id/kind/version claims. Every `tv_*` RLS/RPC decision compares those claims with live database rows.
5. A phone can issue a command only through `tv_enqueue_command`, and only if its claimed phone id has a live grant for the targeted TV. It has no session-update policy.
6. TV-only RPCs derive TV identity from the current claim, not a caller-provided body id. Command claiming rechecks the sender grant/device/version at processing time.

This gives a same-account phone no route to write/heartbeat an existing TV session or impersonate that TV's credential. It does not falsely claim that a database query can erase state already delivered to a client or instantly kill every existing WebSocket; those details are specified conservatively in the v2 protocol.

## 3. Additive-only database proposal

The candidate SQL creates only these new `tv_*` relations and supporting functions/triggers:

| Object | Purpose | Client write surface |
|---|---|---|
| `tv_devices` | Credential hash/version/expiry/revocation and device kind | none; issuer service RPC only |
| `tv_enrollment_challenges` | one-time hashed TV-attestation enrollment challenge | none; issuer service RPC only |
| `tv_sessions` | one authoritative TV state row and 90-second lease | claimed active TV only |
| `tv_remote_grants` | active 30-day TV↔phone pairing grant | pairing/revoke RPC only |
| `tv_commands` | append-only, UUID-idempotent command record and processing state | enqueue/claim/finalize RPC only |

Important safeguards in the proposed SQL:

- Fails before creating anything if any v1/v2 `tv_*` relation already exists; it does not silently retrofit an unsafe schema.
- Uses composite owner foreign keys plus trigger assertions for TV/phone kinds, so a cross-account or wrong-kind relationship cannot be written accidentally server-side.
- Enables RLS on every new table and explicitly revokes default client table privileges before granting only the narrow read/session-write surface.
- Allows no direct credential, challenge, grant, or command table mutation from `authenticated` clients.
- Exposes server-only admin RPCs only to `service_role`, then makes each independently reject a non-service role. The service role never leaves the Edge Function.
- Adds only `tv_sessions` and `tv_commands` to `supabase_realtime`; device hashes, enrollment challenges, and grants are deliberately not published.
- Does not alter any existing music, playlist, QR-login, profile, authentication, storage table/policy/function, or old Realtime table.

## 4. RLS and RPC authorization matrix

| Operation | Current TV device JWT | Active paired phone device JWT | Same-account but unpaired / expired / rotated / revoked device | Other account / anonymous / normal account JWT only |
|---|---|---|---|---|
| Read device metadata | own claimed row only | own claimed row only | denied | denied |
| Create/update a TV session | only its claimed TV id, active credential/version, bounded lease | denied | denied | denied |
| Read TV session | own claimed TV session | only active grant for that exact TV | denied | denied |
| Heartbeat | own device; TV additionally renews only its own session | own phone only; cannot renew TV lease | denied | denied |
| Start pairing nonce | own claimed active TV only | denied | denied | denied |
| Complete pairing | denied | claimed active phone + nonce + live intended TV session | denied | denied |
| Revoke a phone grant | own claimed TV's grant only | denied | denied | denied |
| Enqueue command | denied | claimed active phone + exact active grant + live session; server derives sender/version | denied | denied |
| Read command | intended TV or original sender only | original sender only | denied | denied |
| Claim/finalize command | intended active TV only; rechecks sender grant/version/age | denied | denied | denied |
| Credential enroll/rotate/revoke | issuer service RPC after reviewed issuer checks | issuer service RPC after reviewed issuer checks | denied without the required account + credential/attestation factor | denied |
| Realtime rows | only rows permitted by the same `SELECT` policies | only own sender / granted session rows | denied on subscription and subsequent policy evaluation | denied |

## 5. Edge issuer deployment prerequisites

The source draft must remain undeployed until every prerequisite is satisfied in a staging project:

1. **Signing key:** generate a dedicated ES256 JWK, import its public/private key into the project JWT signing-key system, make its `kid` active/trusted by REST and Realtime, and keep the private JWK only in the issuer secret store. Never use the legacy shared JWT secret.
2. **Exact token shape:** use canonical project Auth issuer, `aud=authenticated`, `role=authenticated`, user `sub`, short expiry, `kid`, and device id/kind/version claims. Test the resulting bearer token with REST, RPC, and the exact TV Phoenix/Postgres Changes flow.
3. **Server-only secrets:** `SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY`, `SUPABASE_SERVICE_ROLE_KEY`, `SUPABASE_AUTH_ISSUER`, `DEVICE_CREDENTIAL_PEPPER`, `DEVICE_JWT_PRIVATE_JWK`, and `DEVICE_JWT_KID`. Values must be configured in the Edge secret store, never source control, mobile code, build output, or logs.
4. **Durable abuse control:** replace the source draft's deliberate throwing limiter with an atomic, durable, fail-closed implementation keyed by operation/account/device/privacy-preserving source bucket; set credential-exchange, enrollment, rotation, and revoke limits plus an account device-count cap.
5. **TV enrollment verifier:** supply an independently reviewed Android Key Attestation verifier that validates chain/root, one-time challenge, public-key binding, package/signing digest, security/boot/lock state policy, key-id replay policy, and the on-TV local confirmation step. No fallback that accepts a request-body `device_kind` is allowed.
6. **Secure client storage:** implement Keystore-backed secret storage, redacted logging, device-JWT memory lifecycle, and account/session handling before enabling the issuer endpoint.
7. **Staging tests:** run SQL lint/transaction rollback rehearsal, RLS/RPC positive and negative tests, imported-key REST test, Realtime subscribe/refresh/revocation tests, and physical Android TV remote scenarios.

The draft intentionally throws for unimplemented rate-limit and attestation verification paths. This is a security feature: deployment fails closed rather than silently enabling weak enrollment.

## 6. Device lifecycle and command semantics

See [`SYNC_PROTOCOL_DEVICE_BOUND.md`](SYNC_PROTOCOL_DEVICE_BOUND.md) for the normative flow. Key review decisions:

- Phone enrollment is allowed after normal-account authentication; it cannot control a TV until QR pairing creates an explicit grant.
- TV enrollment requires challenge-bound Android Key Attestation and TV-local confirmation; a phone account token cannot enroll an arbitrary row as an existing TV.
- Credential rotation increments version atomically. Old tokens and commands queued with the old sender version fail immediately at RLS/RPC processing checks.
- Device revoke revokes related grants and TV session. Grant revoke blocks new commands and processing-time command authorization.
- Pairing nonce is hashed at rest, five minutes, locked, and consumed once. Device credentials are never QR material.
- Command ids are UUIDs. Database claiming plus a future durable TV local command journal intentionally provides at-most-once behavior for non-idempotent player/queue operations; it never promises impossible cross-system exactly-once behavior.
- Expiry denies access before retention cleanup runs. A future server-only cleanup policy needs a separately approved retention period; while `tv_sessions`/`tv_commands` are published for Postgres Changes, it must not `DELETE` them with subscribers present because Realtime DELETE delivery has special RLS limitations. Physical cleanup requires a separately reviewed publication-drain/archive maintenance flow.

## 7. REST/Realtime revocation contract

- **REST/RPC:** a device/grant/session change is checked against live rows on the next RLS or RPC authorization evaluation. Revoked, expired, or version-mismatched tokens are denied without waiting for nominal JWT expiry.
- **Realtime new subscribe:** the same current `SELECT` policy must deny the join/read. This is a mandatory staging proof, not an assumption.
- **Existing Realtime socket:** do not promise an instant socket disconnect or recall of already delivered state. The client refreshes/reconnects with a five-minute device JWT; stage tests must confirm that a revoked device receives no subsequent protected database-change rows. If refresh/reconnect fails, close subscription and fail closed.
- **Client local state:** a revoked client may retain previously rendered track metadata. Product UX must clear/protect local remote state on revocation/refresh failure; server authorization cannot undo data already received.

## 8. Required security and reliability tests before any approval

| # | Test | Expected result |
|---:|---|---|
| 1 | Normal account JWT without device claims queries any `tv_*` row/RPC | denied; no account-only fallback |
| 2 | Account A TV attempts session create/update/heartbeat for its own claimed id | allowed only with matching active TV row/version and bounded lease |
| 3 | Account A phone attempts direct session update or TV heartbeat | denied; `tv_device_heartbeat` touches only its own phone |
| 4 | Same-account phone submits another TV's id/spoofed sender id, or a different TV tries to claim its command | denied; RPC derives sender, TV-only actions derive claimed TV id, and a non-target TV cannot terminally reject the command |
| 5 | Account B queries/subscribes/inserts for Account A session/grant/command | denied at REST/RPC and Realtime |
| 6 | Unpaired Account A phone enqueues a command | denied; valid paired phone succeeds once |
| 7 | Replay command UUID from same sender/session | `{duplicate:true}` with no second row/effect; collision from different sender/session is rejected |
| 8 | Command older than ten seconds or with malformed args/version | claim/enqueue rejects it; TV never applies it |
| 9 | Revoke grant after enqueue but before TV claim | `tv_claim_command` rejects it |
| 10 | Rotate/revoke phone after enqueue but before TV claim | stored sender credential version/device state causes rejection |
| 11 | Revoke/rotate active device and try old device JWT | next REST/RPC denied; new subscription denied; no subsequent protected Realtime delivery in staging |
| 12 | Existing socket after grant/device revoke | document observed project behavior; client close/refresh/reconnect path fails closed; no claim of forced server disconnect absent evidence |
| 13 | Replay/expire TV enrollment challenge or pairing nonce | rejected and cannot create grant/device |
| 14 | Valid/invalid Android attestation cases | only trusted chain + challenge + expected app/signing policy succeeds; all unknown/malformed states fail closed |
| 15 | Rate-limit failure/burst | fail closed; no credential/token/challenge values in responses or logs |
| 16 | TV process/network crash after command claim | durable journal prevents blind replay; reconciliation updates final/ambiguous state without restarting playback |
| 17 | Phone/TV reconnect and repeated subscription setup | fresh device JWT, one active subscription, state refetch/reconcile, no player restart or duplicate command execution |
| 18 | Full migration impact audit | old songs, playlists, likes, profiles, QR-login, Auth, storage, existing RLS, and publication members unchanged |
| 19 | Published-row retention/physical archive rehearsal | no `DELETE` occurs while `tv_sessions`/`tv_commands` are published with subscribers; approved maintenance removes publication, drains clients, archives/deletes, restores publication, and rechecks cross-account isolation |

No test in this table has been run for v2; it is an approval/staging test plan, not a result report.

## 9. Rollback and incident plan (not to execute automatically)

Rollback applies only after a separately approved deployed-incident change. First disable remote clients and issuer traffic, preserve required new-table audit evidence, and verify the exact deployed migration/version. Then, in a tested maintenance change:

1. Disable/delete the deployed issuer function and remove its private JWK, credential pepper, service-role use, and rate-limit configuration from server secret management. Do **not** expose these values while doing so.
2. Remove only `public.tv_sessions` and `public.tv_commands` from `supabase_realtime` publication.
3. Remove only the new triggers and `tv_*` functions, including admin issuer RPCs and claim helpers.
4. Drop new tables child-to-parent: `tv_commands`, `tv_remote_grants`, `tv_sessions`, `tv_enrollment_challenges`, `tv_devices`.
5. Do not automatically drop `pgcrypto`; it can be shared by other project features.
6. Confirm old Chiroot music/playlist/auth/QR-login/storage objects remain unchanged and revoke all residual function/table grants.

Rollback deletes only the new remote-sync state. It must not mutate existing application data or policies.

## 10. Review conclusion and approval boundary

The SQL has no unresolved helper reference, but the **package is intentionally not deployable yet** because the durable limiter, Android TV attestation verifier, imported-key validation, and staging verification are mandatory gates. The proposal is complete enough for security/design review while failing closed at those gates.

Explicit future approval is required before any of the following: creating the signing key, configuring secrets, deploying the issuer, running this SQL, adding publication members, updating clients, or changing production data/RLS. PR #1 remains open and unmerged.
