# Roadmap

## Planned

- [x] R-1 Dorsal — the Android companion app of Orca (mission: docs/prompt-orca-android.md)
  - [x] R-1.1 Framing: Orca research, the plan validated by the user, SPEC/ARCHITECTURE/PROTOCOL docs
  - [x] R-1.2 Gradle + Compose skeleton that compiles; the check runs the build, its unit tests and its lint
  - [x] R-1.7 Protocol spike: a JVM client pairs with a live Orca, passes the E2EE v2 handshake, lists repos, worktrees and agents
  - [x] R-1.3 Domain and demo mode: the model instance → projects → worktrees → agents → conversations, 4 projects × 4 agents, simulated streaming, unit tests
  - [x] R-1.4 MVP screens: dashboard, project selector, drawer, project detail, conversation, approvals, agent launch, diff review, add project, settings and instances
  - [x] R-1.8 Layer import guard for `ui`, with the view models (ADR-006)
  - [x] R-1.5 Orca network client: QR pairing, the real protocol, reconnection, switchable in the settings
  - [x] R-1.6 Finishing: notifications grouped by project, dark theme, loading/empty/error states, UI tests, self-review, final report
- [ ] R-2 The round after R-1: what the network client found it owed
  - [x] R-2.1 CI actions at their current majors: `actions/checkout`, `astral-sh/setup-uv`
  - [x] R-2.2 Terminal agents: the transcript, the `terminal.send` handle mapping, the error and stopped states (D.6)
  - [x] R-2.3 Model catalog for the launch screen: the `modelCatalog` union parsed into the models the launch offers (until then the launch runs on the host's default model)
  - [x] R-2.4 The device-key registration: Dorsal registers its device key on the connection that signed in with the pairing token and signs in with that key and the fork's id from the next on, proven live on 2026-12-20 on this machine's Orca; the ticket exchange is not sent — it retires the scanned link only at a sign-in with the new token, which a key-authenticated client never makes (the user's word, D.1)
  - [x] R-2.5 The live shapes of git.status and git.diff: recover them from the host and adjust the parsers — the Changes screen reads +0 -0 and an empty patch (deferred from R-1.6, D.7). Recovered from this machine's host on 2026-12-20 by the guarded probe and recorded in the fixture: the counters read `added`/`removed`, the patch is built from the two contents `git.diff` answers, and a per-file failure is contained; the staged/deleted/renamed entries and the binary arm stay read from the sources, and the call from Dorsal's own client waits for the device run
  - [ ] R-2.6 The layout audit fixes: the whole list of the journal 2026-12-19-R-1.6's "Layout audit" section — the crushed button and chip rows, the pairing sheet's overflow, the drawer's surface and focus, the selector sheet's scroll (the user's word, 2026-12-20)
  - [ ] R-2.7 The flaky protocol tests under load: `RemoteOrcaClientTest > the fleet subscription drives the fold` timed out on a loaded CI runner (found at R-2.1, its rerun green), `RemoteOrcaClientWritesTest > the clone reads the default parent and answers the repo id` failed once under a cold `--rerun-tasks` at R-2.2 and `RemoteOrcaClientWritesTest > the rename reaches repo update with the display name` failed on the CI of R-2.8's head, each green on its rerun — all three wait on real-time timeouts over a live in-process server; they must hold under load or move to virtual time. R-2.4's head added two to the same family, `RemoteOrcaClientTest > the installed agents carry the models of their catalog` and `RemoteOrcaClientGitWritesTest > the commit stages the changed files, commits and pushes` (in `RemoteOrcaClientWritesTest` when R-2.4 found it), both failing with the reader's "the connection was lost while the call waited" and green on the rerun of the failed jobs (the user's word, 2026-12-20)
  - [x] R-2.8 The live probe of the terminal writes: the three writes R-2.2 coded are called live on the user's throwaway project and accepted; the host answers `exitCause` on `terminal.show` alone, so the two derived states never fire on a real host, and the write from Dorsal's own client stays not verified (R-2.2's three open boxes) — it writes to the fleet, so it asks the user which project to run on first, and they prepare a throwaway project for it
  - [ ] R-2.9 The transcript's missing clock: a terminal agent's transcript entries carry no timestamp, so the conversation shows the agent's last change on every entry and the drawer's date grouping has nothing to read for one (R-2.2) — what the screen says instead is not settled
  - [ ] R-2.10 The instance endpoint editor: Dorsal stores one endpoint per instance and offers no way to correct one saved to an address the phone cannot reach — R-2.8's probe met it, the instance sat on a LAN IP while the phone left by Tailscale, and the app had only rename and remove (the user's word, 2026-12-20) — either an editor in the settings, or a pairing that advertises a reachable endpoint
  - [ ] R-2.11 The restart of a terminal agent: the restart opens a second agent in the workspace rather than bringing the stopped one back (R-2.8, proven live); documented for now, and this subject decides what the UI should do — close the old pane first, or stop offering the restart on a terminal agent
  - [ ] R-2.12 The project screen's default-model row: it renders no chips and no word on an empty catalog, while the launch screen says the launch runs on the host's default — found at R-2.3's review; the row was always empty on a real host and the user's word (D.1) scoped the text to the launch screen, and this subject gives the row its line (the user's word, 2026-12-20)
  - [ ] R-2.13 The mutate refusal read: `RemoteOrcaClient.mutate` reads the refusal with `result["refusal"]?.jsonObject`, which throws on a refusal that is not an object — the crash the R-2.3 review fixed in `describeCatalog`, pre-existing on main and outside that diff; this subject reads it leniently, the boundary convention `JsonReaders` states (the user's word, 2026-12-20)
  - [ ] R-2.14 The device key a re-pairing leaves behind: `Pairing.pair` seals the new token over the instance but drops no stored device key, so an instance that already holds one presents it on the next connection, the host refuses it and the fallback drops it — one refused connection, and a fork row for the user to revoke in Orca, where dropping the key with the token would cost nothing (found at R-2.4, the user's word, 2026-12-20)
  - [ ] R-2.15 The instance store's atomic update: `AppContainer.applyDeviceKey` reads the stored instance and writes it back, and a removal landing between the two still brings the instance back as a ghost holding a key and no token — a window of microseconds instead of the connection's life, and the store's own `upsert` and `remove` are already non-atomic; an update-if-present primitive would close it (found at R-2.4's re-review, the user's word, 2026-12-20)

## Dropped

None.

## Done

None.
