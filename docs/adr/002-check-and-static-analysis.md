# 002 — The check: one script, the ratchet pinned, Android Lint for the Kotlin code

Date: 2026-12-18
Status: active

## Context

The global rules ask for one check command from the first commit: white space hygiene, static analysis, the fast tests, the file size ratchet, the ADR numbers. The setup lists Error Prone for Java, ruff for Python and the .NET analyzers for C#; this project is Kotlin-only on the app side, plus a Python tool — a case the list does not cover. Farfield runs its check as a Gradle task (`projectCheck`); Krios, which has no root Gradle build, runs `uv run tools/check.py`.

## Decision

- The check is `uv run tools/check.py` from the repository root (the Krios pattern): every step runs even when one fails, so one run shows everything to fix; exit code 1 when a step failed. Two repair modes: `--fix-whitespace`, `--update-baseline`.
- The ratchet (sizes, ADR numbers, white space, roadmap) comes from `JordanOlivet/ci-workflows` through uvx, pinned to commit `d882ea5f6681fc2729d9cd257b9eb30283b76ab2` — its tag `v1.0.21`. The baseline `ratchet-baseline.txt` starts empty and stays empty unless a listed file is already above the threshold; an entry is never raised by hand, and a shrunken listed file is lowered with `--update-baseline`.
- Static analysis of the Kotlin code: **Android Lint** (`./gradlew lint`), the platform's analyzer, joining the check with the R-1.2 skeleton. Error Prone does not apply — the app side has no Java source. Detekt is not adopted for now (YAGNI); revisited if Lint proves too thin.
- The Python tools go through `uvx ruff@0.17.6 check` with its default rules, `ruff.toml` holding it to `*.py`. Both versions pinned: a newer ruff can add rules that fail the check.
- No layout formatter (global rule): white space hygiene is the floor — no trailing white space, no tab in an indentation, a final newline — on the source files of `SOURCE_PATHSPECS`.
- The file size threshold is the global 600 lines. The Kotlin, Gradle and YAML pathspecs are declared from day one: the ratchet fails only when no pathspec matches any file, so the list grows with the project without touching the check.

## Consequences

The check passes from the first commit, before any Gradle file exists. The Android steps (compile, unit tests, lint) join `STEPS` in R-1.2, with the JDK and the Android SDK in the CI workflow.
