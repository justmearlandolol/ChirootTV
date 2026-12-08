# Phase E.1 Audit — Playlist & Queue Stabilization (Phase 0)

**Branch:** `arena/a9f19d92-chiroottv` @ `df5f6e2` (working tree clean, nothing uncommitted)
**PR #1:** OPEN (untouched). **Milestone F:** NOT started.
**JWT fix:** already merged on this branch (`99dc827` + green CI `48019357931`); this audit does not modify auth code.
**CI at audit time:** `48019357931` SUCCESS (build + unit tests + emulator); `48021248922` (docs-only) in progress.

## 1. Current implementation (verified by reading code + read-only DB queries)

- **Playlist model:** `data/Playlist.java` — `fromJson` parses `playlist_items` embed, drops rows with null `songs` embed, sorts by `(position, added_at)`.
- **Queries:** `data/ChirootApi.java` — `PL_SELECT = "…,playlist_items(position,added_at,song_id,songs(…))"` (**no `id`**), detail = `?id=eq.<uuid>` (no limit/order on embed).
- **Delete:** `SongActions` → `ChirootApi.removePlaylistItem(item.id, playlist.id)` → `DELETE /rest/v1/playlist_items?id=eq.<itemId>&playlist_id=eq.<playlistId>`.
- **Queue:** `player/MusicPlayerManager.addToQueue/playNext` mutate `QueueManager` first, then call `ensureTimelineAligned()` (rebuilds via `setMediaItems`+`prepare()` on count mismatch). Remove/move/clear already use controller-first ordering (Milestone E).
- **DB (read-only verified):** `playlist_items` has `id` PK, `UNIQUE(playlist_id, position)`, `UNIQUE(playlist_id, song_id)`, FKs cascade. `playlist_add_song` assigns `max(position)+1`. RLS: `songs` private = owner-only; `playlist_items_read` hides items whose song is not visible to the caller. Live data: 1 public playlist, 12 items, positions 1–12 distinct, one private song ("Harvey") owned by the playlist owner.

## 2. Root causes

### Bug 1 — Ordering
No `ORDER BY` on the wire for embedded items (PostgREST returns unspecified order); the client sort `(position, added_at)` is correct for unique positions but has **no final tiebreaker** — equal `(position, added_at)` leaks server order (nondeterministic across refreshes). Dropped items (Bug 3) also shift displayed indices, making the sequence look wrong. **Fix:** single documented rule `position → added_at → id`, `id` added to the select.

### Bug 2 — Deletion fails (`Could not parse filter '0'`)
`PL_SELECT` omits `playlist_items.id` → `Item.id` is always `""` → DELETE sends `?id=eq.` (malformed filter) → PostgREST 400 filter-parse error. Same empty id makes `TrackAdapter.getItemId()` return 0 for every row (stable-ID collisions → "increasingly inconsistent" list). **Fix:** select `id`; guard empty ids client-side (never send a malformed filter).

### Bug 3 — Count mismatch (43 vs 42)
`fromJson` silently drops null-embed items and `trackCount()` counts only resolved songs. RLS hides private-song entries from non-owner viewers (verified: private "Harvey" in a public playlist). Phone (owner) counts 12; TV guest counts 11 — same pattern as the report (exact 43/42 not reproducible: DB now holds 12 items). **Fix:** keep null-song items as unavailable placeholders (count/order parity when rows are returned; `TrackAdapter` already renders them); document that RLS-hidden entries are server-side by design (no RLS weakening).

### Queue interruption (Phase 2)
`addToQueue`/`playNext` grow the queue **before** the alignment check, so `controller count (N) != queue size (N+1)` is guaranteed → `ensureTimelineAligned()` always rebuilds (`setMediaItems` + `prepare()`) → brief pause/rebuffer on every add. Milestone E's controller-first fix covered remove/clear but not add. **Fix:** compare against the pre-add size; rebuild only on genuine desync.

## 3. Fix plan (no schema/RLS changes, no migrations)

| File | Change |
|---|---|
| `data/ChirootApi.java` | `PL_SELECT` += `id`; extract pure `removePlaylistItemPath(itemId, playlistId)`; reject empty ids. |
| `data/Playlist.java` | Keep null-song items (unavailable placeholders); sort `(position, added_at, id)`. |
| `ui/SongActions.java` | Show remove only when `item.id` non-empty. |
| `player/MusicPlayerManager.java` | Add ops: pre-add-size alignment check (no rebuild on normal adds). |
| Tests | `PlaylistModelTest` (ordering/tiebreaker/id/placeholder), `ChirootApiTest` (select + delete path), `QueueOpsTest` (add preserves current). |
| Version | versionCode 6→7 (`1.0.0-mvp7`). |

*Milestone F remains untouched. STOP after APK + report, pending physical-TV verification.*
