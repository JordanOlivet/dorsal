package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.pairing.parsePairingLink
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The live probe of R-2.4 (docs/PROTOCOL.md section 2): Dorsal's own client pairs by token,
// registers its device key on that connection, and signs in with the key on the next one. Skipped
// unless DORSAL_SPIKE=1, because CI has no Orca. It pairs a fresh test device on this machine's
// runtime and revokes it in a finally, as the R-1.7 spike does: the revoke takes the token row and
// the key fork together, so no row of the probe stands (the user's word, D.4).
//
// Robolectric because the connection logs through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class LiveCredentialMigrationProbeTest {

    @Serializable
    private data class OfferEnvelope(val id: String, val ok: Boolean, val result: OfferResult)

    @Serializable
    private data class OfferResult(val pairingUrl: String, val endpoint: String, val deviceId: String)

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `the client registers its device key on the live host and signs in with it`() {
        assumeTrue(
            "the live probe needs DORSAL_SPIKE=1 and a running Orca",
            System.getenv("DORSAL_SPIKE") == "1"
        )
        val offer = json.decodeFromString<OfferEnvelope>(runOrca("pair", "--mobile", "--json"))
        val offeredDeviceId = offer.result.deviceId
        log("pairing offer for device $offeredDeviceId")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        try {
            val code = checkNotNull(parsePairingLink(offer.result.pairingUrl)) { "the offer's link does not parse" }
            vault.putToken(INSTANCE_ID, code.deviceToken)
            log("the offer pairs at ${code.endpoint}")

            // The first connection signs in with the token and registers a device key on it.
            val forkId = AtomicReference<String?>(null)
            val first = open(
                scope,
                Instance(INSTANCE_ID, "Probe", code.endpoint, code.publicKeyB64, code.pairedDeviceId, null),
                vault
            ) { deviceId -> forkId.set(deviceId) }
            awaitValue("the device key to stand in the vault") { forkId.get() != null }
            val registered = checkNotNull(forkId.get()) { "the host named no fork" }
            log(
                "the device key is registered on the fork $registered; " +
                    "the vault seals ${vault.deviceKey(INSTANCE_ID)?.size ?: 0} bytes under it"
            )
            log("the host's device registry:\n${runOrca("pair", "devices")}")
            first.close()

            // The next connection presents the key and the fork the host named, not the token.
            val second = open(
                scope,
                Instance(INSTANCE_ID, "Probe", code.endpoint, code.publicKeyB64, registered, null),
                vault
            ) { }
            log("the second connection signed in with the device key and reached CONNECTED")
            second.close()
        } finally {
            runOrca("pair", "revoke", offeredDeviceId)
            log("pairing revoked for device $offeredDeviceId")
            scope.cancel()
        }
    }

    // One connection: start the loop, wait for the host to answer it, and fail the probe if the host
    // ended it instead — a probe that waits forever would read a rejection as a silence.
    private fun open(
        scope: CoroutineScope,
        instance: Instance,
        vault: FakeCredentialVault,
        onDeviceKeyRegistered: (String) -> Unit,
    ): RemoteConnection {
        val connection = RemoteConnection(instance, vault, scope, onDeviceKeyRegistered)
        val states = ConcurrentLinkedQueue<Connection>()
        val fatal = AtomicReference<String?>(null)
        connection.start({ states += it }, { fatal.set(it) })
        try {
            awaitValue("the connection to reach CONNECTED or to be ended") {
                states.any { it.state == ConnectionState.CONNECTED } || fatal.get() != null
            }
        } catch (error: Throwable) {
            connection.close()
            throw error
        }
        check(fatal.get() == null) { "the host ended the connection: ${fatal.get()}" }
        return connection
    }

    private fun awaitValue(what: String, condition: () -> Boolean) {
        runBlocking {
            withTimeout(WAIT_MS) { while (!condition()) delay(POLL_MS) }
        }
        log("waited for $what")
    }

    // The Orca CLI on this machine, through cmd.exe on Windows, as the R-1.7 spike runs it.
    private fun runOrca(vararg args: String): String {
        val process = ProcessBuilder(listOf("cmd.exe", "/c", "orca") + args)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        val exit = process.waitFor()
        check(exit == 0) { "orca ${args.joinToString(" ")} exited $exit: ${output.take(400)}" }
        return output
    }

    private fun log(message: String) {
        println("[r-2-4 probe] $message")
    }

    private companion object {
        const val INSTANCE_ID = "probe"
        const val WAIT_MS = 30_000L
        const val POLL_MS = 100L
    }
}
