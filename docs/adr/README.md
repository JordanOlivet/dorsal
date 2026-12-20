# ADR index

One line per decision, with its date and its status. Read the index, open only the decisions the work touches. An ADR is never rewritten: a new one supersedes it, and this index marks the old one.

| ADR | Decision | Date | Status |
|-----|----------|------|--------|
| [001](001-test-strategy.md) | Test strategy: JVM unit tests, Robolectric UI, no end-to-end level | 2026-12-18 | active; its integration level superseded by 007 |
| [002](002-check-and-static-analysis.md) | The check: one script, the ratchet pinned, Android Lint for the Kotlin code | 2026-12-18 | active |
| [003](003-speak-orca-remote-protocol.md) | Dorsal speaks Orca's own remote protocol, paired by QR code | 2026-12-18 | active |
| [004](004-stack.md) | The stack: Kotlin, Compose, manual injection, BouncyCastle | 2026-12-18 | active; its SDK levels superseded by 005 |
| [005](005-build-toolchain.md) | The build: package, toolchain, SDK levels and test set-up | 2026-12-18 | active |
| [006](006-layer-import-guard.md) | The layer import guard: a JUnit test over the sources | 2026-12-18 | active |
| [007](007-integration-level.md) | The integration level: a fake Orca server replaying recorded exchanges | 2026-12-19 | active; supersedes 001 on the integration level |
| [008](008-markdown-library.md) | The Markdown library: mikepenz's multiplatform-markdown-renderer, with -m3 and -code | 2026-12-19 | active |
| [009](009-foreground-service.md) | The background watch: an opt-in foreground service of type specialUse | 2026-12-19 | active |
| [010](010-device-key-authentication.md) | Dorsal authenticates by its registered device key, and does not exchange the pairing ticket | 2026-12-20 | active |
