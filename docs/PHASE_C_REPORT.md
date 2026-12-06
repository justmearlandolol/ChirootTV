# Chiroot TV — Phase C Final Verification Report

**Status: conditionally accepted by owner → verification pass completed.
Milestone D gated on owner confirmation of this report.**

| Item | Value |
|---|---|
| Branch | `arena/c647bbaa-chiroottv` (unchanged, pushed) |
| Latest green CI run | `47494408626` — *Build & unit test* ✅ / *Emulator screenshots* ✅ |
| Debug APK for manual testing | artifact `ChirootTV-debug-apk` on that run, or https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk (5,888,352 B, build `cdc3f49`) |
| Manual checklist | `docs/OWNER_TEST_CHECKLIST.md` — **owner executes; results pending** |
| GitHub PR | **#1 OPEN** — not merged, not closed; branch intact |
| DB migration | **UNEXECUTED** (see §6) |

> Test types are labeled **[AUTO]** (executed by CI/unit tests, results below)
> or **[MANUAL — PENDING]** (must be executed by the owner; nothing is marked
> verified until the owner runs it).

---

## 1. Automated test results [AUTO]

Latest green run `47494408626` (same results on `47492406315`, `47491302155`
build leg, etc.):

| Check | Result |
|---|---|
| `./gradlew --no-daemon assembleDebug testDebugUnitTest` | ✅ |
| `ChirootApiTest` — 12 assertions pinning website-parity query contracts (SONG_SELECT/PL_SELECT, search/sort/page builders, create/delete/logout endpoints) | ✅ |
| `SongModelTest` — parse, coverUrl fallback, duration label | ✅ |
| `PlaylistModelTest` — position ordering, orphan-track drop | ✅ |
| Legacy `CryptoTest` / `SessionTest` / `QrUrlTest` | ✅ |
| Local static gates before each push: workflow YAML parse, every `res/**/*.xml` parse, `bash -n` over extracted run steps, cross-check that every `R.id`/`R.string`/`R.drawable`/`R.layout` referenced from Java exists, duplicate-resource scan, brace balance | ✅ |

## 2. Emulator screenshot verification [AUTO]

All captured on API29 emulator (density 320) against the **production**
backend, guest session, published to branch `ci-screenshots`
(`docs/screenshots/` mirror):

| Shot | Screen | Verified content |
|---|---|---|
| shot-1 | Splash | Logo + "Memulihkan sesi…" — first-frame-gated routing (no black flash); pixel-verified |
| shot-2 | Login | QR + security code + timer (real QR session) |
| shot-3 | Login focus | Lime focus ring on login button (D-pad) |
| shot-4 | Songs | Public catalog grid with **real cover art** (24-song page), nav pill, guest footer |
| shot-4b | Songs | **Lime focus ring on a song card** (D-pad grid focus) |
| shot-5 | My Songs | Honest guest state "My Songs butuh akun" + Masuk |
| shot-6 | Discover | Hero "Katalok Terbaru" + live count + recommendation covers |
| shot-7 | Playlists | Publik tab with live playlist card (track count reflects owner's real-time data) |
| shot-8 | Settings | All five board sections present, lime-outline focus |
| shot-9 | Songs search | Query **"Snowman"** → real result (Sia) with cover, IME dismissed |
| shot-10 | Playlist detail | "Main shi" — creator, track count, ordered real track list |
| shot-11 | **Google OAuth launch** | Pressing "Masuk dengan Google" **opens Chrome** (first-run "Welcome to Chrome" dialog over the app) — see §4 |
| shot-12 | **OAuth callback** | Deep link `chiroottv://auth-callback?code=…` delivered to `AuthCallbackActivity` → processing → login screen with error extras — see §4 |

Verification method: PIL pixel forensics (unique-color counts, region color
sampling, `ImageChops` diffs — e.g. shot-11 proven to be a *new* full-screen
diff vs all prior shots; the in-session image viewer proved unreliable and was
not trusted).

## 3. Owner-flow features implemented this pass (for manual testing)

Wired so the owner checklist is actually executable on TV:

- **Like toggle** — action sheet on any song: "♡ Tambah ke Liked Songs" /
  "♥ Hapus dari Liked Songs" → `POST/DELETE song_likes` (exact website
  contract, incl. `user_id+song_id` delete path).
- **Add to playlist** — "Tambah ke playlist…" → picker of the user's playlists
  → RPC `playlist_add_song`.
- **Remove from playlist** — owner-only row in playlist detail track action
  sheet → `DELETE playlist_items?id=…&playlist_id=…` (website parity).
- **Liked Songs view** — My Songs → Liked opens a real list (song_likes join,
  covers/artists), not just a count.
- **Uploads view** — My Songs → Uploads opens the user's uploaded songs
  (`owner_id` query) with metadata + artwork.
- **Playlists** — create (name+visibility), open, delete (owner-gated),
  ownership checks (`owner_id == session.userId` gates delete/remove rows).
- **Settings/account** — profile load, Ganti Akun + Keluar (clears local
  session, `POST /auth/v1/logout`), session restore via splash.
- Guest paths unchanged and honest (sign-in prompts, no mock data).

## 4. Google OAuth verification [AUTO parts] + [MANUAL pending]

### Config verified (read-only, Supabase Auth config API)

- `external_google_enabled = true` (client id `324559879082-…apps.googleusercontent.com`)
- Redirect allow-list **contains `chiroottv://auth-callback`** ✓ (as you configured — not re-requested)
- `site_url = https://chiroot.my.id`

### Automated

1. **Launch** [AUTO]: shot-11 — D-pad ENTER on "Masuk dengan Google" →
   `GoogleLogin.start` issues the Supabase `/auth/v1/authorize?provider=google&
   code_challenge=…&redirect_to=chiroottv://auth-callback` intent → **Chrome
   opens** (welcome dialog visible over the app). Browser-launch plumbing ✓.
2. **Deep-link callback** [AUTO]: shot-12 + activity log —
   `am start -a VIEW -d chiroottv://auth-callback?code=invalid_ci_probe` →
   `AuthCallbackActivity` receives it (`cmp=…AuthCallbackActivity` logged) →
   parses `code` → PKCE exchange path runs → failure/absent-verifier path →
   `LoginActivity` started **with error extras** (`has extras` logged, then
   clean finish). Intent-filter → activity → error-surfacing chain ✓ end-to-end
   minus a *real* authorization code.

### Pending manual (checklist §1)

Real Google sign-in completion, consent screen, session establishment on
device, correct screen after return, and restore after restart — **[MANUAL —
PENDING owner run]**. If anything fails, the checklist requires capturing the
exact on-screen error; no configuration is assumed missing (provider +
redirect are confirmed present).

## 5. Owner-flow test results [MANUAL — PENDING]

**Not yet executed.** By instruction, no owner-flow feature is marked
verified. The owner runs `docs/OWNER_TEST_CHECKLIST.md` with the debug APK
(§header links): Liked add/remove + persistence + website sync, Uploads
display (+ optional website-upload → TV refresh), playlist
create/open/add/remove/delete + ownership + website sync, Settings profile /
switch / sign-out / session restore. Sign-off table at the end of the
checklist feeds back into this report.

Notes for the tester:

- Use a throwaway playlist name (`TV Test — <date>`); playlist actions touch
  your **real** production data (same as the website).
- Upload *creation* remains a website flow (TV has no file picker); the
  checklist verifies TV **display** of uploads and website→TV sync.

## 6. Database safety [AUTO-confirmed]

- `migrations/20261204000000_chiroot_tv_remote_sync.sql` — **NOT executed**,
  remains file-only. Awaiting explicit owner approval.
- No schema modifications, no RLS changes, no destructive operations this
  phase. Supabase usage was SELECT-only queries + Auth **config read**
  (`get_auth_config`) + normal app API traffic (reads, playlist/like writes
  the app itself performs through existing RLS).
- Proposed future DB changes: none pending.

## 7. Known issues / remaining blockers

1. **Owner manual testing not started** (§5) — the only gate for Phase C
   full approval.
2. **Google OAuth end-to-end with a real account** untested on-device (§4
   manual part). Config side is confirmed; emulator stopped at Chrome
   first-run welcome (expected without D-pad browser interaction).
3. **Auth error text can be overwritten** by the QR status ticker on the
   login screen after the callback error is shown (minor UX; error does
   display first — `EXTRA_AUTH_ERROR` → status).
4. **Chrome first-run dialog** appears on a fresh emulator when OAuth opens
   the browser — irrelevant on real TVs with an already-configured browser;
   noted for CI expectations.
5. **Mini-player / Media3 / Now Playing / sync** — intentionally NOT
   implemented (Milestone D+). Song taps show a "Milestone D" toast.
6. **Duplicate CI runs** (push + platform-opened PR #1) fire per commit; APK
   publish is push-only with retry; screenshot publish retries409 races.
7. In-session image viewer intermittently served wrong images; all screenshot
   claims above were validated by pixel forensics instead.

## 8. GitHub PR status

- **PR #1 "Arena/c647bbaa chiroottv": OPEN** — not merged, not closed.
- Branch `arena/c647bbaa-chiroottv` intact; all work committed here.
- `ci-artifacts` (APK) and `ci-screenshots` (12 shots) branches updated by CI.

---

## 9. Physical-TV "Open disabled" launch bug — root cause & fix

**Status: root cause fixed and proven on emulator + APK; final confirmation
= owner re-install on the physical TV (pending).**

### Root cause

`SplashActivity`'s intent-filter declared **only**
`android.intent.category.LEANBACK_LAUNCHER`. Android TV's Apps manager
"Open" button resolves the launch intent with
`PackageManager.getLaunchIntentForPackage()`, which matches
`ACTION_MAIN + CATEGORY_LAUNCHER` **only** — no match → `null` → greyed-out
Open button. TV home (leanback) would have resolved it, but the Apps-manager
path never could. (Confirmed by symptom + fixed by adding the missing
category, verified in the built APK below.)

### Exact manifest change (`app/src/main/AndroidManifest.xml`)

One activity, **two** intent-filters (categories inside a single filter are
AND-ed, so they must be separate filters):

```xml
<intent-filter>
    <action android:name="android.intent.action.MAIN" />
    <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
</intent-filter>
<intent-filter>
    <action android:name="android.intent.action.MAIN" />
    <category android:name="android.intent.category.LAUNCHER" />
</intent-filter>
```

Also: `versionCode 1 → 2`, `versionName "1.0.0-mvp1" → "1.0.0-mvp2"`.
Package id `id.my.chiroot.tv`, Supabase config, schema — untouched.

### APK inspection evidence [AUTO] (run `47602696629`, aapt2 on final APK)

```
package: name='id.my.chiroot.tv' versionCode='2' versionName='1.0.0-mvp2' …
launchable-activity: name='id.my.chiroot.tv.ui.SplashActivity'  label='' icon=''
leanback-launchable-activity: name='id.my.chiroot.tv.ui.SplashActivity' …
manifest categories: LEANBACK_LAUNCHER=1 LAUNCHER=1
ASSERT OK: package id.my.chiroot.tv + launchable SplashActivity
```

### Emulator launcher-path test [AUTO] (same run)

```
resolve LAUNCHER      -> id.my.chiroot.tv/.ui.SplashActivity   (asserted, else fail)
resolve LEANBACK      -> id.my.chiroot.tv/.ui.SplashActivity   (asserted, else fail)
monkey -c android.intent.category.LAUNCHER 1 → "monkey LAUNCHER launch issued"
logcat Displayed SplashActivity → splash drawn; shot-1 captured via this path
```

So the app now starts **through the launcher intent** (not an explicit
`am start -n`), which is exactly what the TV's Open button does. D-pad after
launch remains covered by shot-3 (focus ring).

### New APK

- `https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk`
  — **5,888,320 B, versionCode 2 / 1.0.0-mvp2** (run `47602696629`), also as
  artifact `ChirootTV-debug-apk` on that run.

**Pending:** owner installs `1.0.0-mvp2` on the physical TV → Open enabled →
app launches. Until the owner confirms on-device, this bug is *fixed in
build, awaiting physical-TV verification*.

---

**Next step: owner runs the checklist (APK link above) + retests TV Open with
`1.0.0-mvp2` → reports results → this report is updated with the sign-off
table → Phase C approval → only then Milestone D (Media3 playback & Now
Playing).**
