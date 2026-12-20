package io.lakio.dorsal.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

// The vault of docs/ARCHITECTURE.md: an AES-GCM key held in the Android Keystore seals the secrets,
// the ciphertext lives in a JSON file of the private files, and the write runs on the scope the
// container passes. The Keystore is not on the JVM, so this glue stays thin and the device run
// verifies it; the crypto under it is CredentialCipher, tested there. A secret that will not seal or
// open is logged with its instance, never swallowed and never returned as a default.

class AndroidCredentialVault(private val file: File, private val scope: CoroutineScope) : CredentialVault {

    private val json = Json { ignoreUnknownKeys = true }

    private val mutable = MutableStateFlow(load())

    override fun putToken(instanceId: String, token: String): Boolean {
        val sealed = seal(instanceId, token.toByteArray(Charsets.UTF_8)) ?: return false
        put(instanceId) { it.copy(tokenB64 = sealed) }
        return true
    }

    override fun token(instanceId: String): String? =
        open(instanceId, mutable.value[instanceId]?.tokenB64)?.toString(Charsets.UTF_8)

    override fun putDeviceKey(instanceId: String, secret: ByteArray): Boolean {
        val sealed = seal(instanceId, secret) ?: return false
        put(instanceId) { it.copy(deviceKeyB64 = sealed) }
        return true
    }

    override fun deviceKey(instanceId: String): ByteArray? = open(instanceId, mutable.value[instanceId]?.deviceKeyB64)

    override fun removeDeviceKey(instanceId: String) {
        if (instanceId !in mutable.value) return
        put(instanceId) { it.copy(deviceKeyB64 = null) }
    }

    override fun remove(instanceId: String) {
        val updated = mutable.value - instanceId
        mutable.value = updated
        persist(updated)
    }

    private fun put(instanceId: String, transform: (VaultEntry) -> VaultEntry) {
        val entry = mutable.value[instanceId] ?: VaultEntry()
        val updated = mutable.value + (instanceId to transform(entry))
        mutable.value = updated
        persist(updated)
    }

    private fun seal(instanceId: String, secret: ByteArray): String? =
        runCatching { Base64.getEncoder().encodeToString(encryptSecret(vaultKey, secret)) }
            .getOrElse {
                Log.w(TAG, "the credential of $instanceId could not be sealed", it)
                null
            }

    private fun open(instanceId: String, sealed: String?): ByteArray? {
        if (sealed == null) return null
        val blob = runCatching { Base64.getDecoder().decode(sealed) }.getOrElse {
            Log.w(TAG, "the sealed credential of $instanceId could not be read", it)
            return null
        }
        // The Keystore key reads through the same wall as the seal: a vault that cannot reach it
        // answers no credential, never an exception the connection loop would retry forever.
        val key = runCatching { vaultKey }.getOrElse {
            Log.w(TAG, "the vault key of $instanceId could not be read", it)
            return null
        }
        val opened = decryptSecret(key, blob)
        if (opened == null) Log.w(TAG, "the credential of $instanceId could not be opened")
        return opened
    }

    private fun persist(entries: Map<String, VaultEntry>) {
        scope.launch {
            runCatching { file.writeText(json.encodeToString(ENTRIES, entries)) }
                .onFailure { Log.w(TAG, "the vault could not be written; the change lives until the relaunch", it) }
        }
    }

    /** A missing file is the first launch, not a failure; a file that will not parse is, and is logged. */
    private fun load(): Map<String, VaultEntry> {
        if (!file.exists()) return emptyMap()
        return runCatching { json.decodeFromString(ENTRIES, file.readText()) }
            .getOrElse {
                Log.w(TAG, "the vault file could not be read; no credential stands", it)
                emptyMap()
            }
    }

    // The Keystore key is generated once and kept by the platform under its alias.
    private val vaultKey: SecretKey by lazy {
        val store = KeyStore.getInstance(KEY_STORE).apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return@lazy it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        generator.generateKey()
    }

    private companion object {
        const val TAG = "CredentialVault"
        const val KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "dorsal-credential-vault"
        val ENTRIES = MapSerializer(String.serializer(), VaultEntry.serializer())
    }
}

@Serializable
private data class VaultEntry(val tokenB64: String? = null, val deviceKeyB64: String? = null)
