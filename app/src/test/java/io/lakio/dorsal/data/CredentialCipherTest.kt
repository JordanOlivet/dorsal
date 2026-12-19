package io.lakio.dorsal.data

import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// The credential crypto of docs/ARCHITECTURE.md: AES-GCM with the IV carried by the blob. The
// Keystore glue around it is Android-side; this crypto is the part a JVM test can reach.
class CredentialCipherTest {

    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `a secret round-trips through the cipher`() {
        val secret = "tok-123".toByteArray(Charsets.UTF_8)

        assertArrayEquals(secret, decryptSecret(key, encryptSecret(key, secret)))
    }

    @Test
    fun `a tampered blob decrypts to null`() {
        val blob = encryptSecret(key, "tok".toByteArray(Charsets.UTF_8))
        blob[blob.size - 1] = (blob[blob.size - 1] + 1).toByte()

        assertNull(decryptSecret(key, blob))
    }

    @Test
    fun `a blob truncated below the iv and the tag is null`() {
        assertNull(decryptSecret(key, ByteArray(20)))
    }

    @Test
    fun `a blob under another key decrypts to null`() {
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertNull(decryptSecret(other, encryptSecret(key, "tok".toByteArray(Charsets.UTF_8))))
    }
}
