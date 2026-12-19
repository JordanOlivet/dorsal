package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.integration.FakeOrcaServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The integration level of the remote client (ADR-007): the whole client — handshake, auth, the
// version check, the capabilities, the listings, the connection state and the reconnect — driven
// against the in-process fake Orca server replaying the recorded exchanges, so it runs in CI with
// no device and no live Orca. Robolectric because the client logs through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class RemoteOrcaClientTest {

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
    fun `a send carries the mutation envelope with the conversation's fence`() {
        val frame = json.parseToJsonElement(
            """{"type":"snapshot","sessionId":"s1","fence":7,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"i1","revision":1,"sequence":1,"observedAt":1000,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"Fix the tests"}]}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        ).jsonObject
        val streams = mapOf("agentSession.subscribe" to listOf(frame))
        val recordings = loadRecordings() + (
            "agentSession.send" to JsonObject(
                mapOf(
                    "ok" to JsonPrimitive(true),
                    "replayed" to JsonPrimitive(false),
                    "fence" to JsonPrimitive(8),
                    "cursor" to JsonObject(emptyMap()),
                    "value" to JsonObject(emptyMap()),
                )
            )
            )
        val server = FakeOrcaServer(generateX25519KeyPair(), recordings, streams)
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
                client.conversation("s1").first()
                client.send("s1", "hi")
                val params = checkNotNull(server.lastParams("agentSession.send"))
                val envelope = checkNotNull(params["envelope"]).jsonObject
                assertEquals("7", envelope["expectedRuntimeFence"]?.jsonPrimitive?.content)
                assertTrue(
                    envelope["clientOperationId"]?.jsonPrimitive?.content?.isNotBlank() == true
                )
                assertTrue(envelope["payloadFingerprint"]?.jsonPrimitive?.content?.matches(FINGERPRINT) == true)
                val blocks = checkNotNull((checkNotNull(params["body"]).jsonObject["blocks"]) as JsonArray)
                assertEquals("hi", blocks[0].jsonObject["text"]?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a refused write fails with the host's words`() {
        val recordings = loadRecordings() + (
            "agentSession.send" to JsonObject(
                mapOf(
                    "ok" to JsonPrimitive(false),
                    "refusal" to JsonObject(
                        mapOf(
                            "code" to JsonPrimitive("agent_session_not_found"),
                            "message" to JsonPrimitive("the session is gone"),
                        )
                    ),
                )
            )
            )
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
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val error = assertThrows(OrcaRemoteException::class.java) {
                    runBlocking { client.send("s1", "hi") }
                }
                assertTrue(error.message!!.contains("the session is gone"))
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the changes flow reads git status and git diff per file`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to JsonObject(
                mapOf(
                    "files" to JsonArray(
                        listOf(
                            JsonObject(
                                mapOf(
                                    "path" to JsonPrimitive("src/a.kt"),
                                    "status" to JsonPrimitive("modified"),
                                    "additions" to JsonPrimitive(1),
                                    "deletions" to JsonPrimitive(1),
                                )
                            )
                        )
                    )
                )
            ),
            "git.diff" to JsonObject(mapOf("diff" to JsonPrimitive("@@ -1 +1 @@\n-old\n+new"))),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(1, changes.size)
                assertEquals("src/a.kt", changes[0].path)
                assertEquals(io.lakio.dorsal.domain.ChangeStatus.MODIFIED, changes[0].status)
                assertEquals("@@ -1 +1 @@\n-old\n+new", changes[0].patch)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the commit stages the changed files, commits and pushes`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to JsonObject(
                mapOf(
                    "files" to JsonArray(
                        listOf(JsonObject(mapOf("path" to JsonPrimitive("src/a.kt"), "status" to JsonPrimitive("modified"))))
                    )
                )
            ),
            "git.stage" to JsonObject(emptyMap()),
            "git.commit" to JsonObject(emptyMap()),
            "git.push" to JsonObject(emptyMap()),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                client.commitAndPush("w1", "the message")
                assertEquals(1, server.requestCount("git.stage"))
                assertEquals(1, server.requestCount("git.commit"))
                assertEquals(1, server.requestCount("git.push"))
                assertEquals("the message", server.lastParams("git.commit")?.get("message")?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the clone reads the default parent and answers the repo id`() {
        val recordings = loadRecordings() + mapOf(
            "repo.defaultCreateParent" to JsonObject(mapOf("defaultParent" to JsonPrimitive("/repos"))),
            "repo.clone" to JsonObject(
                mapOf("repo" to JsonObject(mapOf("id" to JsonPrimitive("r1"), "displayName" to JsonPrimitive("r"))))
            ),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                assertEquals("r1", client.cloneProject("https://github.com/o/r"))
                assertEquals("/repos", server.lastParams("repo.clone")?.get("destination")?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the launch answers the session id the receipt names`() {
        val recordings = loadRecordings() + mapOf(
            "agent.launch" to JsonObject(
                mapOf(
                    "outcome" to JsonPrimitive("started"),
                    "worktreeId" to JsonPrimitive("w9"),
                    "receipt" to JsonObject(mapOf("sessionId" to JsonPrimitive("s9"))),
                )
            ),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val spec = io.lakio.dorsal.domain.AgentLaunch(
                    projectId = "p1",
                    baseBranch = "main",
                    kind = io.lakio.dorsal.domain.AgentKind.CHAT,
                    agentType = "claude",
                    model = null,
                    prompt = "go",
                )
                assertEquals("s9", client.launch(spec))
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the rename reaches repo update with the display name`() {
        val recordings = loadRecordings() + ("repo.update" to JsonObject(emptyMap()))
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                client.renameProject("p1", "The new name")
                val params = checkNotNull(server.lastParams("repo.update"))
                val updates = checkNotNull(params["updates"]).jsonObject
                assertEquals("The new name", updates["displayName"]?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    // The harness the write tests share: the fake server, the client and its scope, ready to collect.
    private fun harness(
        recordings: Map<String, JsonObject>,
    ): Triple<FakeOrcaServer, RemoteOrcaClient, CoroutineScope> {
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
