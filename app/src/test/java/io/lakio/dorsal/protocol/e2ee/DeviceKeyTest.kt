package io.lakio.dorsal.protocol.e2ee

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The device key R-2.4 registers (docs/PROTOCOL.md section 2): the host verifies a registration
// proof against the public key the request carries, so the seed the client signs with and the
// public key it sends must be one pair, or the host answers bad_proof and Dorsal keeps its token.
class DeviceKeyTest {

    private val transcriptHash = ByteArray(32) { 6 }

    @Test
    fun `the generated pair signs a register proof the host verifies`() {
        val pair = generateDeviceKeyPair()
        assertEquals(32, pair.secretKey.size, "the secret the vault seals is a 32-byte seed")
        assertEquals(32, pair.publicKey.size, "the host stores a 32-byte Ed25519 public key")
        val proof = deviceProof(transcriptHash, pair.secretKey, "register")
        assertTrue(verifyDeviceProof(transcriptHash, pair.publicKey, proof, "register"))
    }

    @Test
    fun `two generated pairs are not the same key`() {
        val first = generateDeviceKeyPair()
        val second = generateDeviceKeyPair()
        // A constant seed would pass the verification above and register the same key twice.
        assertFalse(first.secretKey.contentEquals(second.secretKey))
        assertFalse(first.publicKey.contentEquals(second.publicKey))
    }
}
