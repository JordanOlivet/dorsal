# Security policy

## Reporting a vulnerability

Report it privately, through **Security → Report a vulnerability** on this repository's GitHub page. Do not open a public issue, and never paste a pairing link, a QR code or a log that holds one: a pairing link gives access to your Orca host.

Dorsal is a personal project maintained in spare time: there is no guaranteed response time. Only the latest state of `main` is supported.

A vulnerability in Orca itself goes to [its authors](https://github.com/stablyai/orca), not here.

## What Dorsal protects, and how

- **The link to the host.** Everything exchanged with Orca after the handshake is end-to-end encrypted by Orca's own protocol, against the host key pinned at the pairing (`docs/PROTOCOL.md`, section 3). The WebSocket under it is plain `ws://` on a LAN or a tailnet, which is why the app allows cleartext traffic.
- **The credentials.** The pairing token and the device key are encrypted with a key held in the Android Keystore.
- **The pairing.** An `orca://pair` link opened from outside the app, which any web page can do, pairs nothing by itself: Dorsal shows the host it leads to and asks. A code you scan or a link you paste in the app pairs at once, so check where it comes from.
- **The cached data.** The last snapshot of each instance (projects, branches, agents, last messages) and its address are stored unencrypted in the app's private storage, excluded from Android's backups. Removing an instance deletes its credentials but not its last snapshot: to erase that too, clear the app's data or uninstall it.

A paired phone can send instructions to your agents, which run commands on your computer. If you lose the phone, revoke it in Orca: Settings → Mobile, or `orca pair revoke <id>`. The link you scanned keeps working until that revocation too.

Pairing also changes the host: the first network pairing makes an Orca that listened only on its own machine listen on every network interface.

The encryption is a Kotlin reimplementation of Orca's, tested against Orca's vectors and a live host. It has had no independent security audit.
