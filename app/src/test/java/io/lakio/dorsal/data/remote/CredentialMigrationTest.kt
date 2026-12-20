package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The migration's gates and its failures (R-2.4, docs/PROTOCOL.md section 2): a key the host did not
// accept, or Dorsal could not seal, leaves the instance on its pairing token and says so, and the
// instance's device id moves only once the key stands in the vault. Robolectric because the
// migration logs through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class CredentialMigrationTest {

    private val transcriptHash = ByteArray(32) { 6 }
    private val capableHost = listOf("pairing.device-key.v1")

    private val calls = mutableListOf<String>()
    private val sentParams = mutableListOf<JsonObject>()
    private val registered = mutableListOf<String>()
    private var answer: JsonObject? = null
    private var failure: Throwable? = null

    private val call: suspend (String, JsonObject) -> JsonObject = { method, params ->
        calls += method
        sentParams += params
        failure?.let { throw it }
        checkNotNull(answer) { "the test scripted no answer for $method" }
    }

    private fun migration(vault: FakeCredentialVault) = CredentialMigration(vault, "instance-1") { registered += it }

    @Test
    fun `the registration answers the fork, and the vault holds the key`() = runBlocking {
        val vault = FakeCredentialVault().apply { putToken("instance-1", "token") }
        answer = JsonObject(mapOf("deviceId" to JsonPrimitive("fork-1")))

        val deviceId = migration(vault).register(call, transcriptHash, capableHost)

        assertEquals("fork-1", deviceId)
        assertEquals(listOf("pairing.registerDeviceKey"), calls)
        assertEquals("the instance's device id moves to the fork the host named", listOf("fork-1"), registered)
        val secret = vault.deviceKey("instance-1")
        assertNotNull("the key the host registered is the one the vault seals", secret)
        assertEquals("the vault seals the seed deviceProof signs with", 32, secret!!.size)
        // The params the host verifies (device-key-registration-contract.ts): a 32-byte public key,
        // a 64-byte proof over this transcript, and the label the user's word set (D.5).
        val sent = sentParams.single()
        assertEquals(32, Base64.getDecoder().decode(sent.string("devicePublicKeyB64")!!).size)
        assertEquals(64, Base64.getDecoder().decode(sent.string("deviceProofB64")!!).size)
        assertEquals(DEVICE_KEY_LABEL, sent.string("deviceLabel"))
    }

    @Test
    fun `an instance that holds a key, and a host without the capability, are not called`() = runBlocking {
        val keyed = FakeCredentialVault().apply { putDeviceKey("instance-1", ByteArray(32)) }
        assertNull(migration(keyed).register(call, transcriptHash, capableHost))
        val tokenOnly = FakeCredentialVault().apply { putToken("instance-1", "token") }
        assertNull(migration(tokenOnly).register(call, transcriptHash, listOf("agent-session.structured.v1")))
        assertTrue("neither gate reaches the host", calls.isEmpty())
    }

    @Test
    fun `a refused registration keeps the token and answers nothing`() = runBlocking {
        val vault = FakeCredentialVault().apply { putToken("instance-1", "token") }
        answer = JsonObject(mapOf("deviceId" to JsonPrimitive("fork-1")))
        failure = OrcaFatalException("pairing.registerDeviceKey failed: invalid_params")

        assertNull(migration(vault).register(call, transcriptHash, capableHost))

        assertTrue("a refusal moves no device id", registered.isEmpty())
        assertNull(vault.deviceKey("instance-1"))
        assertNotNull("the token stands after a refusal", vault.token("instance-1"))
    }

    @Test
    fun `a registration the vault cannot seal keeps the token and moves no device id`() = runBlocking {
        val vault = FakeCredentialVault().apply {
            putToken("instance-1", "token")
            sealFails = true
        }
        answer = JsonObject(mapOf("deviceId" to JsonPrimitive("fork-1")))

        assertNull(migration(vault).register(call, transcriptHash, capableHost))

        assertTrue("the host holds a key Dorsal cannot use; the instance stays on its token", registered.isEmpty())
        assertNull(vault.deviceKey("instance-1"))
        assertNotNull(vault.token("instance-1"))
    }
}
