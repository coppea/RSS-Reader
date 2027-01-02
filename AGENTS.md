# AGENTS.md

Guidelines for AI coding agents working in this repository (`rss-reader`).

## Repository Layout
- `server/` — Node 24 (`node:sqlite`) + Hono API-only backend (`src/types.ts`, modular `src/routes/{index,shared,sync,feeds,entries,rules,ai}.ts`), scheduler, extractor worker, image proxy signer/fallback, AI streaming endpoints.
- `android/` — Kotlin + Jetpack Compose + Mochi native Android client (built/tested in GitHub Actions `.github/workflows/android.yml`).
- `cf-relay/` — Optional Cloudflare Worker outbound relay.

## Build & Verification
- Server: `npm run build` (runs `tsc --noEmit` + esbuild build) and `npm test` (Vitest for `server`).
- Android: `gradle --no-configuration-cache testReleaseUnitTest lintRelease` (runs automatically on push to `main` touching `android/**`).
- Docker/ACR deploy: `.github/workflows/ci.yml` builds, runs smoke tests, and pushes to ACR on push to `main`.

## Engineering Guardrails
1. **Degrade platform APIs gracefully.** Every use of clipboard, share, Custom Tabs, or WebView JS bridges must check capability, handle failure/rejection, provide fallback or user-visible toast feedback, and have tests.
2. **Make optimistic updates cleanly rollback-safe.** Capture a snapshot before mutating in-memory state. For batch or destructive mutations (`batchSetEntryState`, `markAllRead`), defer local SQLite writes until API success or offline-queue fallback so permanent 4xx errors never poison cached entries.
3. **Prevent auto-pagination error loops.** Any `LaunchedEffect` auto-load trigger must guard on `loadMoreError == null` and present an explicit retry action.
4. **Never swallow async UI errors silently.** Every async click/load handler must catch errors and surface a toast or retryable error state (empty catches are only allowed for intentional cancellation). Add request timeouts to client network calls and abort stale in-flight requests when switching entries.
5. **Harden API & search inputs.** Escape SQL `LIKE` wildcards (`%`, `_`, `\`) with `ESCAPE '\'`, sanitize FTS5 queries, and validate JSON bodies and numeric IDs with explicit `400`/`404` responses. Keep `entries.updated_at` updated on every visible mutation so `/api/sync` stays consistent.
6. **Follow the miuix design system.** UI is built on miuix (`top.yukonga.miuix.kmp.*`) through the wrappers in `core/ui/` (`MiuixShell`, `MiuixList`, `MiuixControls`, `MiuixSheet`, `App*`). Do not use raw `.clickable`, nested cards, emojis in UI strings, or dot-joined text; prefer `MiuixListSection`, `MiuixListRow`, and `MiuixListButton`. In a `MiuixListRow` that has a `subtitle`, never put right-side values or chips in `value`/`status` (they pin to the title baseline or subtitle line); use `trailing` (`MiuixListTrailingValue` for text) so the right side stays vertically centered against the whole row.
7. **Keep tests focused and high-signal.** New API routes should include success + failure contract tests in `server/test/`. New client state machines or helpers should include pure-JVM tests in `android/app/src/test/` (prefer thin interfaces like `RssPrefsStore` / `LocalRssStorage` over heavy emulator/Robolectric setups).
