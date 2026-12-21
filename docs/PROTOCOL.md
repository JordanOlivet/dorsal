# Dorsal — the Orca remote protocol, as Dorsal speaks it

Dorsal does not define a protocol: it speaks Orca's own remote runtime protocol, the one Orca's official mobile app, its CLI and its remote clients speak (ADR-003). Orca publishes no specification; the reference is Orca's source code (MIT). This file records the part Dorsal uses, with the source of each fact, so the client can be checked when Orca changes.

- **Sources read**: `stablyai/orca` at commit `b57af16` (2026-12-18), paths below relative to its root. The live runtime probed: Orca 1.4.313 on Windows. The checkout is 1.4.214; the mobile RPC server and the E2EE areas diff empty between `b57af16` and the `v1.4.313` tag (checked 2026-12-19), so the pinned sources describe the live host for the scope of this file.
- **Confidence**: the protocol spike of 2026-12-19 exercised the handshake, the auths and the listings against that live host; what it confirmed is stated without a mark. The facts marked *(to confirm, …)* were read in the sources but not yet exercised, and the section 8 list says what stays open.

## 1. Transport

- A WebSocket to the Orca runtime, port 6768 by default (`orca serve` moves to another port when 6768 is taken; the pairing offer carries the real endpoint). `ws://` on a LAN or a tailnet; `wss://` when a reverse proxy terminates TLS in front of Orca.
- No TLS is required on a LAN: confidentiality and authenticity come from the end-to-end encryption inside the socket (section 3). Sources: `mobile/README.md`, `docs/site/content/docs/mobile.mdx`.
- Orca's hosted relay (`relay.onorca.dev`) is not used: it needs an Orca Cloud account on the host and Orca's servers (`src/shared/remote-runtime/pairing/mobile-pairing-connection-mode.ts`). Dorsal pairs and connects directly.
- Orca caps unauthenticated connections at 64 per source IP (loopback exempt); a reverse proxy makes every client share its IP (`../orca-server-docker`, R-5 journal).

## 2. Pairing

- The user asks Orca for a mobile pairing offer: Settings → Mobile in Orca desktop, or `orca pair --mobile [--address <host>]` on the host. Orca shows a QR code and a link.
- The link is `orca://pair?code=<base64url JSON>` (`mobile/src/pairing/pairing.ts`). The JSON, version 2 (`src/shared/remote-runtime/pairing/`):
  - `v`: 2;
  - `endpoint`: the WebSocket URL to dial;
  - `deviceToken`: the pairing credential;
  - `publicKeyB64`: the host's X25519 public key, pinned by the client;
  - optional `pairedDeviceId`, `scope`, `hostDescriptor`; `relay` (ignored by Dorsal).
- An offer is valid 10 minutes for a phone; an unused offer is reused until rotated (`orca pair --rotate`). Once paired, the device keeps its access until revoked in Orca (`orca pair devices`, `orca pair revoke <id>`, or the desktop's device list), which closes its live connections.
- After the first connection, current clients move off the pairing token. Orca's own client registers an Ed25519 device key and keeps the scanned token as the recovery path, exchanging the token only on a host that lacks the device-key capability (`mobile/src/pairing/mobile-device-key-registration.ts`, `finalizeMobilePairingCredential`). **Dorsal follows that shape (R-2.4)**: on the connection that signed in with the token, and only where the host advertises `pairing.device-key.v1`, it registers a fresh key — the proof binds to that connection's transcript hash — and from the next connection on it authenticates by that key and the fork's id. The token stays in the vault as the recovery path, and a key the host refuses is dropped from it so the token stands (section 3.4). Two facts the R-1.7 run settled and the R-2.4 probe of 2026-12-20 confirmed: only a socket that signed in with the pairing token itself may propose the replacement, and the registration **forks a key-only device row** — the response names the fork's `deviceId`, the token row keeps no key, and a reconnect presents the fork's id with a proof of purpose `auth` over the new transcript (`runtime-rpc-device-key-registration.ts`).
- **The ticket exchange, which Dorsal does not send.** `pairing.exchangeTicket` (`ticket-exchange-contract.ts`, 48 to 128 lowercase hex characters) swaps the scanned code for a token the client mints, and the host retires the scanned link **at the first sign-in with the new token** (`device-registry.ts`, `retirePairingToken`). A client that authenticates by its device key never signs in with an exchanged one, so beside a registration the exchange retires nothing; Orca's client keeps it as the older-host fallback, and Dorsal — which supports the protocol versions it was tested against — does not implement it.
- Dorsal stores, per instance: the endpoint, the pinned host public key, the device id, and the credential (token or device key) encrypted under a Keystore key (`docs/ARCHITECTURE.md`). The endpoint is editable in the settings (R-2.10); the pinned key stands with it — the address is a route to the same host, and one that reaches another machine fails the handshake.

## 3. Handshake and encryption (E2EE v2)

Sources: `src/shared/remote-runtime/e2ee/` — `mobile-e2ee-v2-contract.ts` (messages, transcript), `paired-e2ee-client-handshake.ts` (auth), `paired-e2ee-v2-key-schedule.ts` (keys), `mobile-e2ee-v2-framing.ts` (frames), the test vectors in `mobile-e2ee-v2-fixtures.ts`; `src/shared/remote-runtime/pairing/device-key-proof.ts`; the host side in `src/main/runtime/rpc/mobile/e2ee/e2ee-channel.ts`.

### 3.1 Hello and ready

The client opens the socket with a fresh X25519 key pair and a 32-byte random nonce, and sends a text frame:

```json
{"type":"e2ee_hello","v":2,"clientPublicKeyB64":"…","clientNonceB64":"…",
 "capabilities":{"framing":[2],"payloadKinds":["text","binary"],"ciphers":["xsalsa20-poly1305","aes-256-gcm"]},
 "context":{"protocol":"orca-mobile-e2ee","initiator":"mobile","responder":"desktop","transport":"direct"}}
```

The host answers:

```json
{"type":"e2ee_ready","v":2,"desktopPublicKeyB64":"…","clientNonceB64":"…","desktopNonceB64":"…",
 "selection":{"framing":2,"payloadKinds":["text","binary"],"cipher":"…"},"context":{…}}
```

The client checks that the host key equals the pinned one, and that the echoed nonce, the selection and the context match its hello; any mismatch aborts. `ciphers` is optional in the hello and `cipher` in the ready; without them the cipher is XSalsa20-Poly1305.

### 3.2 Transcript and keys

- **Transcript**: a sequence of name/value pairs, each encoded as `uint32 len(name) ‖ name ‖ uint32 len(value) ‖ value`, big-endian, names in UTF-8, in this order: `domain` (`orca-mobile-e2ee/v2/transcript`); then from the hello `mobile-to-desktop.type`, `.version` (uint32), `.client-public-key` (32 raw bytes), `.client-nonce`, `.capabilities.framing` (a number list), `.capabilities.payload-kinds` (a string list), `.capabilities.ciphers` (only when offered), `.context.protocol`, `.context.initiator`, `.context.responder`, `.context.transport`, `.context.relay-host-id` (empty for a direct connection); then from the ready `desktop-to-mobile.type`, `.version`, `.desktop-public-key`, `.client-nonce-echo`, `.desktop-nonce`, `.selection.framing` (uint32), `.selection.payload-kinds`, `.selection.cipher` (only when selected), and the five context fields under `desktop-to-mobile.`. A number list is `uint32 count ‖ uint32…`; a string list is `uint32 count ‖ (uint32 len ‖ utf8)…` (`encodeMobileE2EEV2Transcript`).
- **Shared secret**: NaCl `box.before` — X25519, then HSalsa20 of the result with a zero input.
- **Keys**: HKDF-SHA256, salt `SHA-256("orca-mobile-e2ee/v2/salt\0" ‖ clientNonce ‖ desktopNonce)`, info `"orca-mobile-e2ee/v2/session\0" ‖ SHA-256(transcript)`, 96 bytes: the mobile-to-desktop key (0–31), the desktop-to-mobile key (32–63), the session id (64–95). `SHA-256(transcript)` is the transcript hash used by the auth.

### 3.3 Frames

Every frame after the ready is sealed. Each direction keeps its own 64-bit counter, from 0, incremented per frame; the receiver expects the exact next value. Direction byte: 0 mobile-to-desktop, 1 desktop-to-mobile. Payload kind byte: 0 text (JSON), 1 binary. A live-host trap the spike paid for: counter 0 writes the same bytes under either endianness, so a little-endian counter passes every counter-0 vector and is rejected from the second frame on — the vectors pinning the layout must use non-zero counters.

- **Header** (42 bytes): session id (32) ‖ direction (1) ‖ payload kind (1) ‖ counter (8, big-endian).
- **XSalsa20-Poly1305**: the nonce (24 bytes) is derived, never random: session id bytes 0–11 ‖ frame version `2` ‖ direction ‖ payload kind ‖ `0` ‖ counter (8, big-endian). The frame is `nonce ‖ secretbox(header ‖ payload)`, the secretbox being NaCl's (16-byte MAC first, then the ciphertext). The receiver rebuilds the nonce, rejects a frame whose nonce differs, opens it and checks the header.
- **AES-256-GCM**: the IV (12 bytes) is derived: session id byte 0 ‖ byte 1 ‖ frame version `2` ‖ `(direction << 1) | payload kind` ‖ counter (8, big-endian). The header is not encrypted: it is the associated data. The frame is `IV ‖ tag (16) ‖ ciphertext` — the tag **before** the ciphertext, the reverse of what Java's `Cipher` produces, so it is moved on seal and on open.

### 3.4 Authentication

The first sealed frame (counter 0) is the auth, one of:

- `{"type":"e2ee_auth","v":2,"transcriptHashB64":"…","deviceToken":"…"}` with the pairing token or the client's own token;
- `{"type":"e2ee_auth","v":2,"transcriptHashB64":"…","deviceId":"…","deviceProofB64":"…"}` with a registered device key: an Ed25519 signature of `"orca-device-proof/v1\0auth\0" ‖ transcriptHash`.

An optional `clientCapabilities` list can ride on the auth; hosts older than that field answer `bad_auth`, so Dorsal declares its capabilities after the auth instead (section 5). The host answers `{"type":"e2ee_authenticated","v":2,"transcriptHashB64":"…"}`; the client checks the hash equals its own, or aborts. Dorsal waits for that frame before its first request; the live run confirms the RPC answers follow.

The rejection path, confirmed live (`mobile-e2ee-auth-validation.ts`): the host seals an error frame before closing — `{"type":"e2ee_error","error":{"code":"…","deviceId":"…"?}}` with codes `bad_auth`, `bad_proof`, `unauthorized`, `device_revoked` or `registry_unavailable` — and closes with the reason "Invalid e2ee_auth", "Unauthorized" or "Device registry unavailable". Separately, the host closes with 4003 "Too many decryption failures" after five consecutive frames that fail to open, and stays silent below that (`e2ee-channel.ts`): RPC silence on a live socket is a decrypt-failure signal, not a hang, and a client must not read it as one.

What Dorsal does with the code (R-2.4, `data/remote/AuthRejection.kt`): a device the host revoked or never admitted ends the instance — `device_revoked`, `unauthorized` — and a registry the host could not read is retried, the credential standing; a **key** the host refuses is dropped from the vault, so the next attempt signs in with the pairing token instead of presenting the same key forever; a **token** it refuses ends the instance too, re-pairing being the answer. A code Dorsal has not seen is read by the credential that carried it — a key falls back, a token ends — and nothing is narrowed by guessing.

A legacy v1 scheme (NaCl box with a nonce prefix, a bare `e2ee_authenticated`) exists for old clients; Dorsal speaks v2 only.

## 4. RPC envelope

Sources: `mobile/src/transport/rpc/rpc-wire-types.ts`, `src/shared/remote-runtime/rpc/rpc-response-shape.ts`; the parameter schemas in `src/shared/rpc-contract/` (`rpc-params-catalog.generated.ts`).

- Request: `{"id":"<unique>","method":"<name>","params":{…}}`.
- Response: `{"id":…,"ok":true,"result":…}` or `{"id":…,"ok":false,"error":{"code":"<snake_case>","message":…,"data":…}}`; error codes such as `method_not_found`, `invalid_params`.
- Subscription: a request whose responses carry `"streaming":true` and reuse the request id, until the matching unsubscribe method (for example `agentSession.unsubscribe`).
- The session writes carry a mutation envelope inside their params (R-1.5, hand-written from the sources, not verified against the live host): `{"envelope":{"sessionId":…,"clientOperationId":…,"expectedRuntimeFence":…,"payloadFingerprint":…}, …fields}` — the operation id the caller mints, the fence the fold last saw, and the fingerprint: the sha256 hex of the canonical JSON (sorted keys, compact, JavaScript `JSON.stringify` semantics) of the fingerprint method, the session and the fields. A refusal arrives inside an ok result (`"ok":true` with `result.ok=false` and a `refusal`), distinct from an RPC error; Dorsal throws it as the write's failure.
- The local CLI speaks the same envelope: `orca agent list --json` answers `{"id":…,"ok":true,"result":{"agents":[…]}}` (probed, Orca 1.4.313).

## 5. Versions and capabilities

- `status.get` returns the host's protocol version and capabilities. At `b57af16`: `RUNTIME_PROTOCOL_VERSION = 3`, the minimum client version 2, the minimum server version 2 (`src/shared/remote-runtime/protocol/protocol-version.ts`).
- Orca's stated policy, in that file: the version is bumped for a removed method, a newly required parameter, a changed field meaning, framing or auth; optional fields, new methods and ignorable events are additive. Peers never need equal app versions.
- About a hundred named capabilities are negotiated (`RUNTIME_CAPABILITIES`, `NATIVE_REMOTE_RUNTIME_CLIENT_CAPABILITIES`). The host's come back from `status.get`; the client declares its own with `runtime.clientCapabilities.update` after the auth, as Orca's app does (`mobile/src/transport/connection/mobile-runtime-capability-negotiation.ts`). Dorsal declares only the capabilities it honours, and checks the ones its features need.
- The host gates the structured-session methods and `agent.launch` on two of those capabilities: `agent-session.structured.v1` (`src/shared/agent-session/capabilities/agent-session-runtime-capabilities.ts`) and `agent.launch.v2` (`src/shared/agent-launch/contracts/agent-launch-runtime-capability.ts`). A client that has not declared them is refused with `runtime_error` and `structured_agent_session_unsupported` or `agent_launch_unsupported` (live, 2026-12-19). Dorsal declares both, since it renders the structured conversations and launches agents.
- Dorsal declares a third, `agent-session.coherent-model-catalog.v1` (`src/shared/agent-session/capabilities/structured-agent-session-surface-capabilities.ts`): the host reads `agentSession.modelCatalog` in the legacy scope for a client without it, and the official mobile client declares it too (`mobile/src/transport/connection/mobile-runtime-client-capabilities.ts`). Dorsal's launch offers the catalog the host launches with, so it declares it (R-2.3).
- Dorsal's rule: it supports the protocol versions it was tested against (3 at the start). A host outside that range gets a clear "unsupported Orca version" screen, never a half-working app. Unknown fields are ignored; unknown events are logged and skipped.

## 6. Streaming

- One socket per instance carries every request and subscription.
- Terminal output travels in binary frames with an opcode protocol (output, snapshot, resize, ack, input-ack, set-output-paused…), with credit-based backpressure (`terminal.ackOutput`) (`src/shared/terminal/stream/terminal-stream-protocol.ts`). Dorsal's MVP does not subscribe to raw terminal output (no terminal emulator); it reads transcripts.
- On reconnect the handshake and the auth run again, then the client replays its subscriptions (`mobile/terminal-output-streaming-findings.md`). Orca's app backs off from 500 ms to 60 s, then trickles (`rpc-client-reconnect-schedule.ts`); Dorsal backs off the same way, doubling to 60 s and keeping retrying — Orca's schedule caps at twelve attempts, then trickles.

## 7. The methods Dorsal uses

All are in Orca's mobile allowlist (`src/main/runtime/rpc/server/runtime-rpc-mobile-*.ts`). Parameters and results follow the schemas of `src/shared/rpc-contract/`; the shapes the spike exercised are pinned by the recorded exchanges of 2026-12-19 (`app/src/test/resources/spike/exchanges.jsonl`, replayed by `ProtocolIntegrationTest`, ADR-007). The client's own methods (R-1.5) are driven in CI by hand-written fixtures read from the sources at `092d7bf2` — the shapes section 8 marks "not verified" wait for the device run. The git pair is the exception: `git.status` and `git.diff` are recorded from the live host by the R-2.5 probe of 2026-12-20 and replayed from the fixture.

| Feature | Methods |
|---------|---------|
| Connect | `status.get`, `runtime.clientCapabilities.update`, `pairing.registerDeviceKey` (the device key Dorsal registers on its token connection, R-2.4 and section 2; the ticket exchange it does not send) |
| Projects | `repo.list`, `repo.defaultCreateParent` (the clone's destination), `repo.add` (a folder on the host), `repo.clone` (a GitHub URL), `repo.update` (rename, base ref, hide); `repo.searchRefs` (the base-branch list) is not called yet, and removing a repo (`repo.rm`) is not open to mobile clients |
| Worktrees | `worktree.list` (the fleet; the linked pull request travels with it) |
| Agents | `agent.list` (chat and terminal agents with their state), `agent.launch` (a chat on a created worktree), `agentSession.agents` (the registered agent types), `agentSession.modelCatalog` (the models each agent offers, the subsection below); `agent.show` is not called, the `paneKey` its `places` carry coming from `agent.list` itself |
| Live state | `session.tabs.subscribeAll` carries the fleet's state changes, chat and terminal agents alike: the census anchors the snapshot, the `updated` frames keep it current; `agentSession.subscribeStatus` stays on the probe's side |
| Chat conversation | `agentSession.subscribe` (snapshot, batch, reset and end events of journal items: message, tool-call, diff, approval, question; the host releases the stream when the socket closes), `agentSession.send`, `agentSession.cancel`, `agentSession.respondToApproval` (options with intents allow_once, allow_always, reject_once, reject_always), `agentSession.respondToQuestion` — the four writes carry the mutation envelope (section 4); restart a stopped chat with `agentSession.continueInterrupted`, falling back to `agentSession.restartContinue` *(the fallback's applicability not verified against the live host)* |
| Terminal agent | `agent.read` (the transcript, re-read on the fleet's movement — no subscription carries it), `terminal.list` (the panes, joined to an agent by its `paneKey`), `terminal.send` (the text, the quick replies and the interrupt, by the pane's handle); a restart is `agent.launch` on the worktree the agent already has |
| Changes | `git.status`, `git.diff` (the live shapes, the subsection below), `git.discard`, `git.stage`, `git.commit`, `git.push`, `github.mergePR` (the worktree's linked pull request, from `worktree.list`); `github.prForBranch` is not called |

What Dorsal never calls: the relay methods, push registration (`notifications.registerPush`: Orca's push gateway serves Orca's app), pairing offers (a paired client cannot create them), and everything outside the MVP.

### The terminal side, as R-2.2 coded it and R-2.8 probed it

- **The handle mapping.** An `agent.list` row carries a `paneKey`, `"${tabId}:${leafId}"` — the grammar Orca's own `makePaneKey` writes (`stable-pane-id.ts`) — and a `terminal.list` row carries the same two halves beside the `handle` (`term_…`, `terminal-handle-prefix.ts`) that `terminal.send` addresses. The join is on those two fields and on nothing else: `agentIdentity` is the CLI's name (`TuiAgent | 'dsb'`), not a session id, and `orcaSessionId` is null on a terminal agent the host has not named yet, which no command can address by id — Dorsal's pending. Proven live on 2026-12-20 on this machine's three terminal agents, each joining its pane.
- **The transcript.** `agent.read {id, limit}` (default 20, maximum 100) answers `{orcaSessionId, kind, agent, source, state?, entries, limited}`. An entry is a `message {role, text, tools?}`, a `tool {name, state?}`, an `approval` or a `question` `{text, pending}`, or an `error {text}`; each may say `shortened`, its text cut to fit one reply. No entry carries an id or a timestamp, `state` is absent more often than present and is never "done" when it is absent, and a message can carry empty text with its tools — all three seen live. No subscription carries a terminal transcript (`agentSession.subscribeStatus` stays silent for terminal agents), so Dorsal re-reads when the agent's own row moves.
- **The writes.** `terminal.send {terminal, text?, enter?, interrupt?, client}` answers `{send: {handle, accepted, bytesWritten, prompt?, refusedReason?}, mutation?: {requestId, replayed}, warnings?}`, proven live on 2026-12-20. Its params carry no mutation envelope, unlike the chat writes (section 4); the result's `mutation` and `warnings` are host-side fields beside `send`, and Dorsal reads neither — the interrupt's answer carries neither. The `prompt` block is the delivery the sources define (`provider`, `observation`, `stages`, `submit`). A send to a terminal whose PTY is gone is **not** a refusal inside an ok result but an RPC error, `terminal_not_writable` carrying `effectsApplied: false`; the `refusedReason` the sources allow (`no-agent`, `permission`, `approval-unseen`) was never seen. `inputSequence` is optional and Dorsal opens no strict input session. The interrupt is one byte (`bytesWritten: 1`, no `prompt` block) and leaves the PTY alive. A restart is `agent.launch` with a `target {kind: "existing", worktree}` and no prompt; it answers `{outcome: {kind, handle, paneKey}, worktreeId, receipt, operationId}` and **starts a second agent in the workspace** rather than bringing the stopped one back.
- **The error and stopped states.** `exitCause` comes in four kinds (`terminal-exit-cause.ts`): `operator_close` and `signaled` deliberate, `exited {exitCode}`, and `unknown {reason}` whose own rule is never to narrow it by guessing. **The host answers it, and only on `terminal.show`** — `exited {exitCode: 7}` after a real non-zero exit and `operator_close` after a `terminal.close`, both proven live on 2026-12-20. `terminal.list` never carries one: a terminal that exited either leaves the listing or stays as a causeless row reading `verdict: "exited"`, `connected: false`, `writable: false`, `ptyId: null` — while `terminal.show` on the same dead handle reads `unverifiable`, and the two methods disagree on a dead terminal's verdict, so no state is read from one alone. The orphan `terminal.show` keeps the cause, but its `tabId` and `leafId` become `pty:<ptyId>`, so no `paneKey` joins it — and the agent leaves `agent.list` the moment its terminal dies. The two states Dorsal derives from a joined pane therefore never fire on a real host; what the fold can read is the verdict of a listed row and nothing more.

### The model catalog, as R-2.3 read it

- **The union** (`src/shared/agent-session/agent-session-model-catalog-wire.ts`): `{listingInProgress?, waitExpired?, unavailable?} & ({origin: "unknown"} | {origin: "live-session" | "probe", models: AgentSessionModelOption[], fastModeSupport?, fetchedAt, listingNamesConfiguredModel?, defaultHoldsInEveryWorkspace?, modelsDifferByWorkspace?})`. A model row carries `id`, `label`, `isDefault` and `efforts` (empty for opencode's rows, with `effortsKnown: false`), and may carry `description`, `resolvedModel`, `defaultEffort`, `declaredDefaultEffort`, `chatEfforts`, `supportsFastMode`, `supportsAutoMode`, `serviceTiers` and `levelVariants`. `unavailable` is `{reason: "notSignedIn", account?} | {reason: "cliMissing"} | {reason: "agentCommandNotRunnable"}`.
- **The settled branch, probed live 2026-12-20** (Orca 1.4.314, this machine's runtime): `origin: "probe"`, 16 models for claude, 11 for opencode, every row with its `id`, `label` and `efforts`. The `unknown`, `unavailable`, `listingInProgress` and `waitExpired` branches were never seen live; Dorsal reads them as no models and logs what the host answered (`describeCatalog`).
- **The params dance** (`structured-agent-session-params.ts`): Dorsal sends the minimum `{agent}`, and one waiting read `{agent, waitForListing: true}` only when the host answered `listingInProgress: true` — the params are strict and older hosts refuse unknown keys, and the host that reports a listing running is the one that knows the key. `savedOnly` and `relist` are gated on `agent-session.model-catalog.saved-only.v1` and `.relist.v1`, which Dorsal does not declare and does not send.
- **The budgets.** The host's picker wait is 30 s (`AGENT_MODEL_CATALOG_PICKER_WAIT_MS`); Dorsal's call timeout is 20 s (`RemoteConnection.CALL_TIMEOUT_MS`), so a waiting read on a cold host can time out — the listing keeps running host-side and the next read settles it, the timeout keeping the provisional rows the first read parsed, logged.
- **The gates.** The audience gate (`requireStructuredAgentAudience`) admits every agent `agentSession.agents` lists: Dorsal declares the structured capability, and `pi` — the only agent a capable-client filter would drop — is already out of the listing. The coherent scope needs the capability of section 5.
- **What Dorsal does with it.** `installedAgents` emits the types at once and the models after each agent's catalog is read, the reads running in parallel; a refusal, a timeout or an empty answer leaves that agent's models empty, logged, and the launch runs on the host's default — no free entry (the user's word, R-2.3). The chips show the label and carry the id, which is what `sessionOptions.model` takes.

### The git side, as R-2.5 probed it

- **The status.** `git.status {worktree, includeLineStats}` answers `{entries, conflictOperation, …}`: one entry per file and staging area — `{path, status, area, oldPath?, indexOid?, added?, removed?}` — `status` reading `modified | added | deleted | renamed | untracked | copied` and `area` reading `staged | unstaged | untracked`. `added`/`removed` are the line counts of that area, undefined for a binary file or an unavailable count, and an untracked entry carries `added` alone. A clean tree carries `head`, `branch` and `upstreamStatus` beside empty entries; a host that could not read git answers `readError`, and its empty entries are then not a clean tree. Probed live on 2026-12-20 (Orca 1.4.314, this machine's runtime): modified/unstaged and untracked/untracked entries with their counts, a `readError` on a worktree that is not a git repository, and `head`/`branch`/`upstreamStatus` on a clean tree. The staged, deleted, renamed and copied rows were not on that host; the parser reads them by the sources at `092d7bf2`.
- **The diff.** `git.diff {worktree, filePath, staged, oldPath?}` answers no patch: `{kind: "text", originalContent, modifiedContent, originalIsBinary: false, modifiedIsBinary: false}` or `{kind: "binary", isImage?, mimeType?, …}`, and an untracked file answers an empty `originalContent`. A diff past the connection budget is an RPC error `diff_too_large` for a remote caller, not a result. Dorsal builds its patch from the two contents — `buildPatch` in the domain, an LCS diff of the official mobile client's preview, a coarse rewrite standing in past its cell cap — and contains a per-file failure: one unreadable file leaves that file without a patch, logged, and the list stands. The binary kind, the too-large error and the staged rows were not seen live; the parser reads them by the sources, and a refused diff is contained.

## 8. What the spike confirmed, and what stays open

Confirmed against the live host on 2026-12-19 (Orca 1.4.313, the journal of that day has the run):

- The handshake, the transcript and both frame layouts in Kotlin: the host selects aes-256-gcm when both ciphers are offered; a sealed text frame travels as base64 in a WebSocket text message, a binary-kind frame as a raw binary message (`mobile-e2ee-v2-desktop-session.ts`, `openText`/`sealText`).
- The token auth, the `e2ee_authenticated` hash check, `status.get`, `runtime.clientCapabilities.update`, `repo.list`, `worktree.list`, `agent.list`, `agent.show` and `agent.read` on a terminal agent.
- The token exchange, the device-key registration and the fork it creates; a second connection authenticated by the device key lists again.
- The result shapes of the four listings, recorded as the integration fixture (section 7).
- The R-1.5 probe of 2026-12-19 (`FleetSubscriptionProbeTest`, guarded by `DORSAL_SPIKE=1`): the capability gates of section 5; `agentSession.subscribeStatus` answers a snapshot of the structured sessions and then streams their status events, and stays silent for terminal agents; `session.tabs.subscribeAll` answers a census of the session tabs per worktree and streams an `updated` frame for every change, the fleet's state changes for chat and terminal alike; `agent.launch` answers `{outcome, worktreeId, receipt}` and applies the host's default surface when the request pins none.

Since that probe the terminal side was probed live twice: R-2.2 read the handle mapping and the transcript, and R-2.8 called the writes (section 7). The credential side was probed once more, by R-2.4 on 2026-12-20 (Orca 1.4.314, this machine's runtime): Dorsal's own client paired by token, registered its device key on that connection — the host's registry then carrying a `Dorsal (Mobile)` row forked from the pairing — and signed in with that key on the next connection, the pairing revoked at the end so no row of the probe stands. The git side was probed once more, by R-2.5 on 2026-12-20 (section 7). The R-1.5 client is driven in CI by hand-written fixtures and by the recorded git exchanges, and the marks below say which shapes wait for a device.

Still open, each with the subject that reaches it:

- The live shapes of the R-1.5 writes other than the git pair — the clone parent, the launch receipt, the restart methods, and the git write params (`git.discard`, `git.stage`, `git.commit`, `git.push`, `github.mergePR`) — and of the mutation fingerprint: hand-written from the sources at `092d7bf2` (the pinned `b57af16` is absent from the shallow clone, so the shapes may have drifted); the device run confirms them.
- The live shapes of `git.status` and `git.diff`: settled by R-2.5 (section 7) — probed live on 2026-12-20, recorded in the fixture, and parsed into the counters and the patch the Changes screen shows. What stays: the call from Dorsal's own client end to end (the device run), and the staged, deleted, renamed and copied entries and the binary and too-large arms, which that host never answered.
- The QR scan on a real camera and the Keystore sealing of the device token: the JVM cannot reach either; the device run verifies them.
- The device-key registration in Dorsal: settled by R-2.4 (sections 2 and 3.4) — the client registers its key on the token connection and signs in with it from the next on, proven live on 2026-12-20 on this machine's Orca 1.4.314. The ticket exchange is not sent and stays unimplemented: it retires the scanned link only at a sign-in with the new token, which a key-authenticated client never makes.
- The model catalog union: settled by R-2.3 (section 7) — the shape probed live on 2026-12-20, parsed into the models the launch offers. What stays is the call from Dorsal's own client: the device run confirms it, like the R-1.5 writes.
- How a terminal agent's error and stopped states show: settled by the R-2.8 probe of 2026-12-20 (section 7) — the host answers `exitCause` on `terminal.show` alone, an orphan's `paneKey` joins nothing, and the agent leaves `agent.list` when its terminal dies, so the two derived states never fire. What a client should do with that — hold the handle and read the cause, or let the agent leave the fleet — stays open.
- The RPC `worktree.rm` selector refuses the workspace-suffixed id the launch names (`selector_not_found`), while the CLI removes the entry by it — the two selector forms differ, R-2 reaches the terminal side.
- The `terminal.send` write from Dorsal's own client: the call is proven live (section 7, the R-2.8 probe of 2026-12-20), but from this machine's Orca CLI and not from Dorsal — its params carry `client: {id, type: "mobile"}`, which the mobile allowlist and the input floor gate. The branch build went on a phone that cannot reach the runtime (its firewall answers ICMP and aborts TCP 6768, and the instance had never connected); the user accepted the gap on 2026-12-20, and it waits for a reachable instance.
- The pairing URL advertised a tailnet endpoint (`ws://100.64.0.5:6768`) that worked from the same machine; whether a phone on another network pairs the same way stays for the device run that R-1.6 joins — the "R-1.8" this line once named is the import guard, a different subject.
