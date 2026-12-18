# Status

The repository is bootstrapped on the common process rules (2026-12-18): `CLAUDE.md`, the ADRs, this status, the roadmap, the journal, the check `uv run tools/check.py` and the CI workflow. MIT license; the project lives on GitHub in the private repository `JordanOlivet/orca-android-app` (merges by rebase only, the branch deleted on merge). The Gradle + Compose skeleton compiles (R-1.2): package `io.lakio.dorsal`, AGP 9.5.3, Kotlin 2.5.0, compileSdk 37.2, targetSdk 37, minSdk 26 (ADR-005); the check builds the APK, runs the unit tests with the Robolectric UI test and Android Lint, locally and in CI.

The subject at hand is R-1, **Dorsal** — the Android companion app of `docs/prompt-orca-android.md`, renamed because "Orca Mobile" is the name of Orca's own app. The framing (R-1.1) is done: Orca has a real remote protocol, the one its official mobile app speaks (a JSON RPC over an end-to-end encrypted WebSocket, paired by QR code), and Dorsal speaks it directly (ADR-003); the stack is Kotlin, Compose, minSdk 26, manual injection, BouncyCastle (ADR-004). The product is in `docs/SPEC.md`, the architecture in `docs/ARCHITECTURE.md`, the protocol as Dorsal speaks it in `docs/PROTOCOL.md`; the plan and the research in `docs/journal/2026-12-18-R-1.1.md`.

## Next

R-1.7, the protocol spike: it retires the main risk of ADR-003 before the demo mode and the screens. The user agreed that the spike pairs a test device with the Orca of this machine, revoked after; a no-go is discussed with the user, not settled by falling back to a bridge.
