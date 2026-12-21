package io.lakio.dorsal.domain

import java.net.URI

// The endpoint format Dorsal dials (docs/PROTOCOL.md): a `ws://` or `wss://` URI with a host. The
// settings' endpoint edit validates what the user types with this, at its boundary; an address that
// will not parse is refused with its reason, never stored.

/** Whether [endpoint] is an address Dorsal can dial: a `ws://` or `wss://` URI with a host. */
fun isValidEndpoint(endpoint: String): Boolean {
    val uri = runCatching { URI(endpoint) }.getOrNull() ?: return false
    return (uri.scheme == "ws" || uri.scheme == "wss") && !uri.host.isNullOrBlank()
}
