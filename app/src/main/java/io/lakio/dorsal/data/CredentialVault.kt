package io.lakio.dorsal.data

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// The credentials of a paired instance (docs/ARCHITECTURE.md "Persistence"): the pairing token and
// the Ed25519 device key, sealed by the vault below under a Keystore key. The crypto is plain
// javax.crypto so a JVM test reaches it; the Keystore glue is Android-side and stays thin.

interface CredentialVault {
    /** Seals the token; false when the vault could not (a Keystore failure), so the caller knows
     *  the credential does not stand and can answer the failure instead of pairing on nothing. */
    fun putToken(instanceId: String, token: String): Boolean
    fun token(instanceId: String): String?
    fun putDeviceKey(instanceId: String, secret: ByteArray)
    fun deviceKey(instanceId: String): ByteArray?
    fun remove(instanceId: String)
}

private const val IV_BYTES = 12
private const val TAG_BYTES = 16

// The blob carries the IV then the sealed ciphertext with its tag: GCM output is ciphertext then
// tag, and the IV travels with it so a reload keeps nothing else.
fun encryptSecret(key: SecretKey, secret: ByteArray): ByteArray {
    val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, iv))
    return iv + cipher.doFinal(secret)
}

fun decryptSecret(key: SecretKey, blob: ByteArray): ByteArray? {
    if (blob.size <= IV_BYTES + TAG_BYTES) return null
    return runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, blob, 0, IV_BYTES))
        cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }.getOrNull()
}
