# Chiroot TV — Milestone C Report

Native implementation of **Songs, My Songs, Discover, Playlists, and Settings** —
Java Android Views, real Supabase backend, Chiroot dark/lime TV UI, full D-pad
navigation. Verified by Gradle unit tests and emulator screenshots for every
completed screen (GitHub Actions only).

**CI run:** `47478991199` — *Build & unit test* ✅ / *Emulator screenshots* ✅
(previous green run `47476525316` also both ✅).

---

## Completed features

### Shell (`MainActivity`)
- Left sidebar per UI board: logo **Chiroot**, nav **Songs / My Songs / Discover /
  Playlist / Settings**, lime pill on the active item, guest footer
  "Tamu — jelajahi tanpa akun" + **Masuk** (→ `LoginActivity`).
- Fragment host with D-pad-friendly focus: sidebar → content, `nextFocus*`
  wired for deterministic search entry; visible focus = lime outline/fill.
- Deep link extra `open_playlist <id>` opens a playlist detail (used by CI shot-10).

### Songs (`SongsFragment`)
- Grid of the real public catalog: `GET /rest/v1/songs?select=<SONG_SELECT>&
  visibility=eq.public&order=published_at.desc.nullslast&limit=24` — identical
  contract to the website (`js/app.js`).
- Real search: 350 ms debounce, `or=(title.ilike.*,owner_name.ilike.*)`,
  **Batal** closes the row. Verified with term **"Snowman"** → result card (Sia).
- Sort cycling (Terbaru/Terlama/A–Z), **Muat lebih banyak** offset paging when a
  full page (24) returns.
- Cover art via `CoverLoader` (public bucket URLs) with lime ♪ fallback glyph.

### My Songs (`MySongsFragment`)
- Tabs **Liked** (purple) / **Uploads** per board: `song_likes` join and
  `owner_id=eq.<uid>` queries — account-specific, website parity.
- **Playlist Kamu** row + **Lihat Semua** → Playlists "Saya" tab.
- Guest sees the honest state **"My Songs butuh akun"** + **Masuk** (shot-5) —
  no fake data.

### Discover (`DiscoverFragment`)
- Hero "Katalok Terbaru / Lagu publik terbaru dari kreator Chiroot" with live
  count (`24+ lagu publik` when a full page returns) + section
  **Rekomendasi Untuk Kamu** (public catalog, shot-6).

### Playlists (`PlaylistsFragment`)
- Tabs **Publik / Saya / Cari**: public list `visibility=eq.public&order=
  created_at.desc,id.desc` with name/creator search; "Saya" via owner query
  (guest → sign-in prompt); **+ Playlist** create dialog (name + Publik/Privat)
  posting `{owner_id,name,visibility}`.
- Cards show cover, title, track count, creator, visibility (shot-7 — live card
  showed **11 lagu** after the owner added a track between runs; the earlier
  detail shot showed **10** — proof the data is live).

### Playlist detail (`PlaylistDetailFragment`)
- `id=eq.<id>` with embedded `playlist_items(position,songs(...))` ordered by
  position: header (name / creator / track count / visibility), **Kembali**,
  numbered track rows (shot-10 "Main shi" — Arlandogs).
- Owner controls (delete playlist, remove track) implemented and gated on
  `session.userId == owner_id`; delete via `DELETE …?id=eq.X&owner_id=eq.me`,
  remove via `DELETE playlist_items?id=eq.Y&playlist_id=eq.X` (website parity).
  Not screenshot-verified: CI runs as guest (see Blockers).

### Settings (`SettingsFragment`)
- Board sections **Akun / Perangkat & Sinkronisasi / Tampilan / Pemutaran /
  Tentang** with lime-outline focus (shot-8). Guest: "Masuk untuk sinkron…".
  Signed in: display name, email, avatar fallback, switch account, sign out
  (`POST /auth/v1/logout` with bearer — clears local session too).

### Login guest path
- **Masuk sebagai Tamu** button on `LoginActivity` → `MainActivity`
  (fresh install never blocks on auth; real guest UX).

### Data layer
- `ChirootApi` — pure query builders (website `SONG_SELECT`/`PL_SELECT` parity)
  + async CRUD over `Supabase.getRaw/sendRaw`; `Http` gained `RawCallback`
  (full headers, e.g. logout). No schema changes; **pending SQL migration still
  not executed** (awaits owner approval, per constraint).

---

## Test results (actual)

| Check | Result |
|---|---|
| `assembleDebug` | ✅ |
| `testDebugUnitTest` — `ChirootApiTest` (12 assertions: SONG_SELECT/PL_SELECT contract, search/sort/page queries, create/delete/logout endpoints) | ✅ |
| `SongModelTest` (parse, coverUrl, duration) | ✅ |
| `PlaylistModelTest` (position sort, orphan track drop) | ✅ |
| Legacy `CryptoTest`/`SessionTest`/`QrUrlTest` | ✅ |
| Emulator capture + publish, run `47478991199` | ✅ both jobs |

Static validation also run locally before push: workflow YAML parse, all
`res/**xml` parse, extracted `run:` steps `bash -n`, and automated cross-checks
that every `R.id`/`R.string`/`R.drawable`/`R.layout` referenced in Java exists.

---

## Screenshots (branch `ci-screenshots`, mirrored in `docs/screenshots/`)

| File | Screen | Verified content |
|---|---|---|
| `shot-1-splash.png` | Splash | Logo + "Memulihkan sesi…" (first-frame-gated routing) |
| `shot-2-login-qr.png` | Login | QR + timer (A+B) |
| `shot-3-login-focus.png` | Login | D-pad focus ring (A+B) |
| `shot-4-songs.png` | Songs | Real cover grid, nav pill, guest footer |
| `shot-4b-focus-grid.png` | Songs | **Lime focus ring on a song card** |
| `shot-5-mysongs.png` | My Songs | Honest guest state "butuh akun" |
| `shot-6-discover.png` | Discover | Hero + recommendations with covers |
| `shot-7-playlists.png` | Playlists | Publik tab, live playlist card |
| `shot-8-settings.png` | Settings | All five board sections |
| `shot-9-search.png` | Songs search | Query **Snowman** → real result, IME dismissed |
| `shot-10-playlist-detail.png` | Detail | "Main shi", real ordered track list |

---

## Remaining blockers / not covered

1. **Owner-account flows not screenshot-verified** (Liked/Uploads with real
   session, create/delete playlist, Settings signed-in state): CI is a fresh
   install → guest. The code paths mirror the website contract exactly and are
   unit-tested at the query layer, but an owner-credential CI (or manual run) is
   still needed for photographic proof. Guest paths are fully verified.
2. **Google sign-in** still requires the owner to add
   `chiroottv://auth-callback` to Supabase Auth **Redirect URLs** (A+B finding).
3. **Migration `20261204000000_chiroot_tv_remote_sync.sql`** remains file-only —
   intentionally not executed (approval required).
4. **Mini-player** is Milestone D (explicitly out of scope for C).
5. Duplicate CI runs (push + platform-opened PR #1) fire per commit; the publish
   step retries409 races and both runs converge to the same screenshots.
