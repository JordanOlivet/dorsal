# 005 — The build: package, toolchain, SDK levels and test set-up

Date: 2026-12-18
Status: active

## Context

ADR-004 chose the stack and left the versions to the skeleton (R-1.2), with compileSdk and targetSdk 35, the platform then installed. ADR-001 chose JUnit 5 and Robolectric and set the validation of Robolectric + Compose at the skeleton. The prior attempt `../orca-android` built on this machine with AGP 8.7.3, Kotlin 2.0.21 and Gradle 8.11.1, two years old; the user chose the latest stable versions instead (2026-12-18), to start on the toolchain the next years build on rather than migrate to AGP 9 soon after.

## Decision

- **Package**: `io.lakio.dorsal` for the `applicationId` and the Kotlin namespace; the user owns the domain `lakio.io`.
- **Toolchain**: Gradle 9.9.4 (wrapper), AGP 9.5.3 with its built-in Kotlin support (no `org.jetbrains.kotlin.android` plugin), Kotlin 2.5.0 through the Compose compiler plugin, the Compose BOM 2026.12.00, `activity-compose` 1.13.1. Every version sits in `gradle/libs.versions.toml` and is raised on purpose.
- **SDK levels**: compileSdk 37.2 (`release(37) { minorApiLevel = 2 }`), because the Compose libraries of that BOM require 37.1 or later; targetSdk 37; minSdk 26 unchanged. This supersedes ADR-004 on the SDK levels only.
- **JDK**: 17 or later for AGP; Robolectric's Android 17 runtime needs 21 or later. This machine runs JDK 22, CI Temurin 21.
- **Tests**: JUnit Jupiter 6.1.3, the current line of the JUnit platform ADR-001 calls JUnit 5, for the pure tests. Robolectric 4.18.1 runs on JUnit 4: its tests reach the platform through the vintage engine, in the same `testDebugUnitTest`. The first Compose test under Robolectric passes on SDK 37: the validation ADR-001 asked for is done.
- **Warnings fail the build**: Android Lint with `warningsAsErrors`, and the Kotlin compiler with `allWarningsAsErrors`. Four Lint checks are off because they turn red with the calendar, not with the code: `GradleDependency`, `NewerVersionAvailable`, `AndroidGradlePluginVersion`, `OldTargetApi`.
- **Backups**: none for now — `allowBackup="false"`, and rules that exclude every domain for Android 12+ (`dataExtractionRules`) and older (`fullBackupContent`), until the credential vault decides what may leave the device.

## Alternatives considered

- **The set the prior attempt built here** (AGP 8.7.3, Kotlin 2.0.21, Gradle 8.11.1, compileSdk 35): worked offline, but the AndroidX libraries would stay frozen at the end of 2024 and the AGP 9 migration would come soon after. Rejected by the user.
- **compileSdk 36**: the current AndroidX libraries refuse it (`core` 1.20 requires 37, Compose 1.13 requires 37.1).
- **Lint warnings left as warnings**: a warning nobody reads piles up; the check fails instead, and a check that must stay off says why in the build file.

## Consequences

- A new machine installs the platform `platforms;android-37.2` (AGP fetches it in CI when the runner lacks it).
- A version bump may move the compile SDK, the JDK or the Lint rules: it is a change of its own, checked by the whole check.
- The vintage engine stays while Robolectric runs on JUnit 4.
