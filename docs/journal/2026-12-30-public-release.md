# Journal — the repository made ready to be public, 2026-12-30

Work outside the roadmap, at the user's request: check that nothing sensitive is in the repository, then write what a public repository lacks.

## Found

- **No secret in the history.** gitleaks 8.30.1 over the 274 commits: 37 findings, all false positives (36 synthetic values of the recorded fixture, one invented credential of the vault's test). A second pass with patterns of its own (tokens, private keys, e-mail and IP addresses, user paths) and a look at the fixture's values, field by field over its seven versions (up to eight samples per field), found no credential either. The texts of the 17 pull requests were searched too; of the CI logs, only the last run's.
- **What becomes visible and is accepted**: project names and a machine model in the fixture's first version (sanitized the same day, R-1.7), LAN and tailnet addresses in the journals, which are not reachable from the Internet, a machine's name and the names of sibling repositories in the status, the journals and the project skill, and the author's e-mail address, already public in other repositories. The history is not rewritten: GitHub keeps the old commits through the pull requests' refs, so a rewrite would also need a new repository.
- **No license file**: `CLAUDE.md` and `STATUS.md` said MIT, but without the file nobody has the right to reuse the code.
- **Ported code without its notice**: `domain/Diff.kt` follows Orca's `mobile-diff-lines.ts` (compared with the clone at `092d7bf2`), `protocol/e2ee` says in its own comments that it is ported from Orca, and the end-to-end encryption tests carry Orca's fixtures and vectors. Orca's MIT license asks for its notice to be kept. `Salsa20.kt` is ported from TweetNaCl.js, which is in the public domain and asks for nothing; it is named all the same. The review added `MutationEnvelope.kt` and the Gradle wrapper.
- The GitHub description called the app "Orca Mobile", the official app's name, which ADR-003 rules out.

## Done

- `README.md`, `LICENSE` (MIT), `THIRD_PARTY_NOTICES.md`, `SECURITY.md`.
- `docs/images/`: four captures of the demo mode, whose projects are invented.
- `CLAUDE.md` and `STATUS.md` no longer say the repository is private, and `CLAUDE.md` asks for a notice with each port.
- The GitHub description, changed on GitHub.

## How the captures were made

No device was connected and this machine has no emulator. A temporary Robolectric test, not committed, rendered `DorsalApp` in demo mode with `@GraphicsMode(NATIVE)`, `@Config(qualifiers = "w400dp-h860dp-xhdpi")` and `captureToImage()`. They show the app's real screens, without the system bars and with Robolectric's default dynamic colours. A fifth capture, a conversation with a diff, was dropped: its Markdown messages were not drawn yet when the image was taken.

## Review

An agent without this session's context read the diff against the code and Orca's sources. Fixed: the README said "tested" of writes that never ran against a live host, and did not say what Discard drops; the security policy did not say that an instance's snapshot outlives its removal, that the scanned link lives until the revocation, or that pairing opens the host's listener; two entries were missing from the notices.

Left, because they are code and this branch is documentation, and proposed to the user as subjects: a confirmation before Discard, the snapshot deleted with its instance, the reason of a refused host shown over a cached fleet (`fleetLoad` drops it once a snapshot is there), a hardening of the pairing, and tests of `git.discard`, `github.mergePR` and the approval and question answers in the remote client, which no test reaches (found while checking the README's claim).

## Verified

- `uv run tools/check.py`: every step passed.

## Not verified

- The README's build steps on a machine that has never built the project.

## Made public, 2026-12-30

At the user's word, once R-2.22 was merged and the repository renamed `dorsal`. gitleaks ran again over the history of `main`: the same 37 false positives. Then, each read back from GitHub's API:

- Private vulnerability reporting, which `SECURITY.md` relies on, and secret scanning with push protection.
- A ruleset on `main` that refuses a forced push and the deletion of the branch. It asks for no pull request, the user's choice, so small doc commits still go straight to it.
- An approval before CI runs for every outside contributor.

## Commits

Pull request #18, merged by rebase on 2026-12-30: `b274f0c`, `21b4ee0`, `255732d`, `fb6b0b5`. Then straight to `main`: `480f235` (the new name), `29b8bb1` (made public).
