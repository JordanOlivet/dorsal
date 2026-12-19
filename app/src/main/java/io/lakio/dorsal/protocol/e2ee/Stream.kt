package io.lakio.dorsal.protocol.e2ee

import java.security.SecureRandom
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters

// The sealed stream of one connection: the mobile-to-desktop key seals with a counter from 0, the
// desktop-to-mobile key opens with its own counter, each incremented per frame (docs/PROTOCOL.md
// section 3.3). The counters live here so a frame can never be sealed twice with one.
class E2EEStream(private val sessionKeys: SessionKeys, private val cipher: E2EECipher) {
    private var sendCounter = 0L
    private var receiveCounter = 0L

    fun seal(payload: ByteArray, payloadKind: E2EEPayloadKind): ByteArray {
        val frame = sealFrame(
            payload, sessionKeys.mobileToDesktopKey, sessionKeys.sessionId,
            E2EEDirection.MOBILE_TO_DESKTOP, payloadKind, sendCounter, cipher
        )
        sendCounter++
        return frame
    }

    fun open(frame: ByteArray, payloadKind: E2EEPayloadKind): ByteArray? {
        val payload = openFrame(
            frame, sessionKeys.desktopToMobileKey, sessionKeys.sessionId,
            E2EEDirection.DESKTOP_TO_MOBILE, payloadKind, receiveCounter, cipher
        ) ?: return null
        receiveCounter++
        return payload
    }
}

data class X25519KeyPair(val secretKey: ByteArray, val publicKey: ByteArray)

fun generateX25519KeyPair(): X25519KeyPair {
    val secretKey = ByteArray(32)
    SecureRandom().nextBytes(secretKey)
    val publicKey = X25519PrivateKeyParameters(secretKey).generatePublicKey().encoded
    return X25519KeyPair(secretKey, publicKey)
}
