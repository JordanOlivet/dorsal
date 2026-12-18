# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

**Orca Mobile**, an Android companion app that drives and supervises [Orca](https://github.com/stablyai/orca) — an agent development environment that runs several coding agents (Claude Code, Codex, OpenCode…) in parallel, each in its own git worktree — from a phone, while the Orca instance runs on a computer or a server. The reference use case: 4 GitHub projects with 4 agents each, 16 agents at once. Android native, Kotlin, Gradle; the UI stack and the minSdk are settled by the R-1 plan, not validated yet. MIT license, private repository. The mission prompt is `docs/prompt-orca-android.md`; the product spec lands in `docs/SPEC.md`, the architecture in `docs/ARCHITECTURE.md`, the app-to-Orca protocol in `docs/PROTOCOL.md` (R-1.1).

Read first, in order: `docs/STATUS.md` (where the project stands), `docs/ROADMAP.md` (all the planned work, in order), `docs/adr/README.md` (the index of the ADRs, binding; open the ones the work touches), the plan of the subject in progress in its journal file.

## Commands

```sh
uv run tools/check.py        # the check: file size ratchet, ADR numbers, white space, roadmap, Python analysis (before each commit; CI runs it)
```

The Gradle skeleton lands with R-1.2; then the check joins the build's steps, and these commands appear:

```powershell
.\gradlew.bat assembleDebug      # build the debug APK
.\gradlew.bat installDebug       # install on a connected device
.\gradlew.bat testDebugUnitTest  # the unit tests and the Robolectric UI tests (JVM)
```

## Test levels

| Level | Command | Runs in CI |
|-------|---------|------------|
| unit | `.\gradlew.bat testDebugUnitTest` (JUnit 5 on the JVM: the domain, the protocol parsing, the demo mode, the diff logic, the counters, the filters; the Compose UI tests of the main screens run here too, through Robolectric — ADR-001) | yes (the step joins the check with R-1.2) |
| integration | absent: no integration surface yet — no network client, no bridge until R-1.5. In its place: the protocol unit tests, then the bridge's own tests | no |
| end-to-end | absent: no emulator or device on this machine nor in CI, and a run needs a window and a GPU. In its place: the Robolectric UI tests, then a manual verification on a real device, said in the report when it happens | no: needs a window and a GPU |

## Hot paths

None declared yet: no measurement protocol exists. The R-1 plan names and measures the candidates: the multiplexed event streaming (one connection for all the agents), and the rendering of the agent lists with 16+ active agents across the projects.

## Architecture

Greenfield. The deliverables sit at the repository root: `app/` (the Android app), `bridge/` (the reference server speaking the protocol, R-1.5), `tools/` (the check), `docs/`. The layered architecture — UI, domain, data; where the framework-free logic lives; the data model instance → projects → worktrees → agents → conversations — is written in `docs/ARCHITECTURE.md` when the R-1.1 plan is validated, and this section is filled then.

## Departures from the global rules

- Static analysis of the Kotlin code is Android Lint (`./gradlew lint`), not Error Prone: the setup lists Error Prone for Java, ruff for Python and the .NET analyzers for C#; a Kotlin-only app has none of those, and Lint is the platform's analyzer (ADR-002). Detekt is not adopted for now; revisited if Lint proves too thin.
- The check is a Python script (`tools/check.py`, the Krios pattern), not a Gradle task: it works from the first commit, before the Gradle skeleton exists, and every step runs even when one fails.
- The mission prompt (`docs/prompt-orca-android.md`) was written to test a model in total autonomy; the user set that mode aside (2026-12-18): the common process rules govern — plan before code, branches and pull requests, review, definition of done — and the prompt stays the product spec. Where the prompt and the rules disagree (its "never ask a question", its French documentation requirement), the rules win; each disagreement is listed in the final report.

## Gotchas

- This machine runs JDK 22: Gradle needs a recent version to run on it (8.8 or later) and the Android Gradle Plugin needs JDK 17 or later. If the daemon rejects the JVM, set `org.gradle.java.home` machine-side (`~/.gradle/gradle.properties`), never in the tracked `gradle.properties`.
- `ANDROID_HOME` is unset here: the build reads `local.properties` (`sdk.dir`, see `local.properties.example`). The SDK on this machine is platform 35, build-tools 34 and 35.
- Robolectric downloads its `android-all` jars at the first test run: the first `testDebugUnitTest` needs the network.
- Windows: never round-trip source files through Windows PowerShell 5.1 text cmdlets (a UTF-8 BOM or a mangled encoding); use the edit tools or Python. Git Bash rewrites `branch:path` arguments: prefix with `MSYS_NO_PATHCONV=1`.