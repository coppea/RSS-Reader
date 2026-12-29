# AGENTS.md

Guidelines for AI coding agents working in this repository (`rss-reader`).

## Repository Layout
- `shared/` — Shared TypeScript types and constants (`@rss-reader/shared`).
- `server/` — Node 24 (`node:sqlite`) + Hono API server, scheduler, extractor worker, image proxy, AI streaming endpoints.
- `web/` — React 19 + Vite PWA client.
- `android/` — Kotlin + Jetpack Compose + Mochi native Android client (built/tested in GitHub Actions `.github/workflows/android.yml`).
- `cf-relay/` — Optional Cloudflare Worker outbound relay.

## Build & Verification
- Node/Web/Server: `npm run build` (runs `tsc --noEmit` + Vite/esbuild builds) and `npm test` (Vitest for `server` and `web`).
- Android: `gradle --no-configuration-cache testReleaseUnitTest lintRelease` (runs automatically on push to `main` touching `android/**`).
- Docker/ACR deploy: `.github/workflows/ci.yml` builds, runs smoke tests, and pushes to ACR on push to `main`.

## Engineering Guardrails
1. **Degrade platform APIs gracefully.** Every use of `navigator.clipboard`, `navigator.share`, `window.open`, Custom Tabs, or WebView JS bridges must check capability, handle failure/rejection, provide fallback or user-visible toast feedback, and have tests.
2. **Make optimistic updates cleanly rollback-safe.** Capture a snapshot before mutating in-memory state. For batch or destructive mutations (`batchSetEntryState`, `markAllRead`), defer local SQLite writes until API success or offline-queue fallback so permanent 4xx errors never poison cached entries.
3. **Prevent auto-pagination error loops.** Any `IntersectionObserver` or `LaunchedEffect` auto-load trigger must guard on `loadMoreError == null` / `!loadMoreError` and present an explicit retry action.
4. **Never swallow async UI errors silently.** Every async click/load handler must catch errors and surface a toast or retryable error state (empty catches are only allowed for intentional `AbortError`/cancellation). Keep `useEffect` callback dependencies stable so sheets do not re-fetch on parent re-renders. Add request timeouts (`AbortController`) to client network calls and abort stale in-flight requests when switching entries.
5. **Harden API & search inputs.** Escape SQL `LIKE` wildcards (`%`, `_`, `\`) with `ESCAPE '\'`, sanitize FTS5 queries, and validate JSON bodies and numeric IDs with explicit `400`/`404` responses.
6. **Follow Android Mochi Lint rules.** Do not use raw `.clickable`, nested cards, emojis in UI strings, or dot-joined text; prefer `MochiListSection`, `MochiListRow`, and `MochiListButton`.
7. **Keep tests focused and high-signal.** New API routes should include success + failure contract tests in `server/test/`. New client state machines or helpers should include unit tests in `web/test/` or pure-JVM tests in `android/app/src/test/` (prefer thin interfaces like `RssPrefsStore` / `LocalRssStorage` over heavy emulator/Robolectric setups).
