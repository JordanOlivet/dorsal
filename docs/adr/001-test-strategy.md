# 001 — Test strategy: JVM unit tests, Robolectric UI, no end-to-end level

Date: 2026-12-18
Status: active

## Context

The mission (`docs/prompt-orca-android.md`, §5) asks for unit tests of the logic — protocol parsing, status handling, the counters aggregated per project, the multi-project filtering, the demo mode, the diff logic — and "at least a few interface tests on the main screens". This machine has an Android SDK (platform 35, build-tools 34 and 35) but no emulator, no system image and no AVD; the CI runners here run the test levels that need no window and no GPU.

## Decision

- **Unit level**: JUnit 5 tests on the JVM over everything framework-free: the domain, the protocol parsing, the demo mode, the diff logic, the counters, the filters. Command: `./gradlew testDebugUnitTest`.
- **UI level**: the Compose UI tests of the main screens run on the JVM through Robolectric, in the same command — no emulator. To be validated when the skeleton lands (R-1.2): if Robolectric and Compose prove insufficient on a screen, that screen's test becomes an instrumented test, and this ADR is amended, not retracted.
- **Integration level**: absent for now — no integration surface exists before the network client and the bridge (R-1.5). What stands in for it: the protocol unit tests, then the bridge's own tests.
- **End-to-end level**: absent. Reason: no emulator or device on this machine nor in CI, and an end-to-end run needs a window and a GPU. What stands in for it: the Robolectric UI tests, then a manual verification on a real device, said in the report when it happens.

## Alternatives considered

- **Instrumented tests on an emulator**: rejected for now — the emulator and a system image are a heavy download (~2 GB) this machine does not have, and the setup keeps out of CI the levels that need a window and a GPU. Kept as the fallback of the UI level above.
- **Unit tests only**: rejected — the mission asks for interface tests, and Robolectric reaches them on the JVM without an emulator.

## Consequences

Every test runs where the code runs: CI and this machine execute the whole check with no device. The manual verification on a real device stays the user's, and the report says what was verified how.
