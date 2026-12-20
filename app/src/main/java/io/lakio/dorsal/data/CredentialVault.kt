package io.lakio.dorsal.data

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

    /** Seals the device key; false when the vault could not, so a registration the host accepted
     *  but Dorsal could not keep is logged instead of reported as done (R-2.4). */
    fun putDeviceKey(instanceId: String, secret: ByteArray): Boolean
    fun deviceKey(instanceId: String): ByteArray?

    /** Drops the device key and keeps the pairing token: a key the host refused must not be tried
     *  again on the next connection, or the loop rejects it forever (R-2.4, D.3). */
    fun removeDeviceKey(instanceId: String)
    fun remove(instanceId: String)
}

private const val IV_BYTES = 12
private const val TAG_BYTES = 16

// The blob carries the IV then the sealed ciphertext with its tag: GCM output is ciphertext then
// tag, and the IV travels with it so a reload keeps nothing else.
fun encryptSecret(key: SecretKey, secret: ByteArray): ByteArray {
    // Android Keystore prohibits a caller-provided nonce on AES-GCM encryption: the key generates
    // its own random IV, and handing it one answers CALLER_NONCE_PROHIBITED (the R-1.6 device run
    // hit it — the vault refused to seal and pairing failed with no visible reason). Init without a
    // spec and read the IV back; a software key behaves the same, so the JVM round-trip reaches it.
    // Decryption reads the IV from the blob, which a caller may supply.
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = requireNotNull(cipher.getIV()) { "the AES-GCM cipher generated no IV" }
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
