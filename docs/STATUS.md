# Status

The repository is bootstrapped on the common process rules (2026-12-18): `CLAUDE.md`, the ADRs (001 the test strategy, 002 the check), this status, the roadmap, the journal, the check `uv run tools/check.py` and the CI workflow. MIT license chosen; the project lives on GitHub in the private repository `JordanOlivet/orca-android-app` (created 2026-12-18, `main` pushed, merges by rebase only with the branch deleted on merge). Nothing is compiled yet: the Gradle skeleton is R-1.2.

The subject at hand is R-1, **Orca Mobile** — the Android companion app of `docs/prompt-orca-android.md`. Its plan (stack, protocol, phases) is written in the journal and validated by the user before any code.

## Next

R-1.1, the framing: research on Orca (the web, and the local checkouts `orca-android` and `orca-server-docker`), the plan for validation, then `docs/SPEC.md`, `docs/ARCHITECTURE.md` and `docs/PROTOCOL.md`.