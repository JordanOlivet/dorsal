package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.data.SnapshotCache
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.ModelOption
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.integration.FakeOrcaServer
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The integration level of the remote client (ADR-007): the whole client — handshake, auth, the
// version check, the capabilities, the listings, the connection state and the reconnect — driven
// against the in-process fake Orca server replaying the recorded exchanges, so it runs in CI with
// no device and no live Orca. Robolectric because the client logs through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class RemoteOrcaClientTest {

    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val logs = RecordedLogsRule()

    private val json = Json { ignoreUnknownKeys = true }

    private fun loadRecordings(): Map<String, JsonObject> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("spike/exchanges.jsonl")) {
            "the recorded fixture is missing from the test resources"
        }
        return stream.bufferedReader().use { reader ->
            reader.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
                val obj = json.parseToJsonElement(line).jsonObject
                val method = obj.getValue("method").jsonPrimitive.content
                method to obj.getValue("result").jsonObject.getValue("result").jsonObject
            }.toMap()
        }
    }

    // A client against the fake server replaying these recordings: the server, the client and the
    // scope that owns them, so a test stops all three in its finally.
    private fun harness(recordings: Map<String, JsonObject>): Triple<FakeOrcaServer, RemoteOrcaClient, CoroutineScope> {
        val server = FakeOrcaServer(generateX25519KeyPair(), recordings)
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        return Triple(server, client, scope)
    }

    @Test
    fun `the client folds the recorded listings into a snapshot`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings())
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            val snapshot = runBlocking { withTimeout(TIMEOUT_MS) { client.snapshot.first() } }
            assertTrue("the snapshot carried no project", snapshot.projects.isNotEmpty())
            assertTrue("the snapshot carried no worktree", snapshot.worktrees.isNotEmpty())
            assertTrue("the snapshot carried no agent", snapshot.agents.isNotEmpty())
            val projectIds = snapshot.projects.map { it.id }.toSet()
            snapshot.worktrees.forEach {
                assertTrue("worktree ${it.id} joins no project", it.projectId in projectIds)
            }
            val worktreeIds = snapshot.worktrees.map { it.id }.toSet()
            snapshot.agents.forEach {
                assertTrue("agent ${it.sessionId} joins no worktree", it.worktreeId in worktreeIds)
            }
            snapshot.projects.forEach {
                assertTrue("project ${it.id} carried ${it.color}", it.color.matches(COLOR))
            }
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the installed agents carry the models of their catalog`() {
        val (server, client, scope) = harness(loadRecordings())
        try {
            val collecting = scope.launch { client.snapshot.collect { } }
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    client.connection.first { it.state == ConnectionState.CONNECTED }
                    val emissions = client.installedAgents.toList()
                    assertEquals(2, emissions.size)
                    assertTrue("the first emission carried no models", emissions.first().all { it.models.isEmpty() })
                    val claude = emissions.last().single { it.type == "claude" }
                    assertEquals(
                        listOf(ModelOption("claude-opus-5-5", "Opus 5.5"), ModelOption("claude-sonnet-5-5", "Sonnet 5.5")),
                        claude.models,
                    )
                }
            }
            collecting.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a listing in progress is settled by one waiting read`() {
        val recordings = (loadRecordings() - "agentSession.modelCatalog") + mapOf(
            "agentSession.agents" to json.parseToJsonElement(
                """{"agents":[{"agent":"claude","capabilities":{"mcpServers":true}}]}"""
            ).jsonObject,
        )
        val server = FakeOrcaServer(
            generateX25519KeyPair(),
            recordings,
            sequences = mapOf(
                "agentSession.modelCatalog" to listOf(
                    json.parseToJsonElement("""{"origin":"probe","listingInProgress":true}""").jsonObject,
                    json.parseToJsonElement(
                        """{"origin":"probe","models":[{"id":"claude-opus-5-5","label":"Opus 5.5","isDefault":true,"efforts":[]}]}"""
                    ).jsonObject,
                )
            ),
        )
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            val collecting = scope.launch { client.snapshot.collect { } }
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    client.connection.first { it.state == ConnectionState.CONNECTED }
                    val emissions = client.installedAgents.toList()
                    val claude = emissions.last().single { it.type == "claude" }
                    assertEquals(listOf(ModelOption("claude-opus-5-5", "Opus 5.5")), claude.models)
                    assertEquals(2, server.requestCount("agentSession.modelCatalog"))
                    assertEquals(true, server.lastParams("agentSession.modelCatalog")?.boolean("waitForListing"))
                }
            }
            collecting.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a refused catalog leaves the types and no models`() {
        val (server, client, scope) = harness(loadRecordings() - "agentSession.modelCatalog")
        try {
            val collecting = scope.launch { client.snapshot.collect { } }
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    client.connection.first { it.state == ConnectionState.CONNECTED }
                    val emissions = client.installedAgents.toList()
                    assertEquals(2, emissions.size)
                    assertTrue("the second emission carried no agent", emissions.last().isNotEmpty())
                    assertTrue("the models stayed empty after the refusal", emissions.last().all { it.models.isEmpty() })
                }
            }
            collecting.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    // The panes of the two terminal agents the recorded agent.list names, one live and one whose
    // process exited with an error: the join the fold makes, end to end over the wire.
    private fun terminalPanes() = json.parseToJsonElement(
        """{"terminals":[
            {"handle":"term_live","tabId":"cfb9c5c6-1552-bf2b-18c5-1dafbe52e537",
             "leafId":"bee4670c-b466-fbb2-2556-682c16a218c6","connected":true,"writable":true},
            {"handle":"term_dead","tabId":"d59e2d84-5d3b-3091-d0cb-32ae61a106c4",
             "leafId":"e407b395-8332-b968-6c2c-a992a2b8ace1","connected":false,"writable":false,
             "exitCause":{"kind":"exited","exitCode":1}}]}"""
    ).jsonObject

    @Test
    fun `the recorded terminal agents take their states from the panes they join`() {
        val recordings = loadRecordings() + ("terminal.list" to terminalPanes())
        val (server, client, scope) = harness(recordings)
        try {
            val snapshot = runBlocking { withTimeout(TIMEOUT_MS) { client.snapshot.first() } }
            val bySession = snapshot.agents.associateBy { it.sessionId }
            val live = bySession["22cfd4f3-e8ec-483b-922d-69023b491363"]
            val dead = bySession["c6d1b712-f044-4cd6-86c1-284d9f75e88c"]
            assertEquals(AgentKind.TERMINAL, live?.kind)
            assertEquals(AgentState.RUNNING, live?.state)
            // The pane's process exited with a code: the agent errored, whatever Orca reported.
            assertEquals(AgentState.ERROR, dead?.state)
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a terminal agent's conversation reads its transcript instead of refusing`() {
        val recordings = loadRecordings() + ("terminal.list" to terminalPanes())
        val (server, client, scope) = harness(recordings)
        try {
            val snapshot = runBlocking { withTimeout(TIMEOUT_MS) { client.snapshot.first() } }
            val terminal = snapshot.agents.first { it.kind == AgentKind.TERMINAL }
            val event = runBlocking {
                withTimeout(TIMEOUT_MS) { client.conversation(terminal.sessionId).first() }
            }
            assertTrue("the conversation emitted ${event::class}", event is ConversationEvent.Snapshot)
            // The read addresses the agent by its session id and asks Orca's own maximum, so a
            // replay keyed by method name alone cannot hide a wrong id or limit.
            val params = checkNotNull(server.lastParams("agent.read"))
            assertEquals(terminal.sessionId, params["id"]?.jsonPrimitive?.content)
            assertEquals("100", params["limit"]?.jsonPrimitive?.content)
            val items = (event as ConversationEvent.Snapshot).items
            // The recorded agent.read answers nine entries, every one a message; six of them carry a
            // tool call, which Dorsal shows as a card of its own, so fifteen items come out.
            assertEquals(15, items.size)
            assertEquals(9, items.count { it is Message })
            assertEquals(6, items.count { it is ToolCall })
            assertTrue(items.filterIsInstance<ToolCall>().all { it.name in setOf("Bash", "Edit") })
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a host outside the supported versions ends at failed with a clear reason`() {
        val recordings = loadRecordings() + ("status.get" to JsonObject(mapOf("runtimeProtocolVersion" to JsonPrimitive(4))))
        val server = FakeOrcaServer(generateX25519KeyPair(), recordings)
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            val failed = runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.FAILED } }
            }
            assertTrue("the reason says: ${failed.reason}", failed.reason!!.contains("protocol version 4"))
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a lost host reconnects with the backoff`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings())
        val url = server.start(connections = 2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
            }
            server.stop()
            val reconnecting = runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.RECONNECTING } }
            }
            assertTrue("the reason says: ${reconnecting.reason}", reconnecting.reason!!.contains("retrying"))
            collected.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the fleet subscription drives the fold`() {
        val streams = mapOf(
            "session.tabs.subscribeAll" to listOf(
                JsonObject(mapOf("type" to JsonPrimitive("census"), "tabs" to JsonArray(emptyList()))),
                JsonObject(mapOf("type" to JsonPrimitive("updated"), "tabId" to JsonPrimitive("tab-1"))),
                JsonObject(mapOf("type" to JsonPrimitive("updated"), "tabId" to JsonPrimitive("tab-2"))),
            )
        )
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings(), streams)
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            // The snapshot flow lives as long as its collector: first() would tear the connection
            // down after the first emission, so a standing collector keeps the signals folding.
            val firstSnapshot = MutableStateFlow<FleetSnapshot?>(null)
            val collected = scope.launch { client.snapshot.collect { firstSnapshot.value = it } }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                withTimeout(TIMEOUT_MS) { while (firstSnapshot.value == null) kotlinx.coroutines.delay(50) }
                assertTrue("the snapshot carried no project", checkNotNull(firstSnapshot.value).projects.isNotEmpty())
                // Every frame of the subscription re-reads the listings: the initial fold plus one
                // per signal, so the count passes the initial fold alone once the subscription exists.
                withTimeout(TIMEOUT_MS) {
                    while (server.requestCount("repo.list") < 3) {
                        kotlinx.coroutines.delay(50)
                    }
                }
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the tabs subscription is replayed after a reconnect`() {
        val streams = mapOf(
            "session.tabs.subscribeAll" to listOf(
                JsonObject(mapOf("type" to JsonPrimitive("census"), "tabs" to JsonArray(emptyList())))
            )
        )
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings(), streams)
        val url = server.start(connections = 2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                withTimeout(TIMEOUT_MS) {
                    while (server.requestCount("session.tabs.subscribeAll") < 1) {
                        kotlinx.coroutines.delay(50)
                    }
                }
                server.dropConnections()
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.RECONNECTING } }
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                withTimeout(TIMEOUT_MS) {
                    while (server.requestCount("session.tabs.subscribeAll") < 2) {
                        kotlinx.coroutines.delay(50)
                    }
                }
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the conversation folds the subscribe stream into its events`() {
        val frame = json.parseToJsonElement(
            """{"type":"snapshot","sessionId":"s1","fence":1,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"i1","revision":1,"sequence":1,"observedAt":1000,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"Fix the tests"}]}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        ).jsonObject
        val streams = mapOf("agentSession.subscribe" to listOf(frame))
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings(), streams)
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope
        )
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val event = withTimeout(TIMEOUT_MS) { client.conversation("s1").first() }
                val snapshot = event as io.lakio.dorsal.domain.ConversationEvent.Snapshot
                assertEquals(1, snapshot.items.size)
                val message = snapshot.items[0] as io.lakio.dorsal.domain.Message
                assertEquals("Fix the tests", message.text)
                assertEquals(io.lakio.dorsal.domain.Role.USER, message.role)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the cached fleet stands in stale while the connection is down`() {
        val file = File(temp.root, "snapshot.json")
        file.writeText(json.encodeToString(FleetSnapshot.serializer(), cachedFleet()))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", "ws://127.0.0.1:1/", Base64.getEncoder().encodeToString(ByteArray(32)), null, null),
            vault,
            scope,
            SnapshotCache(file, scope, debounceMs = 50),
        )
        try {
            val snapshot = runBlocking { withTimeout(TIMEOUT_MS) { client.snapshot.first() } }
            assertTrue("the cached fleet must stand marked stale", snapshot.stale)
            assertEquals("cached-1", snapshot.projects.single().id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the fold clears the stale mark and feeds the cache`() {
        val file = File(temp.root, "snapshot.json")
        file.writeText(json.encodeToString(FleetSnapshot.serializer(), cachedFleet()))
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings())
        val url = server.start(connections = 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope,
            SnapshotCache(file, scope, debounceMs = 50),
        )
        try {
            val emissions = mutableListOf<FleetSnapshot>()
            val collected = scope.launch { client.snapshot.collect { emissions += it } }
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    while (emissions.none { !it.stale }) kotlinx.coroutines.delay(50)
                }
                assertTrue("the live fold carried no project", emissions.first { !it.stale }.projects.isNotEmpty())
                // The debounced write replaced the cached fleet with the live one.
                withTimeout(TIMEOUT_MS) {
                    while (file.readText().contains("cached-1")) kotlinx.coroutines.delay(50)
                }
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the fleet stands stale when the connection drops`() {
        val server = FakeOrcaServer(generateX25519KeyPair(), loadRecordings())
        val url = server.start(connections = 2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault,
            scope,
        )
        try {
            val emissions = mutableListOf<FleetSnapshot>()
            val collected = scope.launch { client.snapshot.collect { emissions += it } }
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    while (emissions.none { !it.stale }) kotlinx.coroutines.delay(50)
                }
                server.dropConnections()
                // The dropped connection marks the fleet stale until the reconnect folds a real one.
                withTimeout(TIMEOUT_MS) {
                    while (emissions.none { it.stale }) kotlinx.coroutines.delay(50)
                }
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    private fun cachedFleet() = FleetSnapshot(
        projects = listOf(Project("cached-1", "Cached", null, "main", "#123456", null, false, false)),
        worktrees = emptyList(),
        agents = emptyList(),
    )

    @Test
    fun `the backoff doubles from 500ms and caps at 60s`() {
        assertEquals(500L, backoffMillis(0))
        assertEquals(1000L, backoffMillis(1))
        assertEquals(16_000L, backoffMillis(5))
        assertEquals(60_000L, backoffMillis(8))
        assertEquals(60_000L, backoffMillis(30))
    }

    private companion object {
        const val INSTANCE_ID = "inst-1"
        const val TIMEOUT_MS = 30_000L
        val COLOR = Regex("^#[0-9A-Fa-f]{6}$")
        val FINGERPRINT = Regex("^[0-9a-f]{64}$")
    }
}
