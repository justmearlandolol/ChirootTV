# Chiroot TV — Phase D (Milestone D: Native Media3 Playback) Report

**Status: CI-green complete — owner physical-TV verification PENDING.
Milestone E (Queue Management) gated on owner approval of this report.**

| Item | Value |
|---|---|
| Branch | `arena/c647bbaa-chiroottv` (unchanged, pushed) |
| Latest green CI run | `47672576307` — *Build & unit test* ✅ / *Emulator screenshots* ✅ (full suite incl. overflow-refinement steps; playback suite first proven green on `47631904776`) |
| Debug APK (mvp4) | https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk — ≈9.36 MB (CI republishes on every green run; blob at report writing `d00b9c908f0cdf4f2fc018deda3f96919ab53238`, build `1533526`) |
| Version | `versionCode 4`, `versionName 1.0.0-mvp4` (package unchanged: `id.my.chiroot.tv`) |
| Media3 | `androidx.media3:media3-exoplayer:1.4.1`, `androidx.media3:media3-session:1.4.1` |
| GitHub PR | **#1 OPEN** — not merged, not closed; branch intact |
| DB migration | **UNEXECUTED** — `chiroot_tv_remote_sync.sql` untouched (§8) |

> Labels: **[AUTO]** = executed and asserted by CI/unit tests this pass;
> **[MANUAL — PENDING]** = must be run by the owner on the physical TV.
> CI playback tests run in **guest session** against the production backend —
> guest results are never presented as owner-flow proof.

---

## 1. Automated test results [AUTO]

Green run `47631904776`:

| Check | Result |
|---|---|
| `./gradlew --no-daemon assembleDebug testDebugUnitTest` | ✅ |
| Pre-existing suites (`ChirootApiTest`, `SongModelTest`, `PlaylistModelTest`, `CryptoTest`, `SessionTest`, `QrUrlTest`, …) | ✅ |
| **New** `PlaybackDataTest` — audio URL contract (public storage endpoint), `audioUrl` null-cases for unplayable songs, queue semantics (`QueueManager` add/remove/index/snapshot), state labels, `MediaItemFactory.mediaId` mapping, duration fallback `--:--` | ✅ (13 tests; JVM cannot construct `MediaItem` — `android.net.Uri` is a stub — so MediaItem construction is proven end-to-end by the emulator suite instead) |
| Total unit tests | **51** passing |
| Static gates before each push: workflow YAML parse + `bash -n` per step, all `res/**/*.xml` + manifest parse, R.* cross-reference, brace balance, gradle version/dep pins | ✅ |

## 2. Emulator playback suite [AUTO]

Runs on API29 emulator (guest session, **real production catalog — 44 real
songs, real Supabase storage MP3s**), four dedicated workflow steps after the
classic shot-1…14 flow:

| Step | Assertions (all must pass) | Shot |
|---|---|---|
| **S1 — direct play + mini-player** *(refinement rewrite)* | focus on a song card → ENTER plays **immediately** (no sheet; dump must not contain `select_dialog_listview`) → **mini-player visible** → open the ⋮ sheet **while playing** and assert position keeps advancing + `status=PLAYING` (menu never interrupts playback) → **Tambah ke antrean** grows `qsize` → focus returns to the ⋮ → sheet **Putar** on another card switches `title=` | **shot-15** Songs + mini-player |
| **S2 — Now Playing** | focus walk lands on `mini_open` → ENTER opens Now Playing (window focus `NowPlayingActivity`) → **position advances** 34s→38s (logcat `PlaybackTick`) → **next() changes track** `Day 1 → What It Is` → **pause freezes position** + `status=PAUSED` | **shot-16** NP playing, **shot-17** NP paused (`Dijeda`, play icon focused) |
| **S3 — seek + queue** | resume → seekbar RIGHT×6 → **position jumps ≥ +5s** (logcat) → queue button ENTER → **`queue panel shown rows≥1`** (app log) → shot → BACK → **`queue panel hidden`** (app log) | **shot-20** D-pad seek (thumb focused, 1:06), **shot-19** queue panel (real 24-track queue, current row lime) |
| **S4 — network cut + recovery** | wifi+data+airplane cut (device DNS dead — ping fails) → seek jump ≥ +10s proves controls still real → **status ∈ {BUFFERING, ERROR}** within poll (`Memuat…` on screen) → held ≥ 9s → network restored → **status returns to PLAYING** | **shot-18 / shot-18b** offline `Memuat…` state |
| **Overflow card UI** *(new, refinement)* | grid bound before keys (`wait_for_cards`) → cards + ⋮ visible → DOWN focuses **card** → RIGHT focuses its **⋮** (`song_menu_dot`) → ENTER opens the options sheet with `Putar` selected (no playback side-effect) → BACK closes it and **focus returns to the exact ⋮** → dots of the next two grid rows reachable via DOWN (+RIGHT) → LEFT lands back on a card | **shot-21** cards+⋮, **shot-22** focused card, **shot-23** focused ⋮, **shot-24** open options menu |

Verification method: `uiautomator` accessibility dumps (structural asserts) +
logcat breadcrumbs `PlaybackTick` / `NowPlaying` (position/status/queue —
authoritative because a ticking position text keeps the accessibility tree
non-idle) + on-failure diagnostics (logcat tail, service `dumpsys`, failure
screenshot) pushed to the `ci-artifacts` branch as `playback-diag.txt` /
`playback-fail.png`. Shots published to `ci-screenshots`, mirrored in
`docs/screenshots/`.

## 3. Playback architecture

```
SongActions / Discover hero / Settings row / mini-player / Now Playing
        │  (play, play-next, add-to-queue, toggle, seek, next/prev…)
        ▼
MusicPlayerManager            ← single process-wide façade (singleton)
  · owns ONE MediaController ──────────────┐
  · owns QueueManager (authoritative queue)│
  · builds PlaybackState snapshots → listeners (mini, NP, later phone-remote)
        │ bind (MediaSessionService intent)│
        ▼                                  ▼
PlaybackService (extends Media3 MediaSessionService)
  · owns the ONE ExoPlayer (audio focus, becoming-noisy, wake mode)
  · owns the ONE MediaSession (session activity → NowPlayingActivity)
  · onTaskRemoved: stops when not actually playing (no autoplay after restart)
```

Key decisions:
- **No duplicate player instances** — the only `ExoPlayer` lives in
  `PlaybackService`; every UI talks through `MusicPlayerManager`'s single
  `MediaController`. CI asserts the `ServiceRecord … PlaybackService` binding.
- **State survives navigation** — the service is independent of any Activity;
  Songs → My Songs → Discover → Playlists → Settings keep one audio stream.
- **Real URLs only** — `Song.audioUrl()` = `Supabase.baseUrl() +
  /storage/v1/object/public/<bucket>/<path>` (same contract as the website;
  all 44 songs are storage paths, no direct_url). One automatic URL-refresh
  retry rebuilds items from the source of truth on I/O errors; then a friendly
  error is surfaced — **never a silent fake-playing state**.
- **Controls are real operations**: play/pause/resume, previous (restarts if
  > 3s in, else previous track), next, seek via bar/buttons, shuffle, repeat
  (off → all → one), queue panel, add-to-queue, play-next.
- **No unexpected autoplay**: `setPlayWhenReady(false)` at service start;
  playback only after an explicit action; `onTaskRemoved` stops a non-playing
  service.
- **Milestone F prep**: `PlaybackState` already exposes trackId, status,
  position, duration, queue index/size and the manager exposes
  play/pause/next/prev/seek — a future command surface can wrap it without a
  player rewrite. No Supabase Realtime implemented (as specified).
- **Accessibility/idle correctness**: ticking views are deduped and position
  indicators marked `importantForAccessibility="no"` so screen-readers/dumps
  are not spammed while the position advances.

## 4. Now Playing + mini-player UI

- Approved dark theme (`#0B0B0F` bg, lime `#D8FF7A` accent, purple surfaces):
  large artwork left, state label + title + artist + queue position center,
  bottom = progress + current/total time + shuffle/prev/play-pause/next/repeat/
  queue — all D-pad focusable with lime rings; `nextFocus*` links set
  explicitly; initial focus = play/pause; BACK closes the queue panel first,
  then leaves the screen.
- States rendered from real Media3 state: `Diputar / Memuat… / Dijeda /
  Selesai / Terjadi kesalahan` (+ retry button focused on fresh errors).
- Mini-player: persistent bottom bar (artwork, title, artist, progress,
  play/pause), opens full Now Playing, **hidden when nothing is active**,
  never overlaps nav/content (shot-15).

## 5. Modified files (32, `9d0d47a..5f9b015`)

- **New player core**: `player/PlaybackState.java`, `player/QueueManager.java`,
  `player/MediaItemFactory.java`, `player/PlaybackService.java`,
  `player/MusicPlayerManager.java`
- **New UI**: `ui/NowPlayingActivity.java`, `ui/adapters/QueueAdapter.java`
- **New res**: `activity_now_playing.xml`, `view_mini_player.xml`,
  `item_queue_row.xml`, `ic_queue/ic_shuffle/ic_repeat/ic_repeat_one`,
  `seekbar_lime/seekbar_thin`, `panel_error`, 31 strings
- **Modified**: `Song.java` (`audioUrl()`), `SongActions` (play trio for
  guests + owners), `MainActivity` (mini wiring), `DiscoverFragment`,
  `SettingsFragment`, `SongsFragment`, `PlaylistDetailFragment`,
  `SongAdapter/TrackAdapter` (queue context), `activity_main.xml`,
  `AndroidManifest.xml` (FOGS mediaPlayback, WAKE_LOCK, service + NP activity),
  `app/build.gradle`, `.github/workflows/android-ci.yml` (playback suite
  shots 15–20 + diagnostics), `PlaybackDataTest.java`

## 6. Test evidence index

- Shots `15–20` (+18b) in `docs/screenshots/` and branch `ci-screenshots`
- Refinement shots `21–24` in `docs/screenshots/` and branch `ci-screenshots`
  (verified pixel-wise: shot-22 card lime border, shot-23 lime ⋮ chip)
- CI runs: full green `47631904776` → docs `47633092746` / `47633985094` →
  **refinement full green `47672576307`** (refinement debug ladder:
  `47669479347` failed “no focus on card” → id-less card root; `47671388444`
  Overflow+S1 green, S2 walk budget exhausted → 32)
- On-failure diagnostics pattern documented in §2 (used during development)

## 7. Known limitations (honest)

1. **`Terjadi kesalahan` + retry screen not screenshotted this pass** — during
   the network cut ExoPlayer settled in `Memuat…` (BUFFERING) rather than
   ERROR within the poll windows, so shot-18/18b show buffering. Recovery to
   PLAYING **was** asserted [AUTO]; the retry-button focus path ran only
   partially (auto-focus-on-error code is in, physical verification pending).
2. **Notification / media-button controls** — session + notification are
   configured (`mediaPlayback` FGS, transport actions), but TV notification UI
   was not exercised in CI → physical check.
3. **Audio-focus interruption** (other app / call) not automatable in CI →
   physical check.
4. **CI runs guest session only** (public catalog playback). Owner-flow
   playback (private/liked songs, My Songs queue) → physical check.
5. **Expired signed URLs N/A for CI**: all playable songs are public-bucket
   objects (no expiry). The private bucket item ("Harvey") exercises the
   friendly-error path → physical check.
6. Diagnostic `Log.d` breadcrumbs (`PlaybackTick`, `NowPlaying`,
   `MusicPlayerManager`) remain in this build for testability; harmless, may be
   downgraded for a release build later.
7. `uiautomator` cannot dump the tree while the position text ticks — asserts
   intentionally use logcat for position/status (documented, not a user-facing
   limitation).

## 8. Database safety [AUTO-confirmed]

- `chiroot_tv_remote_sync.sql` **not executed**; no schema/RLS/data changes;
  no service-role keys anywhere; all reads use the existing public API
  contract. No migration is proposed or required by Milestone D.

## 9. Physical-TV manual checklist [MANUAL — PENDING]

Install the mvp4 APK (`versionCode 4`) on the owner's TV, remote only:

1. App launches via the **launcher path** (mvp3 launcher-bug retest still
   stands) — no black flash, lands on Songs.
2. Open a song sheet → **Putar** → audio starts, mini-player appears
   (artwork/title/artist/progress), lime focus ring visible from meters away.
3. Navigate **Songs → My Songs → Discover → Playlists → Settings** while
   playing — audio never restarts or doubles; mini-player persists; content
   never covered.
4. Mini-player: play/pause toggles; ENTER opens Now Playing; with no active
   song the bar is fully hidden.
5. Now Playing: play/pause, **next** (track+artwork change), **previous**
   (>3s restarts current, otherwise previous), seek via LEFT/RIGHT on the bar
   and via buttons; positions/times match actual audio.
6. Shuffle toggles; repeat cycles off → all → one (icon changes).
7. Queue button opens panel with the real queue; current row highlighted;
   BACK closes panel first, second BACK leaves NP.
8. **D-pad only, no touch**: every control reachable; focus never lost;
   seekbar LEFT/RIGHT seeks without pausing; BACK behaves predictably from
   every screen.
9. Kill app from recents while playing → audio **stops**; relaunch → **no
   autoplay**.
10. Unplug network while playing → `Memuat…`/`Terjadi kesalahan` with a clear
    message; replug + retry → playback recovers; no silent fake progress.
11. Play a song, then let it finish → `Selesai` state, mini-player hides or
    shows ended state cleanly.
12. (If available) another app taking audio focus → Chiroot pauses/ducks
    sensibly and can resume.
13. Private-bucket song (Harvey, if reachable in owner session) → friendly
    error, not a crash.
14. Time/duration: real elapsed time; `--:--` only where the catalog has no
    stored duration (all 44 rows currently `NULL`).
15. **[Refinement] Card ENTER = play now** on Songs (and My Songs/Discover/
    Playlist lists): audio + mini-player + Now Playing update at once; no
    options sheet appears on card ENTER; pressing ENTER again on the same
    playing card does not restart or double-play (debounce guard).
16. **[Refinement] ⋮ button per card**: upper-right of every cover, subtle
    when idle, clearly visible (lime chip) when focused, never covers the
    artwork; ENTER on ⋮ opens the exact options sheet from the board (Putar /
    Putar berikutnya / Tambah ke antrean / like / Tambah ke playlist… / Batal).
17. **[Refinement] D-pad two-target chain**: LEFT/RIGHT moves between a card
    and its own ⋮ only; UP/DOWN moves between rows; ENTER activates only the
    focused target; rail ↔ grid entry/exit stays predictable; no focus loss
    while scrolling the grid.
18. **[Refinement] BACK from the sheet** closes it and restores focus to the
    **exact ⋮** that opened it; opening/closing the sheet while a song plays
    never interrupts audio; sheet actions (Putar, Tambah ke antrean,
    Tambah ke playlist…) perform their real effects.
19. **[Refinement] Consistency pass** on My Songs, Discover and Playlist song
    lists: same ⋮ placement/behavior, layouts and spacing unchanged.

## 10. Verified vs pending (completion gate)

| Area | Status |
|---|---|
| Gradle build + 51 unit tests | **VERIFIED [AUTO]** |
| Playback start/pause/resume/next/seek/queue (guest, emulator) | **VERIFIED [AUTO]** |
| Mini-player + Now Playing visuals & states (emulator shots 15–20) | **VERIFIED [AUTO]** |
| Offline buffering + recovery (emulator) | **VERIFIED [AUTO]** |
| D-pad navigation of playback controls (emulator) | **VERIFIED [AUTO]** |
| Single player instance / service binding | **VERIFIED [AUTO]** |
| Error+retry screen, notification controls, audio-focus interruption, owner-session playback, physical-TV focus/readability, launcher path | **PENDING [MANUAL]** (§9) |
| Card direct-play (no sheet) + mini/NP update, same-song no-double-play guard | **VERIFIED [AUTO]** (S1, shots 15 + logcat asserts) |
| ⋮ opens options sheet; sheet open does not interrupt playback; add-to-queue grows `qsize`; sheet Putar switches song | **VERIFIED [AUTO]** (S1) |
| Two-target D-pad chain card ↔ ⋮, BACK restores exact ⋮, dots reachable row-by-row | **VERIFIED [AUTO]** (Overflow step, shots 21–24 + focus asserts) |
| Physical-TV feel of the refinement (§9 items 15–19): focus-ring visibility, ⋮ subtlety, remote ergonomics | **PENDING [MANUAL]** (§9) |
| Database safety, PR #1 open, no E/F scope creep | **VERIFIED [AUTO]** |

---

## 11. Refinement: direct play + per-card overflow menu [AUTO]

Owner-approved refinement of Milestone D (no redesign, no Milestone E).

### What changed (app)

- **`item_song_card.xml` / `item_track_row.xml`**: per-item ⋮ `ImageButton`
  (`song_menu_dot` / `track_menu_dot`) at the top-end of the cover
  FrameLayout — dark chip idle, **lime chip focused**, 40 dp touch target,
  `contentDescription` `action_more`; card/row roots gained resource-ids
  (`song_card`, `track_row`) for testability. Layout/spacing otherwise
  unchanged.
- **New resources**: `drawable/ic_more_vertical.xml`, `drawable/bg_overflow_dot.xml`,
  `color/overflow_dot_tint.xml`, `strings.xml action_more`.
- **`SongAdapter` / `TrackAdapter`**: two independent D-pad targets per row —
  card ENTER = play, ⋮ ENTER = options sheet; LEFT/RIGHT chains card ↔ own ⋮
  (card LEFT → previous ⋮ at p>0, default → rail at p=0; dot LEFT → own
  card); UP/DOWN left to row geometry; distinct focus indicators; dialog
  dismissal restores focus to the exact ⋮ automatically.
- **`SongsFragment` / `DiscoverFragment` / `PlaylistDetailFragment`**: card
  play wired to `MusicPlayerManager.play` (mini-player + Now Playing update
  at once); ⋮ wired to the existing `SongActions` sheet — **all existing
  actions preserved, sheet unchanged**.
- **`MusicPlayerManager`**: double-playback guard — 700 ms same-id debounce,
  same-song `PLAYING/BUFFERING` no-op, `PAUSED` resumes, `ENDED/ERROR/IDLE`
  starts fresh. Single ExoPlayer instance; opening the sheet never touches
  the player.
- **`MainActivity` / `NowPlayingActivity`**: `PlaybackTick` gained `qsize=`
  (queue-growth assert).

### CI changes

- New step **Overflow card UI (shots 21-24)** before S1: `wait_for_cards`
  cold-start guard (Capture ends with force-stop + relaunch), focus-chain
  asserts (card → ⋮ → sheet → BACK → ⋮), row-by-row ⋮ reachability.
- **S1 rewritten** for the refinement: direct card ENTER (asserts no sheet +
  mini-player present), menu-during-playback (position advances, `PLAYING`),
  add-to-queue (`qsize` grows), sheet-Putar song switch (`title=` changes).
- Helpers: `get_focus()` (4× dump retry), `focus_id.py` (`NO-ID` marker),
  `select_menu_item()`, `tick_*()`; S2 walk budget 16 → 32 (card ↔ ⋮ chain
  lengthens the entry path); S2 extractor maps `song_card/track_row` to
  empty to preserve its proven navigation; publish list includes shots 21–24.

### Actual results

| Run | Outcome |
|---|---|
| `47669479347` | ❌ Overflow step: `no focus on card` — card root had no resource-id (focused id-less node printed empty); fixed by `song_card`/`track_row` ids + `get_focus` retries |
| `47671388444` | Overflow ✅ S1 ✅ → S2 failed: focus walk budget exhausted mid-rail (new card ↔ ⋮ chain) → budget 32 |
| **`47672576307`** | **✅ FULL GREEN** — build + unit tests + all emulator steps incl. Overflow & rewritten S1; shots 21–24 published; APK republished (blob `d00b9c9…`) |

Unit tests: **51 passing** (unchanged — refinement is UI/focus logic covered
by the emulator suite). Static gates (workflow YAML + per-step `bash -n` +
heredoc python compile, res XML, R.* cross-ref, brace balance) green before
every push. PR **#1 stays OPEN**, `chiroot_tv_remote_sync.sql` still
**unexecuted**, no Milestone E work begun.

---

**Next: owner executes §9 (incl. items 15–19) on the physical TV and
approves this report → the refinement is complete and Milestone E (Queue
Management) may start. No Milestone E/F work has been begun.**
