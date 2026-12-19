# 008 — The Markdown library: mikepenz's multiplatform-markdown-renderer

Date: 2026-12-19
Status: active

## Context

ADR-004 left the Markdown and code-highlighting library to R-1.4. `docs/SPEC.md` screen 6 asks of a conversation full Markdown (headings, lists, tables, links), code blocks with highlighting and a copy button, and the conversation streams: a message arrives piece by piece under the same id, so the renderer must re-parse cheaply as the text grows. The app is Jetpack Compose on Android (minSdk 26, ADR-005), its UI tests run on Robolectric (ADR-001), and the dependency list stays few (ADR-004).

## Decision

`com.mikepenz:multiplatform-markdown-renderer` 0.46.0, with `-m3` for the Material 3 styling and `-code` for the syntax highlighting (the Highlights library behind it).

- **Native Compose**: the Markdown becomes composables, not a View embedded through AndroidView; the styling follows `MaterialTheme` and the Robolectric tests reach it like any other composable.
- **GFM out of the box**: tables, task lists, strikethrough, autolinks and GitHub alerts — the shapes the demo's conversations carry.
- **The `-code` module** highlights the fenced blocks and its header carries the copy button screen 6 names.
- **A streaming API** (`rememberStreamingMarkdownState`) re-parses only the unstable tail, which is what the token-by-token stream needs; a full re-parse per chunk would recompose the whole message.
- **Maintained**: pushed a week before this subject, Apache-2.0, 1,165 stars, by a known Android OSS maintainer.

The library stays behind one thin wrapper in `ui` (`MarkdownText`), so replacing it later touches one file and no screen.

## Alternatives considered

- **jeziellago/compose-markdown**: a TextView under the Compose wrapper; distributed through JitPack, one more repository; no documented highlight theme; no streaming re-parse.
- **Markwon**: mature but View-based; embedding it in Compose means AndroidView, and its highlighting comes through a separate plugin.
- **Rolling our own parser**: the subject is the app, not a Markdown engine; JetBrains Markdown, which the library uses, already parses.
- **0.47.0-rc01**: a release candidate; versions are raised on purpose and on a stable (the catalog's rule).

## Consequences

- The dependency brings JetBrains Markdown and Highlights, and the Compose Multiplatform artifacts of its Android target; the resolution is proved by the build that adds it.
- Robolectric must render the library's composables; if one screen misbehaves under it, ADR-001's fallback (an instrumented test) stands and that screen is marked "not verified".
- `MarkdownText` in `ui` is the only place the screens name the library.
