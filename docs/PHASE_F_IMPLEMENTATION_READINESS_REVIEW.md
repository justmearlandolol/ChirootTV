# Milestone F v2 — Implementation-Readiness Review

**Date:** 2026-12-08

**Review baseline:** `4e8da71` (`docs(F): add device-bound remote sync review package`)

**Scope:** design, source, and deployment-readiness review only.
**Not performed:** candidate SQL execution, production RLS/publication/data change, production Edge Function deployment, production secret/signing-key change, Android client implementation, or PR merge.

## 1. Decision summary

| Prerequisite | Readiness | Production gate |
|---|---|---|
| Durable rate limiter | **Not implemented** — issuer deliberately throws | Implement a durable atomic limiter, test failure closed, then stage it. |
| Android TV attestation verifier | **Not implemented** — issuer deliberately throws | Implement independently, validate the actual target TV, and reject unsupported/ambiguous evidence. |
| Imported signing-key validation | **Designed but unproven** | Generate/import a staging-only ES256 key and prove REST + raw Phoenix Realtime behavior with its `kid`. |
| Staging security test suite | **Not run** | Create isolated staging accounts/devices and run all positive/negative tests below. |
| Immediate Realtime revocation for an existing socket | **Not satisfied by the current Postgres Changes model** | Resolve the product requirement before production approval; see §7. |

The first four items remain real implementation gates. In addition, source-level verification found a material limitation in the proposed Realtime revocation claim: Supabase Realtime caches client access policies for the life of a connection and reevaluates them on a new `access_token` message or JWT expiry. A revoked client that keeps its old token can continue receiving Postgres Changes until that token expires. The current five-minute device JWT therefore provides a **bounded** existing-socket revocation delay, not immediate Realtime revocation.

This is not a production result. It is an upstream-source/documentation finding that staging must reproduce with the project’s exact configuration.

### Evidence reviewed

- Repository `app/src/main/java/id/my/chiroot/tv/realtime/PhoenixRealtime.java`, `auth/SessionStore.java`, `app/build.gradle`, and `AndroidManifest.xml` for current client/security capabilities.
- Supabase Realtime Authorization and Protocol documentation, plus the Realtime channel source: policy-cache refresh occurs on subscribe/new `access_token`; token expiry disconnects the channel; raw Phoenix supports an `access_token` in `phx_join` and an in-band refresh message.
- Supabase Auth JWT Signing Keys/JWT documentation and Realtime JWT-verification source for imported ES256 key/`kid` validation and custom bearer-token support.

The external documentation/source was used only to assess design behavior. No Supabase project configuration or data was read or changed during this review.

## 2. Repository readiness findings

These findings affect later implementation but no application source was changed in this review:

1. `PhoenixRealtime` currently subscribes only to public QR-login Postgres Changes. Its join payload sets `config.private=false`, sends no device `access_token`, understands only QR `status`, and does not handle a Realtime `access_token` refresh or `system` error/close. It cannot be reused unchanged for device-bound remote sync.
2. `SessionStore` uses `EncryptedSharedPreferences` but deliberately falls back to plaintext private `SharedPreferences` when Keystore initialization fails. That fallback is unacceptable for a raw device credential. A separate `DeviceCredentialStore` must fail closed: if secure Keystore-backed storage is unavailable, remote enrollment/control is unavailable; it must not write a credential to the fallback store.
3. The manifest currently has `android:allowBackup="true"`. The future credential store must be excluded from Auto Backup/device transfer using the applicable backup/data-extraction rules, or the remote feature must set a safer app-wide backup policy after a separate impact review.
4. The current Gradle configuration has no release signing configuration or staging product flavor. Attestation verification cannot safely accept a debug certificate. A staging TV package/application-id and its release signing-certificate SHA-256 digest must be decided and placed in server-side allow-list configuration, never hard-coded as a client assertion.
5. The app’s existing `Crypto.randomBase64Url(32)` uses `SecureRandom` and is suitable for generating a pairing/enrollment challenge. It does not by itself provide secure persistence or Android Key Attestation.

## 3. Prerequisite A — durable rate limiter

### Required design

Implement a small issuer-internal `RateLimiter` interface and make the issuer call it **before** credential generation, token minting, rotation, revocation, or enrollment-challenge allocation. No route may fail open.

The recommended durable implementation is a dedicated server-only Postgres/RPC limiter in the staging/production project, not in-memory Edge state:

- A server-only bucket table stores only: `scope`, keyed subject digest, window start, count, expiry, and audit-safe outcome metadata.
- The key is an HMAC using a dedicated `RATE_LIMIT_PEPPER` over `scope`, account UUID, optional device UUID, and (only when supplied by a trusted edge header) a privacy-preserving source bucket. Never store a raw IP address or an `X-Forwarded-For` value supplied by an untrusted client.
- A `service_role`-only RPC performs atomic increment-or-deny using a unique bucket key and an `INSERT … ON CONFLICT … UPDATE … WHERE count < limit RETURNING` pattern. Concurrent requests must not both pass the last slot.
- RPC/database timeout, malformed limiter result, or unavailable limiter returns a generic `503 issuer_unavailable`; it must not issue a credential/JWT/challenge or mutate a device.
- A server-only expiry job removes old buckets. Retention contains no credential, JWT, raw IP, or raw nonce.

Suggested initial policy, subject to load testing and product approval:

| Scope | Account/device cap | Source-bucket cap | Notes |
|---|---:|---:|---|
| `list_devices` | 30/min/account | 60/min | Sanitized metadata only. |
| `enroll_phone` | 3/hour and 5/day/account | 10/hour | Enforce an active-device count cap too. |
| `begin_tv_enrollment` | 3/15 min and 5/day/account | 10/15 min | Challenge allocation only. |
| `complete_tv_enrollment` | 3/15 min/account | 10/15 min | Count failed attestation attempts. |
| `token` | 12/5 min/device; 40/15 min/account | 60/15 min | Normal renewal remains practical. |
| `rotate` | 3/day/device | 5/day | Rotation must not become a credential-drain endpoint. |
| `revoke` | 20/hour/account | 30/hour | Account recovery remains possible. |

### Implementation and independent verification plan

1. Define an interface returning only `ALLOW`, `DENY`, or `UNAVAILABLE`; the issuer maps the latter two to safe generic responses.
2. Implement a deterministic fake limiter for unit tests and the service-RPC adapter for staging.
3. Unit-test key construction, no raw-IP persistence, per-scope limits, window rollover, account/device composition, and generic error mapping using an ephemeral test pepper.
4. Integration-test the atomic RPC with parallel calls at the exact cap and at two different account/device keys. Assert that exactly the allowed count succeeds.
5. Simulate RPC timeout/permission error/database outage. Assert no credential, challenge, token, version change, or device row is created.
6. Inspect structured logs/test telemetry for stable operation/outcome codes only; assert they do not contain bearer values, credentials, challenges, nonces, or keyed bucket inputs.

This limiter can be implemented and unit-tested without the remote-sync candidate SQL or any production database change. Its durable adapter requires an isolated staging schema/RPC, which is a staging-only change subject to separate staging approval.

## 4. Prerequisite B — Android TV attestation verifier

### Required design

Implement the verifier as an isolated, fail-closed server module, for example `verifyAndroidTvAttestation(attestation, expectedChallenge)`. It must not trust `device_kind`, package name, key id, or public JWK supplied by the client without cryptographic verification.

For every TV enrollment it must:

1. Apply strict request size/count/DER/base64 limits before ASN.1 work.
2. Parse and validate each X.509 certificate, key usage/basic constraints, validity period, chain signature, and a versioned/pinned Android attestation root set held server-side.
3. Extract Android Key Attestation data from the attestation extension and constant-time compare its challenge with the raw one-time challenge presented for the stored challenge hash.
4. Verify the attested leaf public key equals the submitted JWK/SPKI. Derive a server-side public-key fingerprint from the validated SPKI; do not accept a caller-selected `attestation_key_id` as an authority value.
5. Verify `attestationApplicationId` against the exact staging/production package name and an allow-list of release signing-certificate SHA-256 digests.
6. Enforce an explicit device-security policy: hardware-backed security level, verified boot state, device-locked state, supported algorithm/key size, OS/patch minimum, and any exception policy. Unknown or unavailable evidence is rejected.
7. Atomically consume the stored challenge only after all verifier checks pass, create the TV device through the service-only RPC, and retain only the approved public-key fingerprint/metadata needed for audit/replay policy.
8. Require a local on-TV confirmation after QR login and before enabling the first remote session. Android Key Attestation alone does not prove a consumer-device form factor.

### Required candidate-design follow-up

Before production approval, the review SQL/source should be revised (as a new review change, not in this task) so that the stored attestation identifier is server-derived and has an appropriate uniqueness/replay constraint. The present `attestation_key_id` column accepts a text value from the issuer interface but does not document a database uniqueness invariant. The verifier must derive it from validated key material; a final migration should enforce the selected invariant.

### Verification plan

| Test group | Required cases |
|---|---|
| Offline verifier fixtures | Valid chain; unknown root; expired leaf; broken chain signature; malformed DER/base64; oversized chain; missing extension; wrong OID; wrong algorithm; mismatched JWK/SPKI. |
| Challenge binding | exact match succeeds once; changed challenge, expired challenge, replayed challenge, cross-account challenge, and second concurrent consume all fail. |
| App binding | wrong package, wrong signing digest, missing app-id evidence, and debug certificate against release allow-list fail. |
| Device posture | unlocked device, unverified boot, software-only/unknown security level, unsupported patch/OS, and missing required field fail according to the written policy. |
| Physical hardware | Stage the actual Coocaa TV and at least one supported reference Android TV. Record whether each produces sufficient attestation evidence without recording the chain/challenge in logs. Unsupported target hardware is a release blocker under the fail-closed design. |

The ASN.1/X.509 verifier, fixture corpus, and Android key-generation wrapper can be developed/tested without Supabase or production data. A physical TV attestation result and a staging enrollment round trip require the later staging environment.

## 5. Prerequisite C — imported signing-key validation

### Key handling plan

1. Generate a dedicated **staging-only** ES256 key pair in an approved secure key-generation environment. The private JWK never enters Git, Android builds, Logcat, or a test report.
2. Import that key into the staging Supabase project JWT signing-key configuration. Record only the non-secret `kid` in deployment configuration.
3. Store the private JWK as `DEVICE_JWT_PRIVATE_JWK` in the staging Edge secret store, with `DEVICE_JWT_KID`, canonical staging `SUPABASE_AUTH_ISSUER`, and separate staging `DEVICE_CREDENTIAL_PEPPER`.
4. Verify the public key appears in the staging Auth JWKS endpoint and that its `kid`, EC curve, and ES256 algorithm match the minted header.
5. The issuer must mint `sub`, `role=authenticated`, `aud=authenticated`, canonical `iss`, `iat`, short `exp`, `jti`, and the three device claims. It must never mint `service_role` or place a project signing/credential secret in a client.
6. Stage a signing-key rotation rehearsal with two staging keys: add standby, validate both accepted during overlap, point issuer to the new `kid`, then revoke the old staging key and prove old tokens fail. Do not use any production key for this rehearsal.

### Validation matrix

| Token/input | REST/RPC expected outcome | Realtime expected outcome |
|---|---|---|
| Valid ES256 token; matching `kid`, role, sub, device claims | Signature accepted; RLS decides row/RPC access | Join with top-level `access_token` accepted only if RLS/subscription allows it |
| `alg=none`, HS256, malformed token, invalid signature | rejected before useful data | join/system error or close; no subscription |
| Unknown/revoked `kid` | rejected | rejected/closed |
| Wrong issuer/audience/role/sub type, missing/invalid device claims | API or RLS/RPC denied; no account-only fallback | join/read denied or closed; no protected rows |
| Expired token | rejected | new join denied; existing channel closes at expiry unless refreshed |
| Correct signature but credential version/device id/kind mismatch | RLS/RPC denied | subscription/read denied by policy cache evaluated at join/refresh |

The cryptographic signer/JWT-shape tests are independent: use an ephemeral local ES256 JWK and a local JWKS verifier. Acceptance by the actual Supabase Data API and raw Phoenix service is an integration test and must occur only in staging.

## 6. Prerequisite D — staging security test program

### Staging-only environment requirements

| Area | Requirement |
|---|---|
| Supabase | Separate staging project/ref/URL, database, Auth users, JWT signing keys, Edge secrets, publication, and Realtime tenant. No production project URL, data, signing key, credential pepper, or service-role secret may be reused. |
| Database | Candidate v2 SQL is applied only after an explicit **staging** change approval. Add a separate staging-only limiter schema/RPC. Capture schema/policy/publication inventory before and after. |
| Edge issuer | Deploy under a non-production function name/environment with fail-closed limiter and attestation verifier enabled. Disable public debug logging and use redacted structured outcomes. |
| Android TV build | Separate staging package/application-id or explicit staging build configuration, staging URL/key, staging signing certificate, backup exclusions, and the certificate digest allow-listed only in staging verifier configuration. |
| Phone harness | A staging-only phone app build or authenticated API harness that keeps normal Auth sessions/device credentials in test secure storage. Never use a production account or credential. |
| Logging/observability | Redacted Edge logs, Realtime connection/system-event timestamps, RPC/REST status codes, and test correlation ids. No captured raw Authorization headers, credentials, refresh tokens, pairing nonce, or enrollment challenge. |

### Required staging accounts and device fixtures

Use disposable, non-production test identities:

| Fixture | Purpose |
|---|---|
| Account A: `TV-A`, `Phone-A-paired`, `Phone-A-unpaired`, `Phone-A-revoked`, `TV-A2` | Same-account TV/phone authority, pairing, rotation, command, and non-target-TV cases. |
| Account B: `TV-B`, `Phone-B` | Cross-account isolation. |
| Anonymous and normal-account-only clients | Ensure publishable key/ordinary user JWT cannot bypass device claims. |
| Valid staging attestation device(s) | Real Coocaa TV plus a supported reference device, if each meets the defined policy. |
| Invalid-token/attestation harness | Mutated JWTs, stale command fixtures, fixture chains, and concurrent limiter callers. |

Create only synthetic tracks/session metadata for remote tests. Do not copy production playback, account, or profile data into staging.

## 7. Revocation verification — REST passes by design; existing Realtime needs a decision

### REST/RPC

The current SQL design makes REST/RPC authorization consult live `tv_devices`, `tv_remote_grants`, and `tv_sessions` rows through `tv_device_is_current`, grant helpers, and processing-time RPC checks. Therefore the next REST/RPC request with a revoked, expired, or credential-version-mismatched device JWT should fail immediately after the server-side row mutation.

**Staging proof:** for each of grant revoke, device revoke, credential rotation, stored credential expiry, and session expiry:

1. Successfully perform a permitted REST select/RPC.
2. Apply the server-side staging state change.
3. Reuse the still-unexpired old device JWT for REST select, heartbeat, enqueue, claim, and token-exchange attempts as applicable.
4. Assert denial/no row/no new token, and verify that a newly issued replacement token works only where the new device/grant state permits it.

This is a static design conclusion until the test is run; no staging test has been run in this review.

### Realtime

The reviewed Supabase Realtime authorization documentation states that access policies are cached for the duration of the connection and are recalculated when the client joins or sends a new `access_token`; it further states that a revoked connected client keeps receiving messages until its JWT expires or a new JWT is sent. The reviewed Realtime server source contains the same behavior: policy reevaluation happens on access-token refresh, and expiry schedules disconnect.

Consequences for the current Postgres Changes proposal:

- A **new** subscription with a revoked/rotated/expired device token should be denied immediately by the join-time policy evaluation.
- An **existing socket with its old, valid device JWT is not immediately revoked** by changing a grant/device row. With the current five-minute token lifetime, it can retain cached delivery permission for up to roughly that remaining lifetime.
- Sending a fresh token makes Realtime recalculate policy; a well-behaved revoked client fails/gets closed. A hostile revoked client simply does not send a fresh token.
- The existing `PhoenixRealtime` client must be extended to include `access_token` in `phx_join`, send in-band `access_token` refreshes, handle `system`/`phx_close`, and never reconnect with an old token. The raw protocol supports both join-time and in-band token delivery.

This means the package’s strict “immediate Realtime revocation” objective is **not verified and is not achieved by the current five-minute Postgres Changes approach**.

### Required product/security decision before production approval

Choose and document one of these security contracts:

1. **Bounded Realtime revocation:** explicitly accept a maximum delivery window. Reduce device JWT TTL to a value such as 60 seconds, refresh before expiry, and stage-prove that a non-refreshing revoked socket is closed/no longer receives rows no later than the documented bound plus a small transport tolerance. This does not make revocation immediate.
2. **Strict immediate revocation:** redesign the revocation-sensitive delivery path to use infrastructure with a tested per-device server-side disconnect/revocation primitive, or ensure future messages are unreadable to the old connection after an epoch/key change. Do not claim that database-RLS mutation alone disconnects a Supabase Postgres Changes socket. The reviewed Realtime source exposes tenant-level operational disconnect behavior, not a documented per-device application revocation API.
3. **REST-only authority for sensitive state:** retain Realtime only as a wake-up hint and refetch authorization-sensitive state through REST/RPC after every event. This still does not prevent metadata hints on an existing connection, but it avoids treating cached Realtime row delivery as authoritative.

No production migration should be approved until the owner explicitly accepts one contract and its staging evidence.

### Required Realtime staging evidence

For each event below, record websocket join/refresh/close timestamps and whether a deliberately triggered `tv_sessions` update or `tv_commands` insert was delivered:

| Scenario | New subscribe | Existing socket before expiry | Existing socket after expiry/failed refresh |
|---|---|---|---|
| Grant revoked | denied | characterize cached delivery; current expectation is potentially still delivered | closed/denied |
| Device revoked | denied | characterize cached delivery | closed/denied |
| Credential version rotated | denied with old JWT | characterize cached delivery | old refresh denied; new device JWT succeeds only if current |
| Stored credential expires | token issue denied; old JWT valid only until JWT `exp` | characterize cached delivery | closed/denied |
| JWT expires naturally | denied | receives only until `exp` | channel closes; rejoin requires fresh valid token |

## 8. Explicit negative security tests

All tests below are staging-only and must use synthetic data/identities.

| Area | Attack/test | Required assertion |
|---|---|---|
| Cross-account REST | Account B device JWT reads Account A session/grant/command, calls pairing/command RPC with A ids, or reuses A command id | no row/no mutation; `42501`/generic denial as appropriate; no oracle exposing credential/grant data |
| Cross-account Realtime | Account B joins/filter-subscribes to A `tv_sessions`/`tv_commands`, then A changes state | join is denied or zero protected rows are delivered; record raw protocol/system result without logging tokens |
| Phone impersonates TV | Account A phone uses normal account JWT, its own phone JWT with TV id in request, altered device-kind/id/version claim, or calls TV heartbeat/session/claim RPC | direct session write and TV heartbeat denied; forged JWT signature rejected; claim mismatch denied; phone can update only itself |
| TV-to-TV interference | `TV-A2` calls `tv_claim_command` for `TV-A` command | denied without consuming/rejecting A’s command |
| Revoked credential | Reuse old raw credential for token exchange and old JWT for REST/RPC after device revoke | issuer denies old credential; next REST/RPC denied; no replacement token |
| Expired credential/JWT | Use credential after stored expiry; use device JWT after `exp`; join then wait for expiry | exchange/REST/join denied after expiry; socket close behavior measured and documented |
| Unauthorized Realtime | No token, publishable-key-only join, normal account JWT without device claims, unpaired phone, invalid signature/unknown `kid`/wrong role | no protected row subscription; expected protocol error/close captured |
| Duplicate command | Same sender/session calls `tv_enqueue_command` twice with same UUID; repeat Realtime delivery; restart TV worker after claim | only one command row/effect; duplicate result is idempotent; durable local journal prevents replay |
| Command-id collision | Different sender/session attempts an existing UUID | collision is rejected; it cannot obtain duplicate success/visibility |
| Stale command | Hold command >10 seconds before TV claim; use malformed args/version | claim/enqueue rejected; no player/queue action |
| Revocation race | Enqueue valid command, then revoke grant/device or rotate credential before `tv_claim_command` | TV claim rejects it; no player action |
| Limiter abuse | Parallel requests at cap, per-account/device/source caps, limiter timeout/unavailable | exact cap enforced atomically; fail closed and no secret-bearing logs |
| Attestation abuse | Wrong root/challenge/app/cert/public key, replayed challenge/key, debug build | enrollment fails closed and no device credential is returned |

## 9. Implementation order and independent work

| Order | Work item | Production DB change needed to develop/test? | Exit evidence |
|---:|---|---|---|
| 1 | Write rate-limiter interface, fake, atomic-RPC design, and unit/concurrency tests | No | Unit test report + reviewed RPC contract; no secrets. |
| 2 | Build attestation parser/verifier with fixture corpus and Android key-generation wrapper | No | Valid/invalid fixture suite; physical target capability report. |
| 3 | Add fail-closed `DeviceCredentialStore` design/tests and backup-exclusion design | No | Instrumented secure-storage failure test proves no plaintext fallback. |
| 4 | Extend a future Realtime client contract for join token, refresh, `system`, close, and redacted diagnostics | No for mocked protocol tests | Raw-Phoenix fixture tests; no production endpoint. |
| 5 | Implement local ES256 signer/JWKS claim tests with ephemeral keys | No | Signature/claim negative test report. |
| 6 | Obtain explicit staging approval; provision isolated project/secrets/accounts; apply approved staging migrations | **Staging only** | Before/after inventory and exact deployed artifact hashes. |
| 7 | Deploy staging issuer, test Android attestation, REST/RPC RLS, and Realtime matrix | **Staging only** | Machine-readable test log with redaction and manual TV checklist. |
| 8 | Resolve/approve Realtime revocation contract, update review artifacts if needed, then request production approval | No production change in this step | Owner-approved contract plus staging evidence. |

## 10. Approval boundary

This report intentionally does not approve or perform any deployment. Before requesting production migration approval, the project still needs:

1. a reviewed implementation of the limiter and verifier;
2. a documented accepted Realtime revocation contract;
3. successful isolated staging evidence for the complete test matrix;
4. review updates for any schema/protocol changes revealed by that work; and
5. explicit owner approval for the production change.

PR #1 remains open and unmerged. No production database, RLS, publication, Edge Function, signing key, secret, or data was changed by this implementation-readiness review.
