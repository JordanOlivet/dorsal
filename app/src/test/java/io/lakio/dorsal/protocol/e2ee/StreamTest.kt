package io.lakio.dorsal.protocol.e2ee

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StreamTest {

    private val sessionKeys = deriveSessionKeys(
        sharedSecret = ByteArray(32) { 5 },
        transcript = ByteArray(32) { 9 },
        clientNonce = ByteArray(32) { 2 },
        desktopNonce = ByteArray(32) { 4 }
    )

    @Test
    fun `the stream seals and opens in counter order`() {
        val stream = E2EEStream(sessionKeys, E2EECipher.XSALSA20_POLY1305)
        val auth = stream.seal("auth".toByteArray(), E2EEPayloadKind.TEXT)
        val request = stream.seal("request".toByteArray(), E2EEPayloadKind.TEXT)
        assertArrayEquals(
            "auth".toByteArray(),
            openFrame(
                auth, sessionKeys.mobileToDesktopKey, sessionKeys.sessionId,
                E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, 0, E2EECipher.XSALSA20_POLY1305
            )
        )
        assertArrayEquals(
            "request".toByteArray(),
            openFrame(
                request, sessionKeys.mobileToDesktopKey, sessionKeys.sessionId,
                E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, 1, E2EECipher.XSALSA20_POLY1305
            )
        )
        val authenticated = sealFrame(
            "authenticated".toByteArray(), sessionKeys.desktopToMobileKey, sessionKeys.sessionId,
            E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.TEXT, 0, E2EECipher.XSALSA20_POLY1305
        )
        val response = sealFrame(
            "response".toByteArray(), sessionKeys.desktopToMobileKey, sessionKeys.sessionId,
            E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.TEXT, 1, E2EECipher.XSALSA20_POLY1305
        )
        assertArrayEquals("authenticated".toByteArray(), stream.open(authenticated, E2EEPayloadKind.TEXT))
        assertArrayEquals("response".toByteArray(), stream.open(response, E2EEPayloadKind.TEXT))
    }

    @Test
    fun `a gap on the receiving counter is rejected`() {
        val stream = E2EEStream(sessionKeys, E2EECipher.XSALSA20_POLY1305)
        val hostFrameAtOne = sealFrame(
            "host".toByteArray(), sessionKeys.desktopToMobileKey, sessionKeys.sessionId,
            E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.TEXT, 1, E2EECipher.XSALSA20_POLY1305
        )
        assertNull(stream.open(hostFrameAtOne, E2EEPayloadKind.TEXT))
        val hostFrameAtZero = sealFrame(
            "host".toByteArray(), sessionKeys.desktopToMobileKey, sessionKeys.sessionId,
            E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.TEXT, 0, E2EECipher.XSALSA20_POLY1305
        )
        assertArrayEquals("host".toByteArray(), stream.open(hostFrameAtZero, E2EEPayloadKind.TEXT))
    }

    @Test
    fun `two generated key pairs agree on a shared secret`() {
        val alice = generateX25519KeyPair()
        val bob = generateX25519KeyPair()
        assertEquals(32, alice.publicKey.size)
        assertArrayEquals(
            boxBeforeSharedSecret(alice.secretKey, bob.publicKey),
            boxBeforeSharedSecret(bob.secretKey, alice.publicKey)
        )
    }
}
