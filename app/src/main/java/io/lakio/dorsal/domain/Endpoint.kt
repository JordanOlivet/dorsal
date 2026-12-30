package io.lakio.dorsal.domain

import java.net.URI

// The endpoint format Dorsal dials (docs/PROTOCOL.md): a `ws://` or `wss://` URI with a host. The
// settings' endpoint edit and the pairing offer validate with this, each at its boundary; an address
// that will not parse is refused, never stored.
//
// The user judges a pairing link by the host it shows, so an address that can pass for another is
// refused too: user info puts a familiar host before the real one (`ws://192.168.1.5@evil.example`),
// a very long address pushes the real host out of sight, and accents or direction marks can draw over
// it.
private const val MAX_ENDPOINT_LENGTH = 300

/** Whether [endpoint] is an address Dorsal can dial and show: a `ws://` or `wss://` URI with a
 * host, no user info, ASCII only and a length a dialog can hold. */
fun isValidEndpoint(endpoint: String): Boolean {
    if (endpoint.length > MAX_ENDPOINT_LENGTH || endpoint.any { it.code > 0x7F }) return false
    val uri = runCatching { URI(endpoint) }.getOrNull() ?: return false
    return (uri.scheme == "ws" || uri.scheme == "wss") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
}
