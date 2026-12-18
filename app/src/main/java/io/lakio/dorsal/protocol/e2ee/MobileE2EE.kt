package io.lakio.dorsal.protocol.e2ee

import java.io.ByteArrayOutputStream

// The E2EE v2 handshake contract as Dorsal speaks it, ported from Orca's
// mobile-e2ee-v2-contract.ts at b57af16 (docs/PROTOCOL.md section 3.2). The transcript feeds the
// key schedule and the auth proof: one byte of difference breaks the handshake, so the encoding is
// pinned byte for byte by the Orca vector in the tests.

const val E2EE_TRANSCRIPT_DOMAIN = "orca-mobile-e2ee/v2/transcript"
const val E2EE_VERSION = 2

private const val MOBILE_TO_DESKTOP = "mobile-to-desktop"
private const val DESKTOP_TO_MOBILE = "desktop-to-mobile"

data class E2EEContext(
    val protocol: String,
    val initiator: String,
    val responder: String,
    val transport: String,
    val relayHostId: String? = null
)

data class E2EEHelloCapabilities(
    val framing: List<Int>,
    val payloadKinds: List<String>,
    val ciphers: List<String>? = null
)

data class E2EESelection(
    val framing: Int,
    val payloadKinds: List<String>,
    val cipher: String? = null
)

data class E2EEHello(
    val clientPublicKeyB64: String,
    val clientNonceB64: String,
    val capabilities: E2EEHelloCapabilities,
    val context: E2EEContext
)

data class E2EEReady(
    val desktopPublicKeyB64: String,
    val clientNonceB64: String,
    val desktopNonceB64: String,
    val selection: E2EESelection,
    val context: E2EEContext
)

// The validated hello and ready with their decoded bytes, as Orca's MobileE2EEV2Handshake carries
// them: the transcript and the key schedule work on raw bytes, never on the base64 text.
data class E2EEHandshake(
    val hello: E2EEHello,
    val ready: E2EEReady,
    val clientPublicKey: ByteArray,
    val desktopPublicKey: ByteArray,
    val clientNonce: ByteArray,
    val desktopNonce: ByteArray
)

// Ported field for field from encodeMobileE2EEV2Transcript: each field is the UTF-8 name length,
// the name, the value length, the value, all lengths big-endian uint32; the cipher fields appear
// only when offered in the hello or selected in the ready.
fun encodeTranscript(handshake: E2EEHandshake): ByteArray {
    val fields = mutableListOf<Pair<String, ByteArray>>()
    fields += "domain" to utf8(E2EE_TRANSCRIPT_DOMAIN)
    fields += "$MOBILE_TO_DESKTOP.type" to utf8("e2ee_hello")
    fields += "$MOBILE_TO_DESKTOP.version" to uint32(E2EE_VERSION)
    fields += "$MOBILE_TO_DESKTOP.client-public-key" to handshake.clientPublicKey
    fields += "$MOBILE_TO_DESKTOP.client-nonce" to handshake.clientNonce
    fields += "$MOBILE_TO_DESKTOP.capabilities.framing" to numberList(handshake.hello.capabilities.framing)
    fields += "$MOBILE_TO_DESKTOP.capabilities.payload-kinds" to stringList(handshake.hello.capabilities.payloadKinds)
    handshake.hello.capabilities.ciphers?.let { ciphers ->
        fields += "$MOBILE_TO_DESKTOP.capabilities.ciphers" to stringList(ciphers)
    }
    fields += contextFields(MOBILE_TO_DESKTOP, handshake.hello.context)
    fields += "$DESKTOP_TO_MOBILE.type" to utf8("e2ee_ready")
    fields += "$DESKTOP_TO_MOBILE.version" to uint32(E2EE_VERSION)
    fields += "$DESKTOP_TO_MOBILE.desktop-public-key" to handshake.desktopPublicKey
    fields += "$DESKTOP_TO_MOBILE.client-nonce-echo" to handshake.clientNonce
    fields += "$DESKTOP_TO_MOBILE.desktop-nonce" to handshake.desktopNonce
    fields += "$DESKTOP_TO_MOBILE.selection.framing" to uint32(handshake.ready.selection.framing)
    fields += "$DESKTOP_TO_MOBILE.selection.payload-kinds" to stringList(handshake.ready.selection.payloadKinds)
    handshake.ready.selection.cipher?.let { cipher ->
        fields += "$DESKTOP_TO_MOBILE.selection.cipher" to utf8(cipher)
    }
    fields += contextFields(DESKTOP_TO_MOBILE, handshake.ready.context)

    val out = ByteArrayOutputStream()
    for ((name, value) in fields) {
        val nameBytes = utf8(name)
        out.write(uint32(nameBytes.size))
        out.write(nameBytes)
        out.write(uint32(value.size))
        out.write(value)
    }
    return out.toByteArray()
}

private fun contextFields(prefix: String, context: E2EEContext): List<Pair<String, ByteArray>> = listOf(
    "$prefix.context.protocol" to utf8(context.protocol),
    "$prefix.context.initiator" to utf8(context.initiator),
    "$prefix.context.responder" to utf8(context.responder),
    "$prefix.context.transport" to utf8(context.transport),
    "$prefix.context.relay-host-id" to utf8(context.relayHostId ?: "")
)

private fun utf8(value: String): ByteArray = value.toByteArray(Charsets.UTF_8)

private fun uint32(value: Int): ByteArray = byteArrayOf(
    (value ushr 24).toByte(),
    (value ushr 16).toByte(),
    (value ushr 8).toByte(),
    value.toByte()
)

// A number list is the count then each value; a string list the count then each item's length and
// bytes, both per encodeNumberList and encodeStringList of the contract.
private fun numberList(values: List<Int>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(uint32(values.size))
    values.forEach { out.write(uint32(it)) }
    return out.toByteArray()
}

private fun stringList(values: List<String>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(uint32(values.size))
    values.forEach {
        val item = utf8(it)
        out.write(uint32(item.size))
        out.write(item)
    }
    return out.toByteArray()
}
