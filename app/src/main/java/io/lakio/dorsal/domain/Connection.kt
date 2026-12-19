package io.lakio.dorsal.domain

// The connection state the screens show (docs/SPEC.md "Streaming": reconnection is automatic with
// backoff and the screens show the connection state). The demo is always connected; the remote one
// moves through the backoff and stops at FAILED on a rejection no retry would fix.
enum class ConnectionState { CONNECTING, CONNECTED, RECONNECTING, FAILED }

/** Where a client stands with its host, and why it is not connected when it is not. */
data class Connection(val state: ConnectionState, val reason: String? = null)
