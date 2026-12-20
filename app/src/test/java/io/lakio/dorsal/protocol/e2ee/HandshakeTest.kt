package io.lakio.dorsal.protocol.e2ee

import java.util.Base64
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HandshakeTest {

    private val encoder = Base64.getEncoder()
    private val pinnedDesktopPublicKey = ByteArray(32) { 3 }

    private fun helloWire(ciphers: List<String>? = null) = E2EEHelloWire(
        type = "e2ee_hello",
        v = 2,
        clientPublicKeyB64 = encoder.encodeToString(ByteArray(32) { 1 }),
        clientNonceB64 = encoder.encodeToString(ByteArray(32) { 2 }),
        capabilities = E2EECapabilitiesWire(listOf(2), listOf("text", "binary"), ciphers),
        context = E2EEContextWire("orca-mobile-e2ee", "mobile", "desktop", "direct")
    )

    private fun readyWire(
        cipher: String? = null,
        nonceEchoB64: String = encoder.encodeToString(ByteArray(32) { 2 })
    ) = E2EEReadyWire(
        type = "e2ee_ready",
        v = 2,
        desktopPublicKeyB64 = encoder.encodeToString(ByteArray(32) { 3 }),
        clientNonceB64 = nonceEchoB64,
        desktopNonceB64 = encoder.encodeToString(ByteArray(32) { 4 }),
        selection = E2EESelectionWire(2, listOf("text", "binary"), cipher),
        context = E2EEContextWire("orca-mobile-e2ee", "mobile", "desktop", "direct")
    )

    @Test
    fun `the fixture handshake validates against its pinned key`() {
        val fixture = e2EEFixtureHandshake()
        val handshake = validateHandshake(fixture.hello, fixture.ready, ByteArray(32) { 3 })
        assertNotNull(handshake)
        assertEquals(32, handshake!!.desktopNonce.size)
    }

    @Test
    fun `a host key that differs from the pinned one is rejected`() {
        assertNull(validateHandshake(helloWire(), readyWire(), ByteArray(32) { 9 }))
    }

    @Test
    fun `a nonce echo that differs is rejected`() {
        val wrongEcho = readyWire(nonceEchoB64 = encoder.encodeToString(ByteArray(32) { 5 }))
        assertNull(validateHandshake(helloWire(), wrongEcho, pinnedDesktopPublicKey))
    }

    @Test
    fun `a context that differs between hello and ready is rejected`() {
        val relayReady = readyWire().copy(
            context = E2EEContextWire("orca-mobile-e2ee", "mobile", "desktop", "relay", "AbCdEf0123_-xyZ9")
        )
        assertNull(validateHandshake(helloWire(), relayReady, pinnedDesktopPublicKey))
    }

    @Test
    fun `a selected cipher must have been offered`() {
        assertNull(
            validateHandshake(
                helloWire(ciphers = listOf("aes-256-gcm")),
                readyWire(cipher = "xsalsa20-poly1305"),
                pinnedDesktopPublicKey
            )
        )
        assertNotNull(
            validateHandshake(
                helloWire(ciphers = listOf("aes-256-gcm")),
                readyWire(cipher = "aes-256-gcm"),
                pinnedDesktopPublicKey
            )
        )
        assertNull(validateHandshake(helloWire(), readyWire(cipher = "aes-256-gcm"), pinnedDesktopPublicKey))
    }

    @Test
    fun `the built hello parses and declares the direct transport and both ciphers`() {
        val hello = parseHello(buildHello(ByteArray(32) { 1 }, ByteArray(32) { 2 }))
        assertNotNull(hello)
        assertEquals("direct", hello!!.context.transport)
        assertEquals(listOf("xsalsa20-poly1305", "aes-256-gcm"), hello.capabilities.ciphers)
    }

    @Test
    fun `the device proof verifies under its own key and not under a foreign one`() {
        val secret = ByteArray(32) { 7 }
        val publicKey = Ed25519PrivateKeyParameters(secret).generatePublicKey().encoded
        val hash = ByteArray(32) { 6 }
        val proof = deviceProof(hash, secret, "auth")
        assertTrue(verifyDeviceProof(hash, publicKey, proof, "auth"))
        // A foreign key is another valid curve point, not a malformed byte string.
        val foreignKey = Ed25519PrivateKeyParameters(ByteArray(32) { 8 }).generatePublicKey().encoded
        assertTrue(!verifyDeviceProof(hash, foreignKey, proof, "auth"))
    }

    @Test
    fun `a proof of one purpose does not verify under the other`() {
        val secret = ByteArray(32) { 7 }
        val publicKey = Ed25519PrivateKeyParameters(secret).generatePublicKey().encoded
        val hash = ByteArray(32) { 6 }
        // The purpose rides inside the signed prefix (device-key-proof.ts): a register proof cannot
        // sign in as an auth, and an auth proof cannot register a key.
        val registerProof = deviceProof(hash, secret, "register")
        assertTrue(verifyDeviceProof(hash, publicKey, registerProof, "register"))
        assertTrue(!verifyDeviceProof(hash, publicKey, registerProof, "auth"))
        assertTrue(!verifyDeviceProof(hash, publicKey, deviceProof(hash, secret, "auth"), "register"))
    }

    @Test
    fun `authenticated matches only its own transcript hash`() {
        val hash = ByteArray(32) { 6 }
        val wire = E2EEAuthenticatedWire("e2ee_authenticated", 2, encoder.encodeToString(hash))
        assertTrue(authenticatedMatches(wire, hash))
        assertTrue(!authenticatedMatches(wire, ByteArray(32) { 5 }))
    }

    @Test
    fun `the auth rejection reads its code and the device it names`() {
        val keyed = parseAuthError("""{"type":"e2ee_error","error":{"code":"bad_proof","deviceId":"dev-9"}}""")
        assertNotNull(keyed, "the host's rejection frame does not parse")
        assertEquals("bad_proof", keyed!!.error.code)
        assertEquals("dev-9", keyed.error.deviceId)
        val bare = parseAuthError("""{"type":"e2ee_error","error":{"code":"bad_auth"}}""")
        assertEquals("bad_auth", bare!!.error.code)
        assertNull(bare.error.deviceId, "a rejection that names no device carries no deviceId")
    }

    @Test
    fun `a frame that is not an auth rejection reads as no error`() {
        // An extra field must not blind the code: the rejection is read leniently on purpose.
        assertNotNull(parseAuthError("""{"type":"e2ee_error","error":{"code":"bad_auth","hint":"x"}}"""))
        assertNull(parseAuthError("""{"type":"e2ee_authenticated","v":2}"""))
        assertNull(parseAuthError("""{"type":"e2ee_error"}"""))
        assertNull(parseAuthError("not json"))
    }
}
