# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

**Dorsal**, an Android companion app that drives and supervises [Orca](https://github.com/stablyai/orca) — an agent development environment that runs several coding agents (Claude Code, Codex, OpenCode…) in parallel, each in its own git worktree — from a phone, while the Orca instance runs on a computer or a server. The reference use case: 4 GitHub projects with 4 agents each, 16 agents at once. Dorsal speaks Orca's own remote protocol (a JSON RPC over an end-to-end encrypted WebSocket, paired by QR code), as Orca's official mobile app does (ADR-003); the mission prompt called the app "Orca Mobile", the official app's name, so it is named Dorsal. Android native: Kotlin, Compose, minSdk 26 (ADR-004), package `io.lakio.dorsal` (ADR-005). MIT license (`LICENSE`); a port of someone else's code gets its entry in `THIRD_PARTY_NOTICES.md`. The mission prompt is `docs/prompt-orca-android.md`; the product spec is `docs/SPEC.md`, the architecture `docs/ARCHITECTURE.md`, the protocol as Dorsal speaks it `docs/PROTOCOL.md`.

Read first, in order: `docs/STATUS.md` (where the project stands), `docs/ROADMAP.md` (all the planned work, in order), `docs/adr/README.md` (the index of the ADRs, binding; open the ones the work touches), the plan of the subject in progress in its journal file.

## Commands

```sh
uv run tools/check.py        # the check: file size ratchet, ADR numbers, white space, roadmap, Python analysis, then the Android build, its unit tests and Lint (before each commit; CI runs it)
```

```powershell
.\gradlew.bat assembleDebug      # build the debug APK
.\gradlew.bat installDebug       # install on a connected device
.\gradlew.bat testDebugUnitTest  # the unit tests and the Robolectric UI tests (JVM)
.\gradlew.bat lintDebug          # Android Lint; a warning fails it (ADR-005)
```

## Test levels

| Level | Command | Runs in CI |
|-------|---------|------------|
| unit | `.\gradlew.bat testDebugUnitTest` (JUnit Jupiter on the JVM: the domain, the protocol parsing, the demo mode, the diff logic, the counters, the filters, the layer import guard; the Compose UI tests of the main screens run here too, through Robolectric on JUnit 4 and the vintage engine — ADR-001, ADR-005) | yes |
| integration | `.\gradlew.bat testDebugUnitTest` (the protocol stack against an in-process fake Orca server on the JVM — a MockWebServer WebSocket upgrade replaying the sanitized recorded exchanges, `protocol/integration/`, ADR-007 superseding ADR-001 on that point; the live spike `LiveSpikeTest`, guarded by `DORSAL_SPIKE=1`, pairs with the real Orca of the machine and stays local) | yes; the live spike, no |
| end-to-end | absent: no emulator or device on this machine nor in CI, and a run needs a window and a GPU. In its place: the Robolectric UI tests, then a manual verification on a real device, said in the report when it happens | no: needs a window and a GPU |

## Hot paths

None declared yet: no measurement protocol exists. The candidates are named in `docs/ARCHITECTURE.md` and measured when they exist (R-1.5, R-1.6): the decoding and routing of the multiplexed stream (one connection for all the agents), and the rendering of the agent lists with 16+ active agents across the projects.

## Architecture

Written in `docs/ARCHITECTURE.md`; the skeleton compiles (R-1.2), the domain and the demo mode are in place (R-1.3), and the MVP screens are (R-1.4): one `MainActivity`, the root composable `ui/DorsalApp.kt` with the navigation graph, one package per screen in `ui` (`dashboard`, `drawer`, `conversation`, `approvals`, `project`, `launch`, `changes`, `addproject`, `settings`, each with its view model), the theme, the `domain` model with its `OrcaClient` contract and the diff parser, `data` with `FleetRepository`, the settings store and the demo's scripted fleet. The conversations' Markdown is rendered by the library of ADR-008 behind `ui/markdown/MarkdownText.kt`. The deliverables sit at the repository root: `app/` (the Android app), `tools/` (the check), `docs/`; no `bridge/` (ADR-003).

- One `app` module, the layers as packages: `domain` and `protocol` are pure Kotlin (no Android import, tested on the JVM, guarded by `LayerImportsTest` — ADR-006), `data` holds the two `OrcaClient` implementations (demo and remote), the cache and the credential vault, `ui` the Compose screens and view models; one application container wires them by hand (ADR-004).
- Every screen talks to `OrcaClient`; the demo mode and a paired Orca are switched in the settings.
- The model is instance → projects (Orca repos) → worktrees → agents (chat or terminal) → conversations; Orca's four agent states map to Dorsal's in one pure function (`docs/SPEC.md`).
- One WebSocket per instance carries every subscription; the protocol's sources in Orca's code are cited in `docs/PROTOCOL.md`, at a pinned Orca commit.

## Departures from the global rules

- Static analysis of the Kotlin code is Android Lint (`lintDebug`, run by the check), not Error Prone: the setup lists Error Prone for Java, ruff for Python and the .NET analyzers for C#; a Kotlin-only app has none of those, and Lint is the platform's analyzer (ADR-002). Detekt is not adopted for now; revisited if Lint proves too thin.
- The check is a Python script (`tools/check.py`, the Krios pattern), not a Gradle task: it works from the first commit, before the Gradle skeleton exists, and every step runs even when one fails.
- The mission prompt (`docs/prompt-orca-android.md`) was written to test a model in total autonomy; the user set that mode aside (2026-12-18): the common process rules govern — plan before code, branches and pull requests, review, definition of done — and the prompt stays the product spec. Where the prompt and the rules disagree (its "never ask a question", its French documentation requirement), the rules win; each disagreement is listed in the final report. Confirmed by the user at the R-1.1 plan (2026-12-18): the documentation is in English; `docs/adr/`, the journal and `STATUS.md` replace `DECISIONS.md`, `PROGRESS.md` and `REPORT.md`; no `bridge/`, no push, no relay (ADR-003).

## Gotchas

- This machine runs JDK 22, CI Temurin 21: AGP needs JDK 17 or later, Robolectric's Android 17 runtime 21 or later. If the daemon rejects the JVM, set `org.gradle.java.home` machine-side (`~/.gradle/gradle.properties`), never in the tracked `gradle.properties`.
- `ANDROID_HOME` is unset here: the build reads `local.properties` (`sdk.dir`, see `local.properties.example`); escape the drive letter's colon (`C\:/...`), or Lint fails on the file. The build compiles against `platforms;android-37.2` (ADR-005): `sdkmanager "platforms;android-37.2"` on a new machine.
- Robolectric downloads its `android-all` jars at the first test run: the first `testDebugUnitTest` needs the network.
- Windows: never round-trip source files through Windows PowerShell 5.1 text cmdlets (a UTF-8 BOM or a mangled encoding); use the edit tools or Python. Git Bash rewrites `branch:path` arguments: prefix with `MSYS_NO_PATHCONV=1`.
- `android.util.Log` is not mocked in plain JVM unit tests: a main class that logs needs its tests under Robolectric (the remote client's integration test is one).
