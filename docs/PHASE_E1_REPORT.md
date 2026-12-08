# Phase E.1 Report — Playlist & Queue Stabilization

**Date:** 2026-12-08  
**Scope:** Milestone E.1 only. Milestone F has **not** started.  
**Branch:** `arena/a9f19d92-chiroottv`  
**Implementation commit verified by CI:** `e698efc738bf6098485e1b97602fb37d8cbcade4`  
**Version:** `versionCode 7`, `versionName 1.0.0-mvp7`  
**PR #1:** remains **OPEN** and was not merged.

## Phase 0 audit

The Phase 0 audit is recorded in [`PHASE_E1_AUDIT.md`](PHASE_E1_AUDIT.md), committed before implementation. The working tree was clean at audit start; the pre-existing JWT work was inspected but not changed as part of E.1.

The audit verified the native Java/Media3/Supabase implementation, existing tests, queue timeline behavior, and read-only production data/policies. No migration was executed and no production schema or RLS policy was modified.

## Root causes and fixes

### 1. Inconsistent playlist ordering

**Root cause**

`PL_SELECT` embedded `playlist_items` without a server-side embedded-relation order. The model then sorted only by `position` and `added_at`; malformed/equal values could fall through to unspecified server order on refresh.

**Fix**

- `ChirootApi` now applies PostgREST embedded ordering on every playlist query:
  `playlist_items.order=position.asc,added_at.asc,id.asc`.
- `Playlist.fromJson()` uses the same single deterministic ordering rule:
  **position → added_at → playlist-item id**.
- The database's existing `UNIQUE(playlist_id, position)` remains the normal invariant. The final id tiebreaker is defensive only; it does not rewrite stored positions or reorder existing playlist data.

### 2. Remove-from-playlist fails / corrupts rows

**Root cause**

`PL_SELECT` omitted `playlist_items.id`, but `SongActions` passed `Playlist.Item.id` to the DELETE. Parsed items therefore had an empty id, causing a malformed `id=eq.` PostgREST filter and the reported filter parse failure. The delete path also lacked the explicit `eq.` operator for `playlist_id`. Empty item ids made every `TrackAdapter` stable id hash to zero, explaining RecyclerView list inconsistency.

**Fix**

- `PL_SELECT` now includes `playlist_items.id`.
- DELETE uses both actual database identifiers with explicit PostgREST filters:
  `id=eq.<playlist-item-id>&playlist_id=eq.<playlist-id>`.
- Missing ids fail locally without sending a request; no UI list position is ever used as an identifier.
- `SongActions` exposes Remove only for an owner and a real playlist-entry id.
- A new `PlaylistRemovalGate` accepts only one in-flight DELETE per immutable `playlist_items.id`; it releases after either success or failure so a failed request can be retried.
- The list is never optimistically mutated. It refreshes only after a successful delete; a failed request leaves the displayed rows and player queue untouched.
- `TrackAdapter` has a defensive display-only stable-id fallback for malformed legacy rows. It is not a database identifier and is never used by DELETE.

### 3. Phone–TV count mismatch

**Read-only production evidence**

The reported historical `43` versus `42` data set is no longer present in the connected production project, so that exact numerical instance could not be replayed honestly. The current `Main shi` playlist has 12 ordered entries (positions 1–12, no duplicate item/song references).

The exact current visibility-sensitive entry is:

| Field | Value |
|---|---|
| Playlist | `Main shi` (`4d10063f-a43d-44d2-9620-20ef4625f6eb`) |
| Playlist entry id | `b176b6f1-302d-4d74-b686-928e90c70fff` |
| Position | 12 |
| Song id | `6cdb112a-2c82-4951-8507-fb0c8cc8e18f` |
| Title | `Harvey` |
| Song visibility | `private` |

The read policy intentionally makes private songs/playlist entries visible to their owner, not a non-owner viewing a public playlist. That produces the same one-entry-difference pattern: owner sees 12 while a non-owner is eligible to see 11 public entries. This is a security boundary, not a client defect. It was **not** weakened.

**Additional client root cause and fix**

The client also silently discarded a returned `playlist_items` row if its embedded `songs` value was null. That local filtering can independently create a phone–TV count/order difference when both devices receive the same item row but one lacks song metadata.

- `Playlist.fromJson()` now preserves such returned rows as unavailable placeholders, retaining their stable entry id and position.
- `trackCount()` and displayed order therefore reflect all rows actually returned to that client; existing null-song guards prevent playback/menu actions for a placeholder.
- Playlist detail has no Android-specific `limit` or `offset`; it is one embedded graph request, so there is no client page accumulator that can omit or duplicate the reported 43 rows.

A non-owner cannot be made to see a playlist item that RLS deliberately does not return. Physical verification must compare phone and TV while both are signed in as the same playlist owner when equal contents are expected. Any request to change the policy would require separate approval; none is proposed here.

### 4. Queue add briefly pauses/restarts playback

**Root cause**

`MusicPlayerManager.addToQueue()` and `playNext()` first increased `QueueManager` size, then compared that **post-add** size with the old Media3 timeline. The count necessarily differed, triggering `ensureTimelineAligned()` and its `setMediaItems()` + `prepare()` fallback for every normal add. That rebuild interrupted active playback.

**Fix**

Both operations now compare the controller count against the **pre-add** queue size (`queue.size() - 1`). A normal add uses Media3's incremental `addMediaItem()` only. The rebuild fallback remains only for a real pre-existing desynchronization. This preserves the active `MediaItem`, playback position, play state, and MediaSession; no pause-and-resume workaround was added.

## Files changed

| Area | Files |
|---|---|
| Playlist query/data integrity | `data/ChirootApi.java`, `data/Playlist.java` |
| Delete safety and row identity | `data/PlaylistRemovalGate.java` (new), `ui/SongActions.java`, `ui/adapters/TrackAdapter.java` |
| Queue continuity | `player/MusicPlayerManager.java` |
| Tests | `PlaylistModelTest.java`, `ChirootApiTest.java`, `PlaylistRemovalGateTest.java` (new), `player/QueueOpsTest.java` |
| Automated emulator continuity check | `.github/workflows/android-ci.yml` |
| Release version | `app/build.gradle` |
| Audit/report | `docs/PHASE_E1_AUDIT.md`, this report |

## Database and policy changes

**None.**

- No SQL migration was executed.
- No production schema was changed.
- No RLS policy was changed or weakened.
- No service-role key was added.
- Existing constraints remain the data-integrity authority: unique playlist position and unique playlist/song membership.

## Automated regression coverage and results

### JVM tests

- Playlist initial ordering, deterministic refresh ordering, equal-position tiebreaking.
- Add → delete → refresh preserves the order of unrelated entries.
- Playlist entry ids survive parsing and are used by the delete query contract.
- Missing embedded song metadata preserves entry id/count/order instead of dropping a row.
- Phone/TV model responses with the same entry ids retain matching counts/order despite missing TV song metadata.
- Playlist detail has no client-specific limit or offset.
- Delete request uses explicit entry-id and playlist-id filters; missing identifiers are rejected.
- Delete in-flight gate: invalid id, duplicate request rejection, failure/success retry, and independent entry behavior.
- Existing queue-model coverage plus consecutive-add current-slot preservation.

### Emulator CI checks

The Android TV emulator explicitly started playback, added an item to the queue, then deliberately added another item after the 700 ms accidental-double-ENTER debounce. It verified queue growth, `PLAYING` state, and strictly advancing playback position for both operations.

**Final CI:** [Android CI run 48027466217](https://github.com/justmearlandolol/ChirootTV/actions/runs/48027466217) — **SUCCESS**

- Build/debug APK and JVM unit tests: passed.
- Android TV emulator suite: passed.
- Queue continuity checks reported: `queue add preserved active playback` and `consecutive queue add preserved active playback`.

## Debug APK

The successful CI run published the E.1 debug APK:

- [Download `ChirootTV-debug.apk`](https://raw.githubusercontent.com/justmearlandolol/ChirootTV/ci-artifacts/ChirootTV-debug.apk)
- Source build: CI run `48027466217`, app version `1.0.0-mvp7` (versionCode 7).

## Required physical-TV verification (not yet performed)

1. Install the E.1 debug APK on the physical Android TV and sign in with the **same owner account** used on the phone.
2. Open the reported playlist on phone and TV. Compare count and title sequence; for the reported case, verify all 43 entries appear on TV in the same order.
3. Refresh and close/reopen the playlist twice. Verify the count and ordering remain unchanged.
4. In a safe test playlist, remove one known song via the TV overflow menu. Verify only that entry disappears, other entries remain ordered, and the same result appears after refresh/reopen. If a real network/error failure occurs, verify the list remains unchanged and retry only after the error is resolved.
5. Sign out (or use a non-owner account) only to verify the expected RLS behavior: private `Harvey` must not be exposed. Do not treat this authorized security filtering as a playlist-data loss bug.
6. Start a song, note the current playback time, then add two songs to the queue at least one second apart. Verify audible playback never pauses/restarts, time keeps advancing, current track remains the same, and both additions appear in Queue.
7. Record pass/fail and any title/entry id mismatch before approving further work.

## Stop gate

The APK and Phase E.1 report are complete. **Awaiting explicit physical-TV verification confirmation.** Milestone F remains deferred and must not begin until that confirmation and explicit approval are provided.
