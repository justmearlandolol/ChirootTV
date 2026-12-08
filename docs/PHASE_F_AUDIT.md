# Milestone F Phase 0 Audit — Phone Remote, Realtime Sync, and Navbar

**Date:** 2026-12-08  
**Branch:** `arena/a9f19d92-chiroottv`  
**Baseline:** E.1 + mvp8 crash stabilization, physically verified by the owner before this audit.  
**PR #1:** open and untouched. **Milestone F:** not implemented at audit time.

## Verified baseline

- `AGENTS.md` was added from the owner-supplied agent guide and read before this audit.
- Playback remains a single `ExoPlayer` inside `PlaybackService`; UI talks through the process-wide `MusicPlayerManager` / MediaController façade.
- Queue mutations are already incremental and E.1-tested; navigation must not create, release, or reprepare the player.
- mvp8 artwork loader hardening and the playlist-while-playing regression are CI green in run `48061921139`.
- Existing realtime Java code (`PhoenixRealtime`) is limited to the QR-login session subscription. There is no remote-command/session implementation in the TV app.

## Navbar finding

`MainActivity` currently implements a **narrow icon rail** on collapse (`216dp → 72dp`): the rail background and icons remain visible. That conflicts with the Milestone F requirement that collapse hides the entire sidebar while a separate, visible hamburger remains usable.

**Safe scope:** change only `activity_main.xml` / `MainActivity` rail layout and focus behavior. Do not touch `MusicPlayerManager`, `PlaybackService`, or mini-player ownership.

## Realtime backend finding (read-only verification)

The repository contains a reviewed, additive proposal:

- `migrations/20261204000000_chiroot_tv_remote_sync.sql`
- `docs/SYNC_PROTOCOL.md`
- `docs/MIGRATION_REVIEW.md`

The migration defines `tv_devices`, `tv_sessions`, `tv_remote_grants`, and `tv_commands`, RLS policies, pairing/heartbeat RPCs, and publication enrollment. It is explicitly marked **unexecuted**.

Read-only production checks confirm all four required tables are absent and none of the three Realtime tables is in `supabase_realtime` publication.

## Consequence and approval gate

A real phone remote cannot safely be enabled until those server-side objects exist: client code must not fall back to unscoped channels, a service-role key, weakened RLS, or a different undocumented schema.

**No migration or RLS modification was executed or proposed for automatic execution.** After the navbar work, Milestone F client architecture/tests can proceed against pure contracts, but deployment/pairing/live commands require a separate owner approval of the already-reviewed migration.

## Implementation plan

1. Deliver the standalone navbar behavior with D-pad/focus/playback regressions.
2. Preserve the remote protocol proposal; do not execute it.
3. Prepare TV-side pure command/state contracts and tests only where they do not access unapproved backend tables.
4. Present the migration/RLS approval gate before any remote pairing or Realtime deployment step.
