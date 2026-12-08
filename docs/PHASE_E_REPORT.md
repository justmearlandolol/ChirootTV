# Phase E Report — Advanced Queue Management

**Status: automated CI GREEN · physical-TV verification PENDING (owner)**
**Head: `11f86d7` (branched from `558506d`) · versionCode 5 · versionName `1.0.0-mvp5`**
**Green runs: [`48007677144`](https://github.com/justmearlandolol/ChirootTV/actions/runs/48007677144) (queue phase first full pass, Build 2m0s + Emulator 9m2s ✅) → [`48013590061`](https://github.com/justmearlandolol/ChirootTV/actions/runs/48013590061) (head `11f86d7`, Build 1m52s + Emulator 8m32s ✅; matching PR runs green on the same SHAs). PR #1 remains OPEN/unmerged.

---

## 1. APK

- **https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk**
- Tracks the branch head's green build (head `11f86d7`, ~9.4 MB) · versionCode **5** · versionName **1.0.0-mvp5** · media3 1.4.1
- Published by each green run's "Publish APK to ci-artifacts branch" step (branch `ci-artifacts`, latest commit `c254dbc`). App code is identical across the E commits after `b94bf36` (only docs/CI changed).

## 2. Modified / added files (E scope, `558506d..b94bf36` — 19 files, +2,376/−220)

| File | Change |
|---|---|
| `player/QueueEntry.java` | **NEW** — stable queue-entry model (`entryId = qe-<seq>-<songId>`, same song may repeat). |
| `player/QueueManager.java` | Rewritten around ordered `QueueEntry` list: add/playNext/remove/move/clear, `indexOfEntry`, revision counter (`queueRevision`), index kept in sync by entry id. |
| `player/MusicPlayerManager.java` | All queue ops mutate the **real Media3 timeline** first, then the queue (no desync rebuffer): `addToQueue`/`playNext` (+700 ms per-op debounce, `OP_*` results), `removeFromQueue`, `moveQueueEntry`/`moveQueueEntryTo`, `clearUpcoming`, `seekToQueueEntry` (`Player.seekTo(index)`), `getQueueEntries`/`getQueueEntryIds`/`getQueueRevision`/`getTimelineCount`, `ensureTimelineAligned()` self-heal, idle state carries revision. |
| `player/PlaybackState.java` | +`entryId`, +`queueRevision`, meta overload for tick dedupe. |
| `player/MediaItemFactory.java` | `fromEntry`/`fromEntries` — mediaId = entry id so Media3↔queue mapping survives repeats. |
| `ui/QueueActivity.java` | **NEW** dedicated queue screen (sections A/B/C, D-pad rail, reorder mode, clear dialog, focus restoration, `QueueScreen` logs, revision/index-driven rebuild). |
| `ui/adapters/QueueAdapter.java` | Row binding + focus/selected states, `onRowLeft()` → rail, `requestFocusOn()` with post-layout retry (fixes focus-drop race after rebuilds). |
| `ui/NowPlayingActivity.java` | Side queue panel **removed** (one queue surface); `np_queue_btn` → `QueueActivity.open()`; ticker emits `cqsize=`. |
| `ui/MainActivity.java` | Mini-player `mini_queue` + focus loop play↔queue↔open. |
| `ui/SongActions.java` | Sheet gains **"Lihat antrean"** appended after the owner-approved baseline items (0/1/2 untouched) + confirmation/idle/debounce toasts. |
| `layout/activity_queue.xml` | **NEW** screen layout (header + artwork + action rail + RecyclerView). |
| `layout/item_queue_row.xml` | Row layout v2 (`queue_row` id, index/art/title/artist/badge, `nav_item` focus/selected styles). |
| `layout/activity_now_playing.xml` | Queue side panel block deleted. |
| `layout/view_mini_player.xml` | +`mini_queue` button. |
| `values/strings.xml` | +24 strings (queue UI, rail, dialog, toasts). |
| `AndroidManifest.xml` | Registers `.ui.QueueActivity`. |
| `app/src/test/.../QueueOpsTest.java` | **NEW** 17 unit tests (see §5). |
| `app/build.gradle` | versionCode 4→5, versionName `1.0.0-mvp5`. |
| `.github/workflows/android-ci.yml` | New **"Queue interface (shots 25-30)"** phase (6 D-pad sub-flows), S3 queue rewritten for `QueueActivity`, S2 walk +`mini_queue`, publish list += shot-25…30. |

## 3. Queue architecture

- **Single source of truth:** `QueueManager` holds an ordered list of `QueueEntry` (stable `entryId`, same song allowed many times) plus the current index and a monotonic `queueRevision`. **Media3's `ExoPlayer` timeline is the playback authority** — every op mirrors into the controller (add/remove/move/clear/seek), and `MediaSessionService` (`PlaybackService`) is untouched. No second player, no competing queue system.
- **Identity:** mediaId = `qe-<seq>-<songId>`; lookup is `indexOfEntry` first, `indexOfTrack` as fallback, so duplicates never collide and track transitions re-sync the index by entry id.
- **Consistency:** ops mutate the controller **while both sides still have the same size** (controller-first), then the queue, then publish. `ensureTimelineAligned()` remains as a self-heal: on any residual mismatch it rebuilds the timeline from `QueueManager` at the same position and publishes (logged as `timeline desync … rebuilding`).
- **UI:** `QueueActivity` renders from `PlaybackState` (rebuild only on `queueRevision`/`queueIndex` change). Sections: **A. NOW PLAYING** (artwork/title/artist/state), **B. NEXT UP** (upcoming rows, focus + reorder-selected states), **C. QUEUE ACTIONS** rail (Putar terpilih, Atur urutan, Naik, Turun, Hapus, Bersihkan) + Tutup antrean.
- **Entry points:** Now Playing queue button, mini-player queue button, song-sheet **"Lihat antrean"**, MainActivity focus loop. NP panel was removed so there is exactly one queue surface.
- **Reorder mode:** rail "Atur urutan" (ENTER) → mode on, focus moves to the selected row; UP/DOWN live-move in queue + controller; ENTER confirms; BACK cancels to the original absolute slot (`moveQueueEntryTo`); rail left/right handling and visible hint text give mode feedback; current track can never move (`from <= index` refused).
- **Remove / clear:** upcoming-only by default; current is never removable (guards in model + UI); clear asks via `AlertDialog` (D-pad confirm/cancel, positive button pre-focused) and keeps the current entry — after clear `qsize = currentIndex + 1`.
- **Add / Play Next:** append at end / insert at `index + 1`; repeated Play Next presses stack deterministically (LIFO at the slot right after current). A **700 ms per-op-type+song debounce** blocks accidental double-ENTER duplicates while intentional same-song repeats stay allowed; toasts fire only for `OP_OK` / `OP_INACTIVE`.
- **Milestone F hooks (prep only):** stable entry ids, current entry id, ordered `getQueueEntryIds()`, `queueRevision` + modification events on `PlaybackState`. TV remains authoritative — **no Supabase Realtime, no remote-sync tables, no SQL executed.**

## 4. Emulator / CI test results (automated, guest session)

Green run `48007677144`:

| Step | Result |
|---|---|
| Build & unit test (incl. `QueueOpsTest`) | ✅ 2m0s |
| Splash/login, Overflow card UI (21-24) | ✅ |
| Playback start + mini (15) · NP position/next/pause (16-17) · seek+queue (19/20) · offline error+recovery (18) | ✅ |
| **Queue interface (25-30)** — A: open from NP, rows≥1, qsize==cqsize, shot-25 · B: reopen from mini, shot-26 · C: first upcoming row focused, shot-27 · D: rail→Atur urutan→move DOWN→confirm (logs `reorder on entry=`/`moved entry=`/`reorder confirmed entry=`), shot-28 · E: remove focused row — rows strictly shrink, queue==timeline, focus restored to neighbour row · F: clear dialog (D-pad confirm) → `cleared rows=`, shot-30, rows=0, status=PLAYING, qsize==cqsize, BACK | ✅ |

Focus states in shots 25/27/28/29 verified by **pixel scan** (lime `#A3E635` clusters: row outline, solid selected pill, confirm-button ring) — not by eyeball.

## 5. Unit tests — `QueueOpsTest` (17, JVM)

`add_last_appendsAfterEverything_keepsCurrent` · `playNext_insertsImmediatelyAfterCurrent` · `playNext_repeated_presses_stackDeterministicLifo` · `remove_upcoming_preservesOthersAndCurrent` · `remove_beforeCurrent_shiftsIndex_currentStaysSameSong` · `remove_current_defensive_indexStaysValid_unknownRefused` · `reorder_moveUpAndDown_keepsCurrentAndOthers` · `reorder_refusesToTouchCurrentOrLeaveBounds` · `reorder_absoluteMove_restoresOriginalSlot` · `clearUpcoming_keepsCurrent_dropsTheRest` · `clearUpcoming_onEmptyQueue_isSafeNoOp` · `mutations_neverDisturbCurrentIndexOrSong` · `duplicates_sameSongTwice_distinctEntryIds_exactLookup` · `duplicates_removeOne_leavesTheOther` · `transition_syncsIndexByEntryId_evenWithDuplicates` · `emptyQueue_opsAreSafe` · `entryIds_orderedAndStable_acrossMutations`

Covers spec test areas 1–9 + revision/id stability (area 10 covered by the queue↔timeline asserts in CI §4).

## 6. Screenshots (also on branch `ci-screenshots` under `screenshots/`)

| Shot | File | Content |
|---|---|---|
| 25 | `docs/screenshots/shot-25-queue-songs.png` | Queue with multiple upcoming songs (opened from Now Playing) |
| 26 | `docs/screenshots/shot-26-queue-current.png` | Queue showing the current playing track (header + summary) |
| 27 | `docs/screenshots/shot-27-queue-focused.png` | Focused queue entry (lime outline, pixel-verified) |
| 28 | `docs/screenshots/shot-28-reorder-mode.png` | Reorder mode — selected row solid lime |
| 29 | `docs/screenshots/shot-29-clear-confirm.png` | Clear confirmation dialog, confirm button focused |
| 30 | `docs/screenshots/shot-30-queue-empty.png` | Empty upcoming (current preserved, still playing) |

## 7. Known limitations

1. **Persistence (spec §8):** queue is **in-memory only** — same as pre-E behavior (auth-only EncryptedSharedPreferences; no queue persistence; no website in repo). Process death loses the queue. **No production DB changes; pending SQL never run.** A safe persistence approach will be proposed separately (not implemented here).
2. **Play Next semantics:** repeated presses insert at `current+1`, so the stack order among repeated presses is **LIFO** (deterministic; documented, tested).
3. **Current-track operations:** remove/reorder of the current entry are refused by design (model guards + upcoming-only UI). Explicit "remove current" behavior = not offered; playback of the current track is never interrupted by queue ops.
4. **Guest vs owner:** all CI results above are a **guest session** (login sheet indices Putar/Putar berikutnya/Tambah ke antrean/Masuk/Batal + appended "Lihat antrean"). Owner-only flows remain `[MANUAL — PENDING]`.
5. **Debounce:** 700 ms per op-type+song can silently swallow a second identical rapid press (by design — anti double-ENTER).

## 8. Physical-TV checklist — `[MANUAL — PENDING]` (owner, D-pad)

- [ ] Open queue from **Now Playing** queue button; artwork/title/artist + "Antrean i/n" summary correct
- [ ] Open queue from **mini-player** queue button; open from song sheet **"Lihat antrean"**
- [ ] Sheet baseline unchanged: Putar / Putar berikutnya / Tambah ke antrean / ♥ / Tambah ke playlist… / Batal (+ Lihat antrean only)
- [ ] UP/DOWN walk rows, lime focus visible, safe scrolling; LEFT→rail, ENTER on row jumps playback, BACK closes
- [ ] Add to queue from Songs/Discover/Playlist sheet → toast, list updates, playback uninterrupted; rapid double-ENTER does not double-add; intentional repeat after ~1 s does
- [ ] Play Next inserts right after current; remaining order preserved; no restart of current track
- [ ] Remove: upcoming row disappears, others keep order, current untouched; queue matches next/prev behavior
- [ ] Reorder: Atur urutan → move UP/DOWN (visible hint) → ENTER keeps position → BACK restores original slot → focus returns to the moved row; current never moves
- [ ] Clear: dialog D-pad confirm/cancel; only upcoming cleared; playback never stops; empty state shows with current preserved
- [ ] Track change updates NP + mini + queue header; queue ops never disagree with next/previous playback
- [ ] Edge cases: one-song queue, repeated songs, queue open during track transition, BACK during reorder mode

---

*Milestone F is not started. PR #1 stays open. Wait for owner physical-TV verification and explicit approval before Milestone F.*

---

## Addendum — Playback authentication bug fix (Supabase JWT expiration, long sessions)

**Branch `arena/a9f19d92-chiroottv` · versionCode 6 · `1.0.0-mvp6` · PR #1 stays OPEN · Milestone F NOT started.**

Owner-reported: after ~1–2h of running, playing another song fails with `Expired JWT` / `JWT not found`. Proven root cause: Supabase `jwt_exp = 3600`s (read-only auth config) + the app only refreshed the token once at splash — every later authenticated request reused the stale in-memory bearer (hypotheses A+D; signed-URL expiry N/A — all audio is public-endpoint URLs). Fix: proactive `ensureFreshToken` before every authenticated load + reactive 401 refresh-and-retry-once in `Supabase`, single-flight refresh-token rotation with atomic persist, and classified player-error recovery (401/403 → refresh-then-retry once, position preserved, queue untouched). Full analysis, file list, controlled-expiration tests (28 new JVM tests), and the physical-TV checklist: **`docs/PLAYBACK_AUTH_BUG_REPORT.md`**. No RLS/schema changes; pending migration not executed; no tokens logged.
