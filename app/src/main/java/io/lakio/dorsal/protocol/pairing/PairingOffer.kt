package io.lakio.dorsal.protocol.pairing

import io.lakio.dorsal.domain.isValidEndpoint
import io.lakio.dorsal.protocol.e2ee.canonicalBase64Bytes32
import java.net.URI
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

// The pairing offer as Dorsal reads it (docs/PROTOCOL.md section 2): the QR code and the link carry
// `orca://pair?code=<base64url JSON>`, version 2. This is a boundary — the link arrives from a scan
// or a paste — so every field is validated here and a malformed offer is null, never a crash; the
// caller logs it with the context it has.
const val PAIRING_VERSION = 2

private val LENIENT_JSON = Json { ignoreUnknownKeys = true }

/** What a paired phone keeps of an offer: where to dial, what to sign in with, the host key to pin. */
data class PairCode(
    val endpoint: String,
    val deviceToken: String,
    /** The host's X25519 public key, base64: the handshake validates it (docs/PROTOCOL.md). */
    val publicKeyB64: String,
    /** The device row the token authenticated as, null when the offer carries none. */
    val pairedDeviceId: String?,
)

@Serializable
private data class PairCodeWire(
    val v: Int,
    val endpoint: String,
    val deviceToken: String,
    val publicKeyB64: String,
    val pairedDeviceId: String? = null,
)

fun parsePairingLink(link: String): PairCode? {
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    if (uri.scheme != "orca" || uri.host != "pair") return null
    val param = uri.query.orEmpty().split('&').firstOrNull { it.startsWith("code=") } ?: return null
    val encoded = param.removePrefix("code=")
    if (encoded.isEmpty()) return null
    val decoded = runCatching { Base64.getUrlDecoder().decode(encoded) }.getOrNull() ?: return null
    val wire = runCatching { LENIENT_JSON.decodeFromString<PairCodeWire>(String(decoded, Charsets.UTF_8)) }
        .getOrNull() ?: return null
    if (wire.v != PAIRING_VERSION) return null
    if (!isValidEndpoint(wire.endpoint)) return null
    if (wire.deviceToken.isBlank()) return null
    if (canonicalBase64Bytes32(wire.publicKeyB64) == null) return null
    return PairCode(wire.endpoint, wire.deviceToken, wire.publicKeyB64, wire.pairedDeviceId)
}
