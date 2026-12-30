# Third-party notices

Dorsal is under the MIT license (`LICENSE`). Parts of its source code are ported from the projects below, or taken from their tests. The libraries the build downloads are not in this repository; `gradle/libs.versions.toml` lists them, each under its own license.

## Orca

<https://github.com/stablyai/orca>, MIT license. Dorsal is not affiliated with Orca or its authors.

- `app/src/main/java/io/lakio/dorsal/protocol/`: the end-to-end encryption, the pairing offer and the RPC envelope, ported or reimplemented from Orca's TypeScript sources. `docs/PROTOCOL.md` cites the source of each part.
- `app/src/main/java/io/lakio/dorsal/domain/Diff.kt`: the line diff behind `buildPatch`, ported from `mobile/src/source-control/review/diff-state/mobile-diff-lines.ts`.
- `app/src/main/java/io/lakio/dorsal/data/remote/MutationEnvelope.kt`: the canonical JSON and the payload fingerprint, reimplemented from `src/shared/agent-session/lifecycle/operations/agent-session-mutation-envelope.ts`; the vectors of `MutationEnvelopeTest.kt` are computed from the same algorithm.
- `app/src/test/java/io/lakio/dorsal/protocol/`: test fixtures and vectors taken from Orca's own tests, or generated with its code.

```
MIT License

Copyright (c) 2026 Lovecast Inc.

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## TweetNaCl.js

<https://github.com/dchest/tweetnacl-js>, public domain (Unlicense).

- `app/src/main/java/io/lakio/dorsal/protocol/e2ee/Salsa20.kt`: the Salsa20 core and the secretbox, ported from it.

## Gradle wrapper

<https://github.com/gradle/gradle>, [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).

- `gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.jar`: the unmodified wrapper that downloads and starts Gradle.
