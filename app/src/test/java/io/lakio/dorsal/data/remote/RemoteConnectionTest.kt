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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        val connection = RemoteConnection(
            instanceAt(url),
            FakeCredentialVault(),
            scope,
            onDeviceKeyRegistered = {},
            handshakeTimeoutMs = 300,
        )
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
        val connection = RemoteConnection(
            broken,
            FakeCredentialVault(),
            scope,
            onDeviceKeyRegistered = {},
            handshakeTimeoutMs = 500,
        )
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

    // R-2.4: the token connection registers a device key, the container's answer moves the instance
    // to the fork the host named, and the next connection signs in with that key and not with it.
    @Test
    fun `the client registers its device key on the token connection and signs in with it next`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), hostAnswers(listOf("pairing.device-key.v1")))
        val url = server.start(connections = 2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault().apply { putToken("instance-1", "a-token") }
        // A concurrent list: the callback answers from the connection's coroutine and the test reads
        // it from its own, and `single` is what pins the host naming one fork and Dorsal answering once.
        val forks = java.util.concurrent.CopyOnWriteArrayList<String>()
        val first = RemoteConnection(
            Instance("instance-1", "Desk", url, server.desktopPublicKeyB64, "token-row", null),
            vault,
            scope,
            onDeviceKeyRegistered = { deviceId -> forks += deviceId },
            handshakeTimeoutMs = 500,
        )
        val states = ConcurrentLinkedQueue<Connection>()
        val fatal = AtomicReference<String?>(null)
        try {
            first.start({ states += it }, { fatal.set(it) })
            runBlocking {
                withTimeout(WAIT_MS) {
                    // The vault seals the key before the callback answers the fork, so waiting on the
                    // fork is waiting on both.
                    while (states.none { it.state == ConnectionState.CONNECTED } || forks.isEmpty()) {
                        delay(POLL_MS)
                    }
                }
            }
            assertNull("a registered key did not end the connection", fatal.get())
            assertEquals("the host named one fork and Dorsal answered it once", listOf("fork-1"), forks)
            assertNotNull("the key the host registered is the one the vault seals", vault.deviceKey("instance-1"))
            first.close()

            val keyed = RemoteConnection(
                Instance("instance-1", "Desk", url, server.desktopPublicKeyB64, forks.single(), null),
                vault,
                scope,
                onDeviceKeyRegistered = {},
                handshakeTimeoutMs = 500,
            )
            val keyedStates = ConcurrentLinkedQueue<Connection>()
            try {
                keyed.start({ keyedStates += it }, { fatal.set(it) })
                runBlocking {
                    withTimeout(WAIT_MS) {
                        while (keyedStates.none { it.state == ConnectionState.CONNECTED }) delay(POLL_MS)
                    }
                }
            } finally {
                keyed.close()
            }
        } finally {
            first.close()
            scope.cancel()
            server.stop()
        }
    }

    // R-2.4, D.3: a key the host does not hold is dropped, and the instance goes on with its token
    // instead of presenting the same key on every retry.
    @Test
    fun `a device key the host refuses falls back to the pairing token`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), hostAnswers(emptyList()))
        val url = server.start(connections = 2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault().apply {
            putToken("instance-1", "a-token")
            putDeviceKey("instance-1", ByteArray(32) { 4 })
        }
        val instance = Instance("instance-1", "Desk", url, server.desktopPublicKeyB64, "a-device-the-host-does-not-know", null)
        val connection = RemoteConnection(
            instance,
            vault,
            scope,
            onDeviceKeyRegistered = {},
            handshakeTimeoutMs = 500,
        )
        val states = ConcurrentLinkedQueue<Connection>()
        val fatal = AtomicReference<String?>(null)
        try {
            connection.start({ states += it }, { fatal.set(it) })
            runBlocking {
                withTimeout(WAIT_MS) {
                    while (states.none { it.state == ConnectionState.CONNECTED } || vault.deviceKey("instance-1") != null) {
                        delay(POLL_MS)
                    }
                }
            }
            assertNull("the refused key is dropped from the vault", vault.deviceKey("instance-1"))
            assertNull("a refused key is not a dead instance while the token stands", fatal.get())
            assertNotNull("the token stands after the fallback", vault.token("instance-1"))
        } finally {
            connection.close()
            scope.cancel()
            server.stop()
        }
    }

    // R-2.4, D.3: a device the host revoked is not retried — the loop ends and the instance ends
    // FAILED, where a key merely refused falls back to the token.
    @Test
    fun `a device the host revoked ends the connection instead of retrying`() {
        val server = FakeOrcaServer(
            generateX25519KeyPair(),
            hostAnswers(emptyList()),
            authRejectionCode = "device_revoked",
        )
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault().apply {
            putToken("instance-1", "a-token")
            putDeviceKey("instance-1", ByteArray(32) { 4 })
        }
        val instance = Instance("instance-1", "Desk", url, server.desktopPublicKeyB64, "a-device-the-host-revoked", null)
        val connection = RemoteConnection(
            instance,
            vault,
            scope,
            onDeviceKeyRegistered = {},
            handshakeTimeoutMs = 500,
        )
        val states = ConcurrentLinkedQueue<Connection>()
        val fatal = AtomicReference<String?>(null)
        try {
            connection.start({ states += it }, { fatal.set(it) })
            runBlocking {
                withTimeout(WAIT_MS) { while (fatal.get() == null) delay(POLL_MS) }
            }
            assertNotNull("a revoked device must end the connection", fatal.get())
            assertTrue("a revoked device must not be retried", states.none { it.state == ConnectionState.RECONNECTING })
        } finally {
            connection.close()
            scope.cancel()
            server.stop()
        }
    }

    // The R-2.7 family's mechanism: the seal and the send of one frame were not a critical section,
    // and concurrent callers could put a frame on the wire out of its counter order — the counter
    // rides in the frame's nonce and header, so the host's open failed on it and the connection
    // ended (the fake closes at its first decrypt failure), failing every call waiting. Many
    // callers over many rounds make the window common; every call must be answered and the
    // connection must stand through them.
    @Test
    fun `concurrent calls keep the wire order of the sealed counters`() {
        val server = FakeOrcaServer(
            generateX25519KeyPair(),
            hostAnswers(emptyList()) + ("repo.list" to JsonObject(emptyMap())),
        )
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault().apply { putToken("instance-1", "a-token") }
        val connection = RemoteConnection(
            Instance("instance-1", "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope,
            onDeviceKeyRegistered = {},
            handshakeTimeoutMs = 500,
        )
        val states = ConcurrentLinkedQueue<Connection>()
        try {
            connection.start({ states += it }, { })
            runBlocking {
                withTimeout(WAIT_MS) {
                    while (states.none { it.state == ConnectionState.CONNECTED }) delay(POLL_MS)
                }
                repeat(ROUNDS) {
                    coroutineScope {
                        (1..CALLERS).map {
                            async(Dispatchers.Default) { connection.call("repo.list") }
                        }.awaitAll()
                    }
                }
            }
            assertEquals(
                "every concurrent call must reach the host",
                ROUNDS * CALLERS,
                server.requestCount("repo.list"),
            )
            assertTrue(
                "the connection must stand through the concurrent calls",
                states.none { it.state == ConnectionState.RECONNECTING || it.state == ConnectionState.FAILED },
            )
        } finally {
            connection.close()
            scope.cancel()
            server.stop()
        }
    }

    private fun instanceAt(endpoint: String) = Instance("conn-test", "Desk", endpoint, hostKeyB64, null, null)

    // The host's answers the connection needs to reach CONNECTED: the version and the capabilities
    // the migration gates on, the capabilities update, and the fork a registration names.
    private fun hostAnswers(capabilities: List<String>) = mapOf(
        "status.get" to JsonObject(
            mapOf(
                "runtimeProtocolVersion" to JsonPrimitive(3),
                "capabilities" to JsonArray(capabilities.map { JsonPrimitive(it) }),
            )
        ),
        "runtime.clientCapabilities.update" to JsonObject(emptyMap()),
        "pairing.registerDeviceKey" to JsonObject(mapOf("deviceId" to JsonPrimitive("fork-1"))),
    )

    private companion object {
        const val WAIT_MS = 8_000L
        const val POLL_MS = 50L

        // The concurrent callers and the rounds of the ordering test: enough of both that the
        // seal-then-send window is crossed often while the bug stands, and the whole batch stays
        // quick once it is closed.
        const val CALLERS = 64
        const val ROUNDS = 8
    }
}
