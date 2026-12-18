# 006 — The layer import guard: a JUnit test over the sources

Date: 2026-12-18
Status: active

## Context

`docs/ARCHITECTURE.md` keeps `domain` and `protocol` free of Android and OkHttp, so the JVM tests reach them, and forbids a layer to import one above it; ADR-004 keeps them as packages of the one `app` module rather than modules of their own. The compiler cannot see that rule inside one module: something has to guard it, settled at R-1.2.

## Decision

A JUnit test, `LayerImportsTest`, reads the Kotlin files under `domain/` and `protocol/`, in both source roots AGP compiles (`src/main/java` and `src/main/kotlin`), and fails on an import of `android.`, `androidx.` or `okhttp3.`, or of a layer above: `domain` may not import `protocol`, `data`, `ui` or the root package, which is the `app` layer (`R`, `MainActivity`, the container); `protocol` may not import `data`, `ui` or the root package. It runs in `testDebugUnitTest`, so in the check and in CI. It also fails when the `src/main/java` root is missing, so a moved source tree cannot leave it guarding nothing. `ui` is not guarded yet: it imports `R` from the root package, and its rule waits for the view models (R-1.4).

It reads import lines only: a fully qualified name written in the code slips through, and the review catches it.

## Alternatives considered

- **A step of `tools/check.py`**: the same reading in Python; it would sit outside the Kotlin tests for no gain.
- **Pure Kotlin Gradle modules for `domain` and `protocol`**: the compiler would guarantee the rule, but ADR-004 keeps one module until the app grows; this ADR is superseded when they move.
- **A custom Lint rule**: a lint-checks module to write and keep up with the Lint API, for the same result.
- **ArchUnit or Konsist**: a dependency for one rule.

## Consequences

- No dependency; the guard costs a few milliseconds per test run.
- A new layer rule is a line in the test's table.
