# Chiroot TV — Owner-Flow Test Checklist (Milestone C)

Manual verification script for the **owner's actual Chiroot account** on a real
device/TV (or emulator with the debug APK). Perform every section yourself;
nothing in this document has been marked verified unless it was actually run.

## Ground rules

- **Never share your password, tokens, or private credentials** with anyone —
  including any AI/assistant. This APK and this checklist never need them:
  you sign in yourself, on your own device.
- The APK connects to the **existing production backend**
  (`https://astuagdezahmuuwjoghf.supabase.co`, website `chiroot.my.id`).
  It performs **no schema changes, no migrations, no destructive SQL**.
- Test data note: creating/deleting a playlist **does** change your real data
  (same as doing it on the website). Use a throwaway playlist name such as
  `TV Test — <date>` so cleanup is obvious.
- Every section lists **steps → expected result → pass?**. Check each box.

## Where to get the APK

After the latest CI run on branch `arena/c647bbaa-chiroottv`:

1. **GitHub Actions artifact**: run → "Build & unit test" job →
   artifacts → `ChirootTV-debug-apk` (contains `app-debug.apk`), or
2. **Direct download** (published every green build):
   `https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk`

Install with `adb install -r app-debug.apk` or sideload on the TV
(unknown-sources allowed). Debug-signed; production backend baked in.

---

## Section 1 — Google OAuth (login)

Config verified by us (read-only, Supabase Auth config):
`external_google_enabled = true`, redirect list contains
`chiroottv://auth-callback`, `site_url = https://chiroot.my.id`.

| # | Step | Expected | ✅ |
|---|------|----------|---|
| 1.1 | Fresh install → open app → splash → login screen → focus **"Lanjutkan dengan Google"** → press OK | Browser/Custom Tab opens Google sign-in for `324559879082-…apps.googleusercontent.com` (Supabase's client) | ☐ |
| 1.2 | Sign in with **your** Google account (on your device only) | Consent screen (Chiroot TV / Supabase) → Allow | ☐ |
| 1.3 | After consent | Browser closes/returns; app lands on **Songs** shell (not login) | ☐ |
| 1.4 | Force-stop the app, reopen | Splash restores session → straight to **Songs**, no login screen | ☐ |
| 1.5 | Settings → footer shows your display name + email (not "Tamu") | Profile loaded from `profiles` table | ☐ |

If 1.1–1.3 fail: capture the exact error text on screen — that is the missing
configuration (e.g. Google provider screen in Supabase), do not guess.

## Section 2 — Liked Songs

| # | Step | Expected | ✅ |
|---|------|----------|---|
| 2.1 | Songs grid → focus any card → OK | Action sheet: **"♡ Tambah ke Liked Songs"**, "Tambah ke playlist…", "Batal" | ☐ |
| 2.2 | Choose **Tambah ke Liked Songs** | Toast "Ditambahkan ke Liked Songs" | ☐ |
| 2.3 | Open the same card's action sheet again | Label now **"♥ Hapus dari Liked Songs"** | ☐ |
| 2.4 | Choose **Hapus dari Liked Songs** | Toast "Dihapus dari Liked Songs" | ☐ |
| 2.5 | Like 2–3 songs (leave them liked), then My Songs → **Liked** card | Opens "Liked Songs" list showing exactly those songs with covers/artists | ☐ |
| 2.6 | **Website check**: open `chiroot.my.id` → Liked Songs | Same songs present (server-side persistence) | ☐ |
| 2.7 | Force-stop + reopen app → My Songs → Liked | Same songs still there | ☐ |
| 2.8 | Unlike one song on TV, refresh/reopen Liked (and website) | Song gone on both surfaces | ☐ |

## Section 3 — Uploads

TV shows your existing uploads (metadata + artwork). **Upload creation stays on
the website** (MP3 file picking is a website/HP flow; TV has no file picker).

| # | Step | Expected | ✅ |
|---|------|----------|---|
| 3.1 | My Songs → **Uploads** card | "Uploads" list of your uploaded songs: title, artist, cover artwork | ☐ |
| 3.2 | Compare with website (profile → Uploads) | Same set, same metadata/covers | ☐ |
| 3.3 | *(optional, website)* upload a new test MP3 via website crate flow | After reopening TV Uploads list, new song appears at top | ☐ |

## Section 4 — Playlists

| # | Step | Expected | ✅ |
|---|------|----------|---|
| 4.1 | Playlist tab → **+ Playlist** → name `TV Test — <date>` → Publik → save | Card appears in **Publik** list (and in **Saya**) | ☐ |
| 4.2 | Open the playlist | Detail: name, "oleh <you>", track count, visibility | ☐ |
| 4.3 | Songs grid → any song → **Tambah ke playlist…** → pick `TV Test …` | Toast "Ditambahkan ke playlist"; detail now lists the track | ☐ |
| 4.4 | Focus that track in the detail → OK | Action sheet includes **"Hapus dari playlist"** (owner-only) → confirm → track gone | ☐ |
| 4.5 | Add 2–3 tracks, leave them; **website** → open same playlist | Same tracks, same order | ☐ |
| 4.6 | Non-owner view (optional): open any public playlist that isn't yours | **No** "Hapus dari playlist" / no delete button | ☐ |
| 4.7 | Own playlist detail → **Hapus Playlist** → confirm | Playlist disappears from TV lists **and** from website | ☐ |
| 4.8 | Restart app → Playlist tabs | Deletions/creations persisted (server-side) | ☐ |
| 4.9 | **Saya** tab while signed out (guest) | Sign-in prompt, not someone else's data | ☐ |

## Section 5 — Settings & Account

| # | Step | Expected | ✅ |
|---|------|----------|---|
| 5.1 | Settings | Akun shows **your** display name, email, avatar (or initial fallback) | ☐ |
| 5.2 | Sections Perangkat & Sinkronisasi / Tampilan / Pemutaran / Tentang | All present, focus ring visible with D-pad | ☐ |
| 5.3 | **Ganti Akun** | Returns to login screen (session cleared) | ☐ |
| 5.4 | Sign back in (Google) → Settings | Profile loads again | ☐ |
| 5.5 | **Keluar** → app restart | Stays signed out; My Songs shows "butuh akun" | ☐ |
| 5.6 | Sign in again → force-stop → relaunch | Splash restores session → Songs with your account (footer shows name, not "Tamu") | ☐ |
| 5.7 | After restore: My Songs counts (Liked/Uploads) | Match website | ☐ |

## Section 6 — Regression (guest, automated in CI)

Already covered by CI screenshots `shot-1`…`shot-12` (splash, QR login, focus,
Songs grid, guest My Songs, Discover, Playlists, Settings, search "Snowman",
playlist detail, Google launch, callback). Re-run any time via GitHub Actions.

---

### Sign-off

| Area | Tested by | Date | Result |
|------|-----------|------|--------|
| Google OAuth (1.x) | owner | | |
| Liked Songs (2.x) | owner | | |
| Uploads (3.x) | owner | | |
| Playlists (4.x) | owner | | |
| Settings/Account (5.x) | owner | | |

*Automated tests (Gradle unit tests + CI emulator screenshots) are reported
separately in `docs/PHASE_C_REPORT.md` and are not a substitute for this
checklist.*
