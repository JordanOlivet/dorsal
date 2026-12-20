# ADR-010 — Dorsal authenticates by its registered device key, and does not exchange the pairing ticket

- **Date**: 2026-12-20
- **Status**: active
- **Subject**: R-2.4 (`docs/journal/2026-12-20-R-2.4.md`)

## Context

A device pairs with the pairing token its QR code carries. Orca's remote runtime lets a paired client move off that token two ways: `pairing.exchangeTicket` swaps it for a token the client mints, and `pairing.registerDeviceKey` registers an Ed25519 device key the client authenticates with from the next connection on. Orca publishes no specification; the reference is its source (ADR-003).

Three facts the sources at `092d7bf2` carry, the first two proven live at R-1.7 on 2026-12-19:

- The registration **forks a key-only device row** and names it in its answer; the token row keeps no key, so a reconnect presents the fork's id with a proof of purpose `auth` over the new transcript (`runtime-rpc-device-key-registration.ts`).
- The host retires the scanned pairing link **at the first sign-in with the replacement token** (`device-registry.ts`, `retirePairingToken`). A client that authenticates by its device key never signs in with an exchanged one, so an exchange made beside a registration retires nothing.
- Orca's own mobile client prefers the registration and keeps the exchange as the older-host fallback (`mobile/src/pairing/mobile-device-key-registration.ts`, `finalizeMobilePairingCredential`).

## Decision

Dorsal registers its device key on the connection that signed in with the pairing token, and only where the host advertises `pairing.device-key.v1`; from the next connection on it authenticates by that key and the fork's id. **The ticket exchange is not implemented.** The pairing token stays in the vault as the recovery path: a key the host refuses is dropped from it so the token stands, and a device the host revoked or never admitted ends the instance.

## Consequences

- The scanned link keeps working until the user revokes the device in Orca. That is Orca's own client's trade, and the revoke takes the token row and its fork together — proven live at R-1.7 and again at R-2.4, whose probe's rows left the registry with it.
- A host without `pairing.device-key.v1` leaves Dorsal on its token, which is what it does today. Dorsal supports the protocol versions it was tested against, and the host recorded on 2026-12-19 advertises the capability.
- The device key's sealing under the Keystore is unverified on the JVM and waits for the device run, as the pairing token's does.
- A re-pairing of an instance that already holds a key costs one refused connection, which the fallback heals; R-2.14 settles it.
- The rejected auth is read, not retried: `data/remote/AuthRejection.kt` carries the rule table, and a code Dorsal has not seen is read by the credential that carried it, never narrowed by guessing.
