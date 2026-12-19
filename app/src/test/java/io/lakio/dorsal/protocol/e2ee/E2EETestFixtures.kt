package io.lakio.dorsal.protocol.e2ee

import java.util.Base64

// Orca's fixture (mobile-e2ee-v2-fixtures.ts at b57af16): repeated-byte keys, the relay context
// with its host id, no ciphers offered. The base64 fields mirror the raw bytes of the handshake.
internal val fixtureRelayContextWire = E2EEContextWire(
    protocol = "orca-mobile-e2ee",
    initiator = "mobile",
    responder = "desktop",
    transport = "relay",
    relayHostId = "AbCdEf0123_-xyZ9"
)

internal fun repeatedByte(value: Int): ByteArray = ByteArray(32) { value.toByte() }

internal fun e2EEFixtureHandshake(context: E2EEContextWire = fixtureRelayContextWire): E2EEHandshake {
    val clientPublicKey = repeatedByte(1)
    val clientNonce = repeatedByte(2)
    val desktopPublicKey = repeatedByte(3)
    val desktopNonce = repeatedByte(4)
    val encoder = Base64.getEncoder()
    return E2EEHandshake(
        hello = E2EEHelloWire(
            type = "e2ee_hello",
            v = 2,
            clientPublicKeyB64 = encoder.encodeToString(clientPublicKey),
            clientNonceB64 = encoder.encodeToString(clientNonce),
            capabilities = E2EECapabilitiesWire(
                framing = listOf(2),
                payloadKinds = listOf("text", "binary")
            ),
            context = context
        ),
        ready = E2EEReadyWire(
            type = "e2ee_ready",
            v = 2,
            desktopPublicKeyB64 = encoder.encodeToString(desktopPublicKey),
            clientNonceB64 = encoder.encodeToString(clientNonce),
            desktopNonceB64 = encoder.encodeToString(desktopNonce),
            selection = E2EESelectionWire(
                framing = 2,
                payloadKinds = listOf("text", "binary")
            ),
            context = context
        ),
        clientPublicKey = clientPublicKey,
        desktopPublicKey = desktopPublicKey,
        clientNonce = clientNonce,
        desktopNonce = desktopNonce
    )
}
