# /// script
# requires-python = ">=3.11"
# dependencies = []
# ///
"""The project's check (ADR-002): what every commit passes, and what CI runs.

    uv run tools/check.py                    # the check
    uv run tools/check.py --fix-whitespace   # repair what the white space step reports
    uv run tools/check.py --update-baseline  # after a listed file shrank: lower its entry

Every step runs even when one fails, so one run shows everything to fix. Exit code 1 when a
step failed. The last step is the Android build: the compile, the unit tests with the Robolectric
UI tests, and Android Lint.
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]

# The ratchet comes from the shared CI workflows repository through uv, pinned to a commit, so
# a run needs the network only until uv has cached it.
RATCHET_COMMIT = "d882ea5f6681fc2729d9cd257b9eb30283b76ab2"  # its tag v1.0.21
RATCHET = ["uvx", "--from", f"git+https://github.com/JordanOlivet/ci-workflows@{RATCHET_COMMIT}", "ratchet"]
BASELINE = "ratchet-baseline.txt"
# The source files held to the 600-line threshold and to the white space hygiene: the code, the
# build files, the Android resources and manifest. The ratchet fails only when no pathspec matches
# any file, so a pathspec may wait for its first file. The check and the update share this list,
# so an update never drops an entry it no longer matches.
SOURCE_PATHSPECS = ["*.kt", "*.kts", "*.gradle", "*.toml", "*.properties", "*.xml", "*.py", "*.sh", "*.bat", "*.yml", "*.yaml"]
# The Markdown docs are held to the white space hygiene only, not to the line threshold: the
# project skills under .claude/ are excluded, kept in their own workflow rather than the docs one.
DOC_PATHSPECS = ["*.md", ":(exclude).claude/**"]
# Static analysis of the Python tools (ADR-002), its files in ruff.toml. Pinned: a newer ruff
# can add rules that fail the check. The Kotlin code's is Android Lint, in the Gradle build.
RUFF = ["uvx", "ruff@0.17.6"]
# The Android build through the Gradle wrapper (ADR-002, ADR-005). Lint fails on a warning too:
# its configuration is in app/build.gradle.kts.
GRADLEW = str(REPO / ("gradlew.bat" if os.name == "nt" else "gradlew"))
ANDROID_TASKS = ["assembleDebug", "testDebugUnitTest", "lintDebug", "--console=plain"]

STEPS: list[tuple[str, list[str]]] = [
    ("file sizes", [*RATCHET, "sizes", "--baseline", BASELINE, *SOURCE_PATHSPECS]),
    ("ADR numbers", [*RATCHET, "adr", "docs/adr"]),
    ("white space", [*RATCHET, "whitespace", *SOURCE_PATHSPECS, *DOC_PATHSPECS]),
    ("roadmap", [*RATCHET, "roadmap", "docs/ROADMAP.md"]),
    ("Python analysis", [*RUFF, "check", "."]),
    ("Android build, tests and lint", [GRADLEW, *ANDROID_TASKS]),
]


def passed(command: list[str]) -> bool:
    try:
        return subprocess.run(command, check=False, cwd=REPO).returncode == 0
    except OSError as error:
        # A tool that is not installed (uv, uvx) fails its step; the other steps still run.
        print(f"check: cannot start {command[0]}: {error}", flush=True)
        return False


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--fix-whitespace", action="store_true", help="repair trailing white space, indentation tabs and missing final newlines")
    mode.add_argument("--update-baseline", action="store_true", help="lower and remove baseline entries; never adds or raises one")
    arguments = parser.parse_args()

    if arguments.fix_whitespace:
        return 0 if passed([*RATCHET, "whitespace", "--fix", *SOURCE_PATHSPECS]) else 1
    if arguments.update_baseline:
        return 0 if passed([*RATCHET, "sizes", "--baseline", BASELINE, "--update", *SOURCE_PATHSPECS]) else 1

    failed = []
    for name, command in STEPS:
        print(f"check: {name}...", flush=True)
        if not passed(command):
            failed.append(name)
            print(f"check: {name} FAILED", flush=True)
    if failed:
        print(f"check: {len(failed)} of {len(STEPS)} steps failed: {', '.join(failed)}")
        return 1
    print(f"check: {len(STEPS)} steps passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
