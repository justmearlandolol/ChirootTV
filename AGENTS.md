# Chiroot TV — AGENTS.md

## Purpose
This file provides persistent development instructions for AI coding agents working in this repository. Its purpose is to reduce context drift, preserve architectural consistency, and prevent regressions.

Treat the repository's current implementation and verified documentation as the source of truth. Do not invent architecture, dependencies, commands, or implementation details.

## 1. Before Making Changes
Before implementing any feature or fixing a bug:
1. Read this file.
2. Inspect the current Git branch, commit, and working tree.
3. Read the relevant README and project documentation.
4. Inspect the existing implementation and its dependencies.
5. Identify affected modules and possible regressions.
6. Make the smallest appropriate change.
7. Add or update tests.
8. Run relevant tests and report their actual results.

Do not overwrite unrelated or uncommitted work.

## 2. Project Overview
Chiroot TV is a native Android TV application for the Chiroot music experience. Its existing functionality includes music playback, playlists, queue management, discovery, user settings, and related account functionality. Verify the current feature set in the repository before describing or changing it.

## 3. Technology Stack
Follow the technologies actually present in the repository. The known project direction includes:
- Native Android TV application.
- Java.
- Android Media3 / ExoPlayer.
- MediaSessionService.
- Supabase integration.
- GitHub Actions CI/CD.

Verify exact dependency versions, build tooling, package names, and commands from the repository. Do not assume versions or add dependencies without justification.

## 4. Architecture
Inspect the source before changing architecture. Preserve the responsibilities and boundaries of existing components, including where applicable:
- PlaybackService / MediaSessionService.
- ExoPlayer ownership and lifecycle.
- MusicPlayerManager.
- Queue management and QueueOps.
- Playlist repositories and data models.
- Supabase data-access and authentication layers.
- Android TV UI, navigation, and D-pad focus handling.

The TV is the playback authority. Avoid creating multiple competing player instances or moving playback ownership into UI components.

Update this section when verified architectural changes are introduced.

## 5. Coding Conventions
- Follow established naming, formatting, and package conventions.
- Reuse existing abstractions where appropriate.
- Keep responsibilities clear and avoid unnecessary coupling.
- Handle errors explicitly; do not silently swallow failures.
- Avoid unrelated refactoring.
- Keep UI state separate from persistent data and playback state where the existing architecture supports it.
- Preserve Android TV usability, including D-pad navigation and visible focus indicators.

## 6. Playback and Queue Rules
- Preserve the existing Media3 / ExoPlayer architecture.
- Do not recreate or reinitialize the player unnecessarily.
- Queue updates must not interrupt active playback.
- Do not pause, stop, or restart playback merely to update the queue.
- Preserve playback position and active MediaItem during non-disruptive queue changes.
- Avoid duplicate queue entries and duplicate command execution.
- Keep MediaSession state consistent with the actual player state.

## 7. Playlist and Data Integrity
- Preserve playlist contents and ordering.
- Use stable database identifiers, not UI list positions, for database operations.
- Keep ordering deterministic.
- Ensure phone and TV retrieve consistent eligible playlist entries.
- Handle pagination completely where applicable.
- Do not introduce duplicates to compensate for missing results.
- Update local UI state safely when mutations succeed or fail.
- Investigate the actual query, identifier, and RLS behavior before changing data-access logic.

## 8. Supabase and Security
- Follow the repository's existing Supabase architecture.
- Respect existing Row Level Security (RLS) policies.
- Never expose the Supabase service-role key in a client application.
- Never log raw access tokens, refresh tokens, or other credentials.
- Do not weaken RLS or bypass authorization to make a feature work.
- Do not execute database migrations or change policies without reporting the proposed changes and receiving explicit approval.
- Keep secrets out of source control and build artifacts.

## 9. Android TV UI and Navigation
- Preserve the native Android TV experience; do not replace it with WebView.
- Maintain D-pad navigation and logical focus order.
- Ensure interactive controls are focusable and have visible focus states.
- Avoid focus traps when panels or navigation elements open and close.
- Keep playback running when changing UI navigation state.
- Avoid unnecessary layout recreation that could affect playback.

## 10. Testing and Build
- Inspect the repository's actual Gradle tasks and CI workflows before documenting commands.
- Run relevant unit tests and integration tests after changes.
- Run the appropriate build task.
- Verify GitHub Actions CI results.
- Distinguish automated test results from manual emulator or physical-TV verification.
- Never claim a test passed unless it was actually run and passed.
- Provide a physical Android TV checklist for changes that affect TV behavior.

Update this section if build or test workflows change.

## 11. Git and Pull Request Workflow
- Follow the repository's existing branch and commit conventions.
- Keep PR #1 open during milestone development unless the user instructs otherwise.
- Report modified files and relevant commits.
- Do not merge a pull request without explicit user approval.
- Do not discard or overwrite unrelated work.
- Include required documentation updates in the relevant pull request.

## 12. AI Agent Workflow
For each task:
1. Read AGENTS.md and relevant documentation.
2. Audit the current implementation before editing.
3. State the scope and likely affected components.
4. Investigate root causes rather than applying superficial workarounds.
5. Implement the smallest safe solution.
6. Add or update regression tests.
7. Run tests and build/CI checks.
8. Report changed files, implementation details, test results, and known limitations.
9. Provide manual verification steps when physical-device testing is needed.
10. Stop and request approval for database migrations, RLS changes, or pull-request merges.

## 13. Maintenance
Keep this file accurate as the project evolves.

When a milestone introduces a significant verified architectural change:
- Update the relevant sections.
- Document new dependencies and conventions.
- Remove obsolete instructions.
- Keep this file concise and actionable.
- Do not duplicate entire design documents or milestone reports.

If existing code conflicts with this guide, investigate and report the discrepancy. Do not silently assume the guide is correct or change architecture without review.

## 14. Final Release Requirement
Before the final milestone and merge:
- Verify this file reflects the final implemented architecture.
- Update it for significant changes introduced in later milestones.
- Check that it contains no secrets or sensitive credentials.
- Ensure it is included in PR #1.
- Ensure required CI checks pass.
- Do not merge until the user explicitly approves the final merge.
