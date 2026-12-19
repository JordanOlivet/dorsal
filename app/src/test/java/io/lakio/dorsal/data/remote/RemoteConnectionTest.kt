package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.integration.FakeOrcaServer
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The connection loop's two failure paths the deep review of R-1.5 named: a host that takes the
// socket and never answers is a transport stall the loop retries, and a host key that will not
// decode is the instance's own corruption — a fatal the loop ends on, never a retry forever.
// Robolectric because the loop logs through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class RemoteConnectionTest {

    private val hostKeyB64 = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })

    @Test
    fun `a handshake that times out retries instead of ending the loop`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), emptyMap(), silentHello = true)
        val url = server.start(connections = 3)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val connection = RemoteConnection(instanceAt(url), FakeCredentialVault(), scope, handshakeTimeoutMs = 300)
        val states = ConcurrentLinkedQueue<Connection>()
        try {
            connection.start({ states += it }, { })
            runBlocking {
                withTimeout(WAIT_MS) {
                    while (states.none { it.state == ConnectionState.RECONNECTING }) delay(POLL_MS)
                }
            }
            assertTrue("the loop never retried the timed-out handshake", states.isNotEmpty())
        } finally {
            connection.close()
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a host key that is not readable base64 ends the connection, never retries`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), emptyMap())
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val broken = instanceAt(url).copy(hostKey = "@@not-base64@@")
        val connection = RemoteConnection(broken, FakeCredentialVault(), scope, handshakeTimeoutMs = 500)
        val fatal = AtomicReference<String?>(null)
        try {
            connection.start({ }, { fatal.set(it) })
            runBlocking {
                withTimeout(WAIT_MS) { while (fatal.get() == null) delay(POLL_MS) }
            }
            assertNotNull("the unreadable host key never ended the connection", fatal.get())
        } finally {
            connection.close()
            scope.cancel()
            server.stop()
        }
    }

    private fun instanceAt(endpoint: String) = Instance("conn-test", "Desk", endpoint, hostKeyB64, null, null)

    private companion object {
        const val WAIT_MS = 8_000L
        const val POLL_MS = 50L
    }
}
