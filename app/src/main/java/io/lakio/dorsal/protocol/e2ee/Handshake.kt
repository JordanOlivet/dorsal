package io.lakio.dorsal.protocol.e2ee

import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

// The handshake wire and its validation, ported from mobile-e2ee-v2-contract.ts at b57af16
// (docs/PROTOCOL.md sections 3.1 and 3.4): the client checks the host key against the pinned one,
// the echoed nonce, the selection and the context, and rejects anything else. The handshake
// messages are parsed strictly — an unknown field is protocol drift, not a field to ignore — while
// the RPC responses are lenient (docs/PROTOCOL.md section 5).

@Serializable
data class E2EEHelloWire(
    val type: String,
    val v: Int,
    val clientPublicKeyB64: String,
    val clientNonceB64: String,
    val capabilities: E2EECapabilitiesWire,
    val context: E2EEContextWire
)

@Serializable
data class E2EECapabilitiesWire(
    val framing: List<Int>,
    val payloadKinds: List<String>,
    val ciphers: List<String>? = null
)

@Serializable
data class E2EEContextWire(
    val protocol: String,
    val initiator: String,
    val responder: String,
    val transport: String,
    val relayHostId: String? = null
)

@Serializable
data class E2EEReadyWire(
    val type: String,
    val v: Int,
    val desktopPublicKeyB64: String,
    val clientNonceB64: String,
    val desktopNonceB64: String,
    val selection: E2EESelectionWire,
    val context: E2EEContextWire
)

@Serializable
data class E2EESelectionWire(
    val framing: Int,
    val payloadKinds: List<String>,
    val cipher: String? = null
)

@Serializable
data class E2EEAuthWire(
    val type: String,
    val v: Int,
    val transcriptHashB64: String,
    val deviceToken: String? = null,
    val deviceId: String? = null,
    val deviceProofB64: String? = null
)

@Serializable
data class E2EEAuthenticatedWire(
    val type: String,
    val v: Int,
    val transcriptHashB64: String
)

// The rejection the host seals before closing on a failed auth (docs/PROTOCOL.md section 3.4,
// mobile-e2ee-auth-validation.ts): the code says why, and the deviceId names the device when the
// rejection is about one.
@Serializable
data class E2EEErrorWire(val type: String, val error: E2EEErrorBody)

@Serializable
data class E2EEErrorBody(val code: String, val deviceId: String? = null)

private val STRICT_JSON = Json { ignoreUnknownKeys = false }
private val LENIENT_JSON = Json { ignoreUnknownKeys = true }
private val RELAY_HOST_ID_PATTERN = Regex("^[A-Za-z0-9_-]{16}$")
// `orca-device-proof/v1 \0 purpose \0 transcriptHash`: one connection, one purpose (auth or
// register), from Orca's device-key-proof.ts at b57af16.
private fun deviceProofPrefix(purpose: String): ByteArray =
    "orca-device-proof/v1\u0000$purpose\u0000".toByteArray(Charsets.UTF_8)

fun parseHello(text: String): E2EEHelloWire? =
    runCatching { STRICT_JSON.decodeFromString<E2EEHelloWire>(text) }.getOrNull()

fun parseReady(text: String): E2EEReadyWire? =
    runCatching { STRICT_JSON.decodeFromString<E2EEReadyWire>(text) }.getOrNull()

fun parseAuthenticated(text: String): E2EEAuthenticatedWire? =
    runCatching { STRICT_JSON.decodeFromString<E2EEAuthenticatedWire>(text) }.getOrNull()

// The rejection frame is read leniently, unlike the handshake messages above: a host that adds a
// field must not blind the one thing Dorsal needs from a rejection — the code that tells a
// fallback from a fatal (docs/PROTOCOL.md section 3.4).
fun parseAuthError(text: String): E2EEErrorWire? =
    runCatching { LENIENT_JSON.decodeFromString<E2EEErrorWire>(text) }
        .getOrNull()
        ?.takeIf { it.type == "e2ee_error" }

// Dorsal pairs direct: the hello declares the direct transport and both ciphers, the capabilities
// it honours (docs/PROTOCOL.md sections 3.1 and 5).
fun buildHello(clientPublicKey: ByteArray, clientNonce: ByteArray): String =
    STRICT_JSON.encodeToString(
        E2EEHelloWire(
            type = "e2ee_hello",
            v = E2EE_VERSION,
            clientPublicKeyB64 = Base64.getEncoder().encodeToString(clientPublicKey),
            clientNonceB64 = Base64.getEncoder().encodeToString(clientNonce),
            capabilities = E2EECapabilitiesWire(
                framing = listOf(2),
                payloadKinds = listOf("text", "binary"),
                ciphers = listOf("xsalsa20-poly1305", "aes-256-gcm")
            ),
            context = E2EEContextWire(
                protocol = "orca-mobile-e2ee",
                initiator = "mobile",
                responder = "desktop",
                transport = "direct"
            )
        )
    )

// Ported from validateMobileE2EEV2Handshake: the types and versions, the capabilities and the
// selection (a selected cipher must have been offered, an unoffered one rejected), the echoed
// nonce, the contexts equal and well-formed, the four base64 fields canonical, and the host key
// equal to the pinned one.
fun validateHandshake(
    hello: E2EEHelloWire,
    ready: E2EEReadyWire,
    pinnedDesktopPublicKey: ByteArray
): E2EEHandshake? {
    if (hello.type != "e2ee_hello" || hello.v != E2EE_VERSION) return null
    if (ready.type != "e2ee_ready" || ready.v != E2EE_VERSION) return null
    if (hello.capabilities.framing != listOf(2)) return null
    if (hello.capabilities.payloadKinds != listOf("text", "binary")) return null
    if (ready.selection.framing != 2) return null
    if (ready.selection.payloadKinds != listOf("text", "binary")) return null
    val offeredCiphers = hello.capabilities.ciphers
    if (offeredCiphers == null) {
        if (ready.selection.cipher != null) return null
    } else {
        val selectedCipher = ready.selection.cipher ?: return null
        if (selectedCipher !in offeredCiphers) return null
    }
    if (ready.clientNonceB64 != hello.clientNonceB64) return null
    if (!isValidContext(hello.context) || !isValidContext(ready.context)) return null
    if (!contextsEqual(hello.context, ready.context)) return null
    val clientPublicKey = canonicalBase64Bytes32(hello.clientPublicKeyB64) ?: return null
    val desktopPublicKey = canonicalBase64Bytes32(ready.desktopPublicKeyB64) ?: return null
    val clientNonce = canonicalBase64Bytes32(hello.clientNonceB64) ?: return null
    val desktopNonce = canonicalBase64Bytes32(ready.desktopNonceB64) ?: return null
    if (!desktopPublicKey.contentEquals(pinnedDesktopPublicKey)) return null
    return E2EEHandshake(
        hello = hello,
        ready = ready,
        clientPublicKey = clientPublicKey,
        desktopPublicKey = desktopPublicKey,
        clientNonce = clientNonce,
        desktopNonce = desktopNonce
    )
}

private fun isValidContext(context: E2EEContextWire): Boolean {
    if (context.protocol != "orca-mobile-e2ee") return false
    if (context.initiator != "mobile") return false
    if (context.responder != "desktop") return false
    return when (context.transport) {
        "direct" -> context.relayHostId == null
        "relay" -> context.relayHostId != null && RELAY_HOST_ID_PATTERN.matches(context.relayHostId)
        else -> false
    }
}

private fun contextsEqual(left: E2EEContextWire, right: E2EEContextWire): Boolean =
    left.protocol == right.protocol &&
        left.initiator == right.initiator &&
        left.responder == right.responder &&
        left.transport == right.transport &&
        left.relayHostId == right.relayHostId

// Canonical base64 of exactly 32 bytes: the standard alphabet, the padding, and the re-encoding
// equal to the input, as Orca's decodeCanonicalBase64Bytes checks it. Public because the pairing
// parser validates the host key it pins at its own boundary.
fun canonicalBase64Bytes32(value: String): ByteArray? {
    if (value.length != 44) return null
    val decoded = runCatching { Base64.getDecoder().decode(value) }.getOrNull() ?: return null
    if (decoded.size != 32) return null
    return if (Base64.getEncoder().encodeToString(decoded) == value) decoded else null
}

// The first sealed frame is the auth: the pairing token, or the device key with its Ed25519 proof
// over the prefix and the transcript hash (docs/PROTOCOL.md section 3.4).
fun authWithDeviceToken(transcriptHash: ByteArray, deviceToken: String): String =
    STRICT_JSON.encodeToString(
        E2EEAuthWire(
            type = "e2ee_auth",
            v = E2EE_VERSION,
            transcriptHashB64 = Base64.getEncoder().encodeToString(transcriptHash),
            deviceToken = deviceToken
        )
    )

fun authWithDeviceKey(transcriptHash: ByteArray, deviceId: String, deviceSecretKey: ByteArray): String =
    STRICT_JSON.encodeToString(
        E2EEAuthWire(
            type = "e2ee_auth",
            v = E2EE_VERSION,
            transcriptHashB64 = Base64.getEncoder().encodeToString(transcriptHash),
            deviceId = deviceId,
            deviceProofB64 = Base64.getEncoder().encodeToString(deviceProof(transcriptHash, deviceSecretKey, "auth"))
        )
    )

fun deviceProof(transcriptHash: ByteArray, deviceSecretKey: ByteArray, purpose: String): ByteArray {
    val signer = Ed25519Signer()
    signer.init(true, Ed25519PrivateKeyParameters(deviceSecretKey))
    val prefix = deviceProofPrefix(purpose)
    signer.update(prefix, 0, prefix.size)
    signer.update(transcriptHash, 0, transcriptHash.size)
    return signer.generateSignature()
}

fun verifyDeviceProof(
    transcriptHash: ByteArray,
    devicePublicKey: ByteArray,
    proof: ByteArray,
    purpose: String
): Boolean {
    val signer = Ed25519Signer()
    signer.init(false, Ed25519PublicKeyParameters(devicePublicKey))
    val prefix = deviceProofPrefix(purpose)
    signer.update(prefix, 0, prefix.size)
    signer.update(transcriptHash, 0, transcriptHash.size)
    return signer.verifySignature(proof)
}

// The host answers e2ee_authenticated with the transcript hash; the client checks it equals its own
// or aborts (docs/PROTOCOL.md section 3.4).
fun authenticatedMatches(wire: E2EEAuthenticatedWire, transcriptHash: ByteArray): Boolean {
    if (wire.type != "e2ee_authenticated" || wire.v != E2EE_VERSION) return false
    val decoded = canonicalBase64Bytes32(wire.transcriptHashB64) ?: return false
    return decoded.contentEquals(transcriptHash)
}
