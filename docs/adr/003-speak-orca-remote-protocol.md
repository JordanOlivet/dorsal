# 003 — Dorsal speaks Orca's own remote protocol, paired by QR code

Date: 2026-12-18
Status: active

## Context

The mission (`docs/prompt-orca-android.md`, §3) asks for an abstract access interface, a demo implementation, and a network implementation: Orca's real API if one exists, otherwise a protocol of our own served by a reference bridge. The prior attempt of the same mission (`../orca-android`) found no API, invented a REST+SSE protocol and shipped a bridge that only simulated data: the app drove nothing real.

The research of R-1.1 (`docs/journal/2026-12-18-R-1.1.md`) found that Orca has a real remote protocol: its official mobile app (`mobile/` in `stablyai/orca`, MIT) pairs with the runtime by a QR code and speaks a JSON RPC over a WebSocket on port 6768, end-to-end encrypted (X25519, HKDF-SHA256, XSalsa20-Poly1305 or AES-256-GCM). It has no published specification, about 380 methods are open to mobile clients (counted in the allowlist files), and Orca releases almost daily; the protocol carries a version (3, minimum 2) and negotiated capabilities, with a stated policy of additive changes. Orca's relay and push gateway are tied to Orca's cloud and Orca's own app.

## Decision

- Dorsal speaks Orca's remote protocol directly, as Orca's mobile app does: pairing by the `orca://pair` QR code or link, the E2EE v2 handshake implemented in Kotlin, the JSON RPC, on a LAN or a tailnet. It uses only the methods its features need; `docs/PROTOCOL.md` lists them with their sources.
- Access goes through the `OrcaClient` interface, with a demo implementation (the default at first launch) and the remote one, switched in the settings.
- Dorsal supports the protocol versions it was tested against and refuses the others with a clear message; unknown fields and events are ignored.
- No relay, no push through Orca's gateway: LAN or tailnet, local notifications.
- The risk is retired first: a protocol spike (R-1.7), right after the Gradle skeleton, pairs a JVM client with a live Orca and passes the handshake. If it fails, the next step is discussed with the user; the alternative below is not taken by default.

## Alternatives considered

- **A protocol of our own, served by a bridge that drives Orca through its CLI** (`orca … --json`): simpler for the app, but one more process to install, secure and keep in step with the CLI, polling instead of streaming; the user judged it possibly harder to maintain than the real protocol. Kept as a subject to discuss if the spike fails.
- **A protocol of our own with a simulated bridge** (the prior attempt): rejected, the app would drive nothing real.
- **Orca's relay for access from anywhere**: rejected for now, it needs an Orca Cloud account and Orca's servers; Tailscale covers the case.

## Consequences

- No `bridge/` folder: the mission asks for one only when no real Orca API is used.
- Dorsal follows Orca's releases: the recorded exchanges of the integration tests are replayed at each Orca upgrade the user takes, and `docs/PROTOCOL.md` names the Orca commit its facts come from.
- The crypto is reimplemented and tested against the vectors of Orca's sources, then against a live Orca.
- Dorsal is an independent client; it never uses the name "Orca Mobile", which is the official app's.
