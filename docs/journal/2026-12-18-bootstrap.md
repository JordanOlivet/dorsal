# Journal — bootstrap, 2026-12-18

## Plan

The user settled, before any file was written (questions of 2026-12-18):

- The deliverables sit at the repository root: `orca-android-app` is the project itself; the mission prompt moves to `docs/prompt-orca-android.md`.
- The common process rules of `~/.claude` govern the work, not the mission's "total autonomy, never ask a question" mode — the prompt was written to test a model; here the subject is worked for real. The prompt stays the product spec: plan before code, branches and pull requests, review, definition of done and the project memory follow the global rules.
- Full bootstrap: `CLAUDE.md`, the ADRs with their index, the journal, `STATUS.md`, the roadmap, the check with its ratchet, the CI.
- A private GitHub repository under JordanOlivet (creation to be confirmed by the user, with the push and the rebase-only setting); the first commits go straight to `main` (an empty repository has nothing to review against).
- MIT license.
- Test levels: JVM unit tests plus the Compose UI tests through Robolectric; integration and end-to-end absent with their reasons (ADR-001).
- The repository documentation is in English (the global rule, the precedent of Farfield and Krios); the mission's French-documentation requirement is set aside, and its `DECISIONS.md` and `PROGRESS.md` are superseded by `docs/adr/` and by the journal plus `STATUS.md`. Both points are raised again at the R-1 plan validation and listed in the final report.

The approach: write the repository files, initialise the ratchet baseline (empty, a new project), see the check fail once (a 601-line Kotlin file, two ADRs with the number 001), see it pass, commit on `main` in two commits (the tooling, then the docs).

## Done

- Repository files written: `.gitignore`, `.gitattributes`, `local.properties.example`, `tools/check.py`, `ruff.toml`, `.github/workflows/ci.yml`, `ratchet-baseline.txt` (initialised, empty), `CLAUDE.md`, `docs/adr/README.md` with ADR-001 (test strategy) and ADR-002 (the check), `docs/STATUS.md`, `docs/ROADMAP.md` (R-1 and its six sub-subjects), this journal. The mission prompt moved to `docs/prompt-orca-android.md`.
- Branch `main` created from the empty `master`; the two commits go straight to it (the user's decision).
- The check was seen failing once, then passing (evidence below).
- The private GitHub repository `JordanOlivet/orca-android-app` created and `main` pushed, after the user's confirmation of 2026-12-18; the repository merges by rebase only, with the branch deleted on merge.

## Verified

- `uv run tools/check.py` at commit time: `check: 5 steps passed` — sizes: 2 files checked, 0 over 600 lines; adr: 2 decisions, no number used twice; white space: clean; roadmap: 7 subjects, 0 plan links, no ID used twice, no dead link; ruff: All checks passed.
- The check was seen failing, and each failure was a step it must catch:
  - First run, 3 of 5 steps failed: `file sizes` and `ADR numbers` from the two planted demo files (`tools/tmp-size-demo.kt` at 601 lines, `docs/adr/001-duplicate-demo.md`), and `white space` from two real defects of the bootstrap itself — `.github/workflows/ci.yml` and `tools/check.py` had no final newline.
  - Repaired with the sanctioned mode `uv run tools/check.py --fix-whitespace` (2 files repaired), then the run failed on the two planted demos only.
  - The demo files removed, the run passed (the line above). The demo files were never committed.
- `ratchet-baseline.txt`: header only, 0 files over 600 lines — empty, as a new project's baseline stays.
- The roadmap's R-1 line carries "(mission: docs/prompt-orca-android.md)", which the roadmap ratchet does not read as a plan link (its `PLAN_LINKS` regex matches `plan:` only); the 0 plan links in the run above confirm it.
- CI ran green on the first push: run 50352212604, on `32f7ab2` (push event on `main`), conclusion success; the `Run the check` step passed. The workflow's Android steps join with R-1.2.

## Not verified

- Nothing is compiled: no Gradle project yet (R-1.2). The build, unit test and lint steps join `STEPS` then.
- Robolectric running the Compose UI tests on the JVM: not verified (no skeleton). ADR-001 sets its validation point at R-1.2, with instrumented tests as the fallback.
