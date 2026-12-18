# Dorsal — the Orca remote protocol, as Dorsal speaks it

Dorsal does not define a protocol: it speaks Orca's own remote runtime protocol, the one Orca's official mobile app, its CLI and its remote clients speak (ADR-003). Orca publishes no specification; the reference is Orca's source code (MIT). This file records the part Dorsal uses, with the source of each fact, so the client can be checked when Orca changes.

- **Sources read**: `stablyai/orca` at commit `b57af16` (2026-12-18), paths below relative to its root. The live runtime probed: Orca 1.4.313 on Windows.
- **Confidence**: the facts marked *(to confirm, R-1.7)* were read in the sources but not yet exercised by a client of ours; the protocol spike confirms them against a live Orca, then this file loses the mark.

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
- After the first connection, current clients replace the pairing token: they exchange it for a token of their own (`pairing.exchangeTicket`, `ticket-exchange-contract.ts`) and register an Ed25519 device key (`pairing.registerDeviceKey`, `device-key-registration-contract.ts`); later connections authenticate with that key. Dorsal follows the same path *(to confirm, R-1.7)*.
- Dorsal stores, per instance: the endpoint, the pinned host public key, the device id, and the credential (token or device key) encrypted under a Keystore key (`docs/ARCHITECTURE.md`).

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

Every frame after the ready is sealed. Each direction keeps its own 64-bit counter, from 0, incremented per frame; the receiver expects the exact next value. Direction byte: 0 mobile-to-desktop, 1 desktop-to-mobile. Payload kind byte: 0 text (JSON), 1 binary.

- **Header** (42 bytes): session id (32) ‖ direction (1) ‖ payload kind (1) ‖ counter (8, big-endian).
- **XSalsa20-Poly1305**: the nonce (24 bytes) is derived, never random: session id bytes 0–11 ‖ frame version `2` ‖ direction ‖ payload kind ‖ `0` ‖ counter (8, big-endian). The frame is `nonce ‖ secretbox(header ‖ payload)`, the secretbox being NaCl's (16-byte MAC first, then the ciphertext). The receiver rebuilds the nonce, rejects a frame whose nonce differs, opens it and checks the header.
- **AES-256-GCM**: the IV (12 bytes) is derived: session id byte 0 ‖ byte 1 ‖ frame version `2` ‖ `(direction << 1) | payload kind` ‖ counter (8, big-endian). The header is not encrypted: it is the associated data. The frame is `IV ‖ tag (16) ‖ ciphertext` — the tag **before** the ciphertext, the reverse of what Java's `Cipher` produces, so it is moved on seal and on open.

### 3.4 Authentication

The first sealed frame (counter 0) is the auth, one of:

- `{"type":"e2ee_auth","v":2,"transcriptHashB64":"…","deviceToken":"…"}` with the pairing token or the client's own token;
- `{"type":"e2ee_auth","v":2,"transcriptHashB64":"…","deviceId":"…","deviceProofB64":"…"}` with a registered device key: an Ed25519 signature of `"orca-device-proof/v1\0auth\0" ‖ transcriptHash`.

An optional `clientCapabilities` list can ride on the auth; hosts older than that field answer `bad_auth`, so Dorsal declares its capabilities after the auth instead (section 5). The host answers `{"type":"e2ee_authenticated","v":2,"transcriptHashB64":"…"}`; the client checks the hash equals its own, or aborts. A rejection closes the socket. RPC traffic follows; the official client pipelines its first requests right behind the auth.

A legacy v1 scheme (NaCl box with a nonce prefix, a bare `e2ee_authenticated`) exists for old clients; Dorsal speaks v2 only.

## 4. RPC envelope

Sources: `mobile/src/transport/rpc/rpc-wire-types.ts`, `src/shared/remote-runtime/rpc/rpc-response-shape.ts`; the parameter schemas in `src/shared/rpc-contract/` (`rpc-params-catalog.generated.ts`).

- Request: `{"id":"<unique>","method":"<name>","params":{…}}`.
- Response: `{"id":…,"ok":true,"result":…}` or `{"id":…,"ok":false,"error":{"code":"<snake_case>","message":…,"data":…}}`; error codes such as `method_not_found`, `invalid_params`.
- Subscription: a request whose responses carry `"streaming":true` and reuse the request id, until the matching unsubscribe method (for example `agentSession.unsubscribe`).
- The local CLI speaks the same envelope: `orca agent list --json` answers `{"id":…,"ok":true,"result":{"agents":[…]}}` (probed, Orca 1.4.313).

## 5. Versions and capabilities

- `status.get` returns the host's protocol version and capabilities. At `b57af16`: `RUNTIME_PROTOCOL_VERSION = 3`, the minimum client version 2, the minimum server version 2 (`src/shared/remote-runtime/protocol/protocol-version.ts`).
- Orca's stated policy, in that file: the version is bumped for a removed method, a newly required parameter, a changed field meaning, framing or auth; optional fields, new methods and ignorable events are additive. Peers never need equal app versions.
- About a hundred named capabilities are negotiated (`RUNTIME_CAPABILITIES`, `NATIVE_REMOTE_RUNTIME_CLIENT_CAPABILITIES`). The host's come back from `status.get`; the client declares its own with `runtime.clientCapabilities.update` after the auth, as Orca's app does (`mobile/src/transport/connection/mobile-runtime-capability-negotiation.ts`). Dorsal declares only the capabilities it honours, and checks the ones its features need.
- Dorsal's rule: it supports the protocol versions it was tested against (3 at the start). A host outside that range gets a clear "unsupported Orca version" screen, never a half-working app. Unknown fields are ignored; unknown events are logged and skipped.

## 6. Streaming

- One socket per instance carries every request and subscription.
- Terminal output travels in binary frames with an opcode protocol (output, snapshot, resize, ack, input-ack, set-output-paused…), with credit-based backpressure (`terminal.ackOutput`) (`src/shared/terminal/stream/terminal-stream-protocol.ts`). Dorsal's MVP does not subscribe to raw terminal output (no terminal emulator); it reads transcripts.
- On reconnect the handshake and the auth run again, then the client replays its subscriptions (`mobile/terminal-output-streaming-findings.md`). Orca's app backs off from 500 ms to 60 s, then trickles (`rpc-client-reconnect-schedule.ts`); Dorsal does the same.

## 7. The methods Dorsal uses

All are in Orca's mobile allowlist (`src/main/runtime/rpc/server/runtime-rpc-mobile-*.ts`). Parameters and results follow the schemas of `src/shared/rpc-contract/`; each method's exact shape is pinned by a recorded exchange in the tests when the client implements it (R-1.7, R-1.5).

| Feature | Methods |
|---------|---------|
| Connect | `status.get`, `runtime.clientCapabilities.update`, `pairing.exchangeTicket`, `pairing.registerDeviceKey` |
| Projects | `repo.list`, `repo.add` (a folder on the host), `repo.clone` (a GitHub URL), `repo.update` (rename, base ref, hide), `repo.searchRefs` (base branches); removing a repo (`repo.rm`) is not open to mobile clients |
| Worktrees | `worktree.list`, `worktree.show`, `worktree.create`, `worktree.rm` |
| Agents | `agent.list` (chat and terminal agents with their state), `agent.show`, `agent.read` (a terminal agent's transcript or a chat's history), `agent.launch` (chat or terminal surface), `agentSession.agents` and `agentSession.modelCatalog` (agent types and models for the launch screen) |
| Live state | `agentSession.subscribeStatus`, `session.tabs.subscribeAll` *(which one carries the fleet's state changes: to confirm, R-1.7)* |
| Chat conversation | `agentSession.subscribe` / `agentSession.unsubscribe` (snapshot, batch and reset events of journal items: message, tool-call, diff, approval, question), `agentSession.history`, `agentSession.send`, `agentSession.cancel`, `agentSession.respondToApproval` (options with intents allow_once, allow_always, reject_once, reject_always), `agentSession.respondToQuestion`; restart a stopped chat with `agentSession.continueInterrupted` or `agentSession.restartContinue` *(which applies when: to confirm, R-1.5)* |
| Terminal agent | `terminal.send` (text, `enter`, or `interrupt`, addressed by the terminal handle `agent.show` gives), `terminal.read` (bounded recent output, for the prompt an agent is blocked on); restart a stopped terminal agent by `agent.launch` in its worktree |
| Changes | `git.status`, `git.diff`, `git.discard`, `git.stage`, `git.commit`, `git.push`, `github.prForBranch`, `github.mergePR` |

What Dorsal never calls: the relay methods, push registration (`notifications.registerPush`: Orca's push gateway serves Orca's app), pairing offers (a paired client cannot create them), and everything outside the MVP.

## 8. Open points for the spike (R-1.7)

- The handshake, the transcript and both frame layouts in Kotlin, checked against `mobile-e2ee-v2-fixtures.ts`, then against a live Orca.
- The token exchange and device-key registration after the first auth.
- Which subscription carries the fleet's state changes, and how a terminal agent's error and stopped states show.
- The mapping from an agent's session id to its terminal handle (`agent.show`), for `terminal.send`.
- The result shapes of `repo.list`, `worktree.list`, `agent.list`, `agent.read` over the socket, recorded as the first exchanges of the integration tests.
