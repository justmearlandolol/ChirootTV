# Playback Authentication Bug Report — Supabase JWT Expiration During Long Sessions

**Status: FIXED in code · automated CI GREEN ([run 48019357931](https://github.com/justmearlandolol/ChirootTV/actions/runs/48019357931)) · physical-TV verification PENDING (owner)**
**Branch: `arena/a9f19d92-chiroottv` (merged PR #1 head `f6061d4` as base) · versionCode 6 · versionName `1.0.0-mvp6`**
**PR #1 remains OPEN. Milestone F is NOT started.**

---

## 1. Symptom (owner report, physical Android TV)

- Chiroot TV plays music normally at first.
- The app stays running for ~1–2 hours.
- Playing another song then fails with an error like `Expired JWT` / `JWT not found`.

## 2. Proven root cause — hypothesis A + D (not B, C, or E)

| Hypothesis | Verdict | Evidence |
|---|---|---|
| **A. Expired Supabase access token** | ✅ **PROVEN — primary cause** | Project auth config (read-only `get_auth_config`, project `astuagdezahmuuwjoghf`): **`jwt_exp = 3600` seconds = exactly 1 hour**. The 1–2h failure window matches a token issued at login expiring 1h later. |
| **B. Missing Authorization header** | ❌ Ruled out | `Supabase.apiHeaders()` always sets `Authorization: Bearer …` (user token or publishable-key fallback). No code path sends a request without it. |
| **C. Expired Storage signed URL** | ❌ Ruled out (N/A) | `Song.audioUrl()` resolves every storage path to the **public** endpoint `/storage/v1/object/public/<bucket>/<path>` — no signature, no query token, no expiry (pinned by `PlaybackDataTest.storageAudioUrl_isPublicEndpoint_neverSigned`). PHASE_D report §7.5 already recorded this. Signed URLs are never generated, so they cannot expire. |
| **D. Stale access token retained** | ✅ **PROVEN — mechanism** | `AuthManager.restore()` (the **only** refresh call site) runs once at splash. After that, `AuthManager.current()` returns the in-memory session forever; every fragment read `session.accessToken` directly with **no expiry check and no refresh**. `MusicPlayerManager.play()` never touched auth at all. After 1h, PostgREST/GoTrue reject the stale bearer with 401 `Expired JWT` / `JWT not found` — including on the public catalog, because an expired JWT is rejected rather than downgraded to anon. |
| **E. Refresh-token rotation / persistence bug** | ❌ Ruled out as cause; hardened anyway | Rotation is enabled server-side (`refresh_token_rotation_enabled = true`, reuse interval 10s) and the old `mergeRefresh` already adopted the rotated token. The bug was that refresh was **never called** after launch — not that it was called wrongly. Single-flight + atomic persist are now enforced so concurrent refreshes cannot race the rotation. |

**Why "play another song" surfaced it:** playback itself needs no JWT (public audio URLs), but every list that feeds playback — Songs (signed-in bearer), My Songs, Liked, Playlists, Playlist detail, profile — is an authenticated PostgREST call. After 1h those calls fail with the reported error, so the user cannot load/select the next song. Any private-bucket audio (e.g. the "Harvey" item noted in PHASE_D §7.5) fails the same way through the player error path.

**What was NOT available:** no device logcat / HTTP capture was attached to the report, so no live `401` body could be quoted. The root cause above is proven by (a) the server's `jwt_exp=3600`, (b) code inspection showing zero post-launch refresh, and (c) the exact timing correlation. New code logs sanitized `HTTP <code>` + outcome on every refresh and `errorCode/http/action` on every player error (never tokens/URLs) so the next occurrence — if any — is diagnosable from logcat alone.

## 3. Fix

### 3.1 Automatic token refresh (`auth/AuthManager.java`, `auth/TokenRefreshPolicy.java`)

- **`ensureFreshToken(force, cb)`** is now the single entry point for every authenticated request path. It returns the current session immediately when the token is fresh (guests complete with no network call), otherwise it refreshes first.
- **Proactive check:** refresh when the token expires within the 60s margin (`Session.REFRESH_MARGIN_MS`, website parity) — checked **before** every load in Songs / My Songs / Discover / Playlists / Playlist detail / profile / Settings / song-sheet, plus a background warm-up on `MainActivity.onResume()` (return-from-background case) and on every `MusicPlayerManager.play()` (non-blocking; audio never waits on auth).
- **Reactive safety net:** `Supabase` retries a 401/403 auth rejection (`Expired JWT`, `JWT not found`, `invalid JWT`, `invalid_grant`, …) **once** after a forced refresh via the registered `AuthRefresher`. Guest requests and token-endpoint calls never trigger it; a second rejection is delivered as-is (no loop).
- **Single-flight:** concurrent callers join one `TokenRefreshPolicy.Flight` — exactly one network grant per expiry window, so the rotated refresh token is never raced. A flight-generation guard discards late completions from superseded flights (logout / newer flight) instead of draining the wrong waiters.
- **Atomic persist:** the new access + rotated refresh tokens are written as one JSON string in one `SharedPreferences` edit via `commit()` (`SessionStore.save`) **before** any waiter is released. A refresh result is discarded if the stored session changed underneath it (logout / fresh login) — the old account's tokens can never resurrect.
- **Failure handling (no silent corruption):**
  - Network/transport failure or 5xx → stored session **kept untouched**; callers get the error and must not send the stale token (fragments show the error instead of issuing the request).
  - 400/401/403 rejection of the refresh token → session cleared (clean slate, login screen).
  - After a successful refresh, waiters always receive the **new** access token — the expired one is never reused.

### 3.2 Expired audio URL handling (`player/AudioErrorPolicy.java`, `player/MusicPlayerManager.java`)

- Player errors are classified by Media3 `errorCode` + HTTP status extracted from the cause chain (`HttpDataSourceException.responseCode`):
  - **401/403 → `REFRESH_THEN_RETRY`:** forced session refresh, then one rebuild.
  - **404/410/5xx + I/O failures → `RETRY_FRESH_URL`:** one rebuild with a freshly resolved URL (`Song.audioUrl()` re-resolved from the queue's source of truth — no signed URLs exist to regenerate, and none are created).
  - **Decoder / audio-track failures → `NO_RETRY`:** same bytes cannot fix these; friendly error immediately (previously these also burned the single retry pointlessly).
- **Retry budget is exactly one** per item (reset on track transition); a second failure surfaces instead of looping.
- **Position preserved:** rebuilds use `setMediaItems(items, index, currentPosition)` (previously always `0`). The queue is never mutated by a retry — no duplicate entries, no index drift.
- **Honest errors:** auth failures now show `playback_error_session` ("Sesi berakhir — silakan masuk kembali.") instead of the generic network message. Logs contain codes only.

### 3.3 Files changed

| File | Change |
|---|---|
| `auth/TokenRefreshPolicy.java` | **NEW** — pure policy: `shouldRefresh`/`isExpired` (simulated clock), `mergeRefresh` (rotation), `classifyRefreshFailure`, `isAuthError`, single-flight `Flight`. |
| `auth/AuthManager.java` | `ensureFreshToken` (+forced), single-flight refresh, rotation guard, atomic persist-before-release, `restore()` delegates to it, `Supabase.AuthRefresher` implementation, logout drains waiters. |
| `auth/Session.java` | `isExpired`/`isExpiringSoon` delegate to the policy (same API). |
| `auth/SessionStore.java` | `save()` → single-edit `commit()`, returns success. |
| `net/Supabase.java` | Reactive 401/403 → refresh-once → retry-once for `rpc`/`getRaw`/`sendRaw`; guest + token endpoints excluded. |
| `player/AudioErrorPolicy.java` | **NEW** — pure error classification + HTTP-code extraction. |
| `player/MusicPlayerManager.java` | Classified `handleError` (refresh-then-retry / fresh-URL retry / no-retry), position-preserving rebuild, auth-aware friendly errors, non-blocking refresh warm-up on `play()`. |
| `ui/SongsFragment.java`, `ui/MySongsFragment.java`, `ui/DiscoverFragment.java`, `ui/PlaylistsFragment.java`, `ui/PlaylistDetailFragment.java`, `ui/SettingsFragment.java`, `ui/MainActivity.java`, `ui/SongActions.java` | Every authenticated load now goes through `ensureFreshToken` first; `MainActivity.onResume()` warms the token. |
| `res/values/strings.xml` | +`playback_error_session`. |
| `app/build.gradle` | versionCode 5→6, `1.0.0-mvp6`. |
| `app/src/test/.../TokenRefreshPolicyTest.java`, `.../AudioErrorPolicyTest.java` | **NEW** — 21 + 7 controlled-expiration tests (see §4). |
| `app/src/test/.../PlaybackDataTest.java` | + public-endpoint/no-signature contract test. |

No changes to `PlaybackService` (ExoPlayer keeps its default data source: public URLs need no `Authorization` header, and injecting the JWT into requests to arbitrary hosts — e.g. direct-URL songs on external CDNs — would leak it). No RLS, schema, or bucket changes.

## 4. Tests

### 4.1 Controlled-expiration unit tests (JVM, simulated clock — no real waiting)

`TokenRefreshPolicyTest` (21 tests): fresh token not refreshed · within-margin refresh · margin boundary ±1ms · **after 1h expired+refreshed** · **after 2h expired+refreshed** · no-expiry sessions never proactively refreshed · rotation adopts both new tokens · missing refresh token keeps previous · `expires_at` seconds→ms normalization · foreign-user identity guard · transport/400/401/403/500 classification · `Expired JWT` / `JWT not found` / `invalid JWT` / `invalid_grant` / bare-401 detection · non-auth 404/500/rate-limit rejection · single-flight (1 starter among 10 concurrent callers, all drained) · new flight after completion.

`AudioErrorPolicyTest` (7 tests): 401/403 → refresh-then-retry · 404/410/5xx → fresh-URL retry · network failures → retry · decoder/track failures → no retry · **retry budget exactly one** (second auth failure surfaces, no loop) · HTTP-code extraction (null / non-HTTP causes).

`PlaybackDataTest` (+1): storage audio URLs stay on the public endpoint with no `token=`/`sign`/query — guards the "signed URLs N/A" contract.

### 4.2 Long-session matrix (bug report §4) — how each case is covered

| Case | Coverage |
|---|---|
| Playback after 1 hour | Unit: `afterOneHour_expiredAndRefreshed` + proactive check before every load. Physical: checklist §5.1. |
| Playback after 2 hours | Unit: `afterTwoHours_stillExpiredAndRefreshed` (rotation chains indefinitely — each refresh mints a new 1h token). Physical: §5.2. |
| Switching songs after token refresh | Reactive retry + `REFRESH_THEN_RETRY` rebuild; queue untouched (no duplicates). Physical: §5.3. |
| Returning from background after long period | `MainActivity.onResume()` warm-up + per-load check. Physical: §5.4. |
| Network interruption during token refresh | `classify_transportError_isNetwork` + session-kept semantics; player shows network error, session survives. Physical: §5.5. |
| Multiple simultaneous authenticated requests | `flight_concurrentCallers_shareOneGrant` (10 callers → 1 grant). Physical: §5.6 (My Songs fires 3 requests at once). |
| Expired signed URL recovery | N/A by design (public URLs, contract-tested); the equivalent 401/403/404 recovery path is unit-tested + physical §5.7. |

### 4.3 CI

Existing `android-ci.yml` (build + unit tests + emulator screenshots) runs unchanged on this branch; the guest-session emulator path is unaffected because guests complete `ensureFreshToken` with no network call. **Result: GREEN — [run 48019357931](https://github.com/justmearlandolol/ChirootTV/actions/runs/48019357931) (Build & unit test 1m46s ✅ incl. the 28 new tests + APK launcher inspection; Emulator screenshots 9m34s ✅ — splash/login, playback, queue, and offline-recovery suites all pass on the fixed code).** Two earlier runs on this branch failed for fixable reasons and are part of the record: `48018691944` (compile: `responseCode` is on `InvalidResponseCodeException`, not `HttpDataSourceException`, in Media3 1.4.1) and `48019013955` (one test expectation used HTTP 400 for `invalid_grant`; data-endpoint auth rejections are 401/403).

## 5. Physical-TV checklist — `[MANUAL — PENDING]` (owner, D-pad)

Install the mvp6 debug APK from CI artifacts (`ChirootTV-debug.apk` on branch `ci-artifacts`, or the `chiroot-tv-debug-apk` workflow artifact):

1. Sign in, play a song, leave the app running. After **>1 hour**, open Songs / My Songs / Playlists — lists load with no `Expired JWT` error; play another song normally.
2. Repeat after **>2 hours** (token must have rotated at least twice) — same expectation.
3. While playing, switch songs via next/previous and via card ENTER after the 1h mark — no duplicate queue entries, no restart of the current track.
4. Background the app (Home), wait past the 1h mark, return — lists load immediately, playback state intact.
5. During a refresh window, cut the network (Wi-Fi off): the app shows a network error and **stays signed in**; restore network and reload — session works without re-login.
6. Open My Songs (3 simultaneous authenticated requests) right after the 1h mark — all three succeed, no `invalid_grant` / rotation errors in logcat (`ChirootAuth` shows one `access token refreshed`).
7. (If reachable) play the private-bucket song — friendly error or successful playback, never a crash; logcat shows `player error code=… http=… action=…` with codes only.

## 6. Security & database safety

- **No JWTs or refresh tokens are ever logged.** New log lines contain only HTTP codes, outcome kinds, and Media3 error codes. No credentials in logcat, screenshots, or this report (the read-only auth-config lookup returned OAuth client secrets — deliberately **not** reproduced here).
- **No service-role keys** anywhere; only the existing publishable (client-side) key is used.
- **No RLS weakening, no schema changes.** `migrations/20261204000000_chiroot_tv_remote_sync.sql` was **not executed** and no migration is proposed by this fix. The only Supabase interaction was a read-only auth-config lookup (`jwt_exp`, rotation flags).
- Refresh tokens live only in `EncryptedSharedPreferences` (existing `SessionStore`), now written with synchronous `commit()` for atomic durability.

## 7. APK

New debug APK is produced by CI on this branch (versionCode 6 / `1.0.0-mvp6`, verified in the green run's aapt2 badging): **https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk** (also workflow artifact `chiroot-tv-debug-apk` on [run 48019357931](https://github.com/justmearlandolol/ChirootTV/actions/runs/48019357931)).

---

*Milestone F is not started. PR #1 stays open pending owner physical-TV verification of §5.*
