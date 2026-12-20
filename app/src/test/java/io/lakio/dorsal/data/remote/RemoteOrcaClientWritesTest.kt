package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.integration.FakeOrcaServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The write tests of the remote client (E.7c, E.7d): the mutation envelope, the refusals and the
// git, repo and launch writes, driven against the in-process fake Orca server with the
// hand-written shapes of the D.7 decision. Robolectric because the client logs through
// android.util.Log.

@RunWith(RobolectricTestRunner::class)
class RemoteOrcaClientWritesTest {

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

    @Test
    fun `the hide stamps hiddenAt and the show clears it to null`() {
        val recordings = loadRecordings() + ("repo.update" to JsonObject(emptyMap()))
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                client.setProjectHidden("p1", true)
                val stamped = checkNotNull(server.lastParams("repo.update"))["updates"]?.jsonObject
                val moment = checkNotNull(stamped?.get("hiddenAt")?.jsonPrimitive?.content).toLong()
                assertTrue(moment > 0)
                client.setProjectHidden("p1", false)
                val cleared = checkNotNull(server.lastParams("repo.update"))["updates"]?.jsonObject
                assertTrue(cleared?.get("hiddenAt") is JsonNull)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    // The harness the write tests share: the fake server, the client and its scope, ready to collect.
    // The panes of the two terminal agents the recorded agent.list names: the live one carries the
    // handle a write addresses, the dead one an exit cause that reads as an error.
    private fun terminalPanes() = json.parseToJsonElement(
        """{"terminals":[
            {"handle":"term_live","tabId":"cfb9c5c6-1552-bf2b-18c5-1dafbe52e537",
             "leafId":"bee4670c-b466-fbb2-2556-682c16a218c6","connected":true,"writable":true},
            {"handle":"term_dead","tabId":"d59e2d84-5d3b-3091-d0cb-32ae61a106c4",
             "leafId":"e407b395-8332-b968-6c2c-a992a2b8ace1","connected":false,"writable":false,
             "exitCause":{"kind":"exited","exitCode":1}}]}"""
    ).jsonObject

    // The working terminal agent of the recorded agent.list.
    private val TERMINAL = "22cfd4f3-e8ec-483b-922d-69023b491363"

    // The answers the fake server gives the two writes the terminal tests make: a send the host
    // accepted, and a launch that started. Without one the server refuses the method as unknown.
    private fun terminalSendAccepted() = json.parseToJsonElement(
        """{"send":{"handle":"term_live","accepted":true,"bytesWritten":3}}"""
    ).jsonObject

    private fun launchStarted() = json.parseToJsonElement(
        """{"outcome":"started","worktreeId":"w9","receipt":{"sessionId":"s9"}}"""
    ).jsonObject

    // One collector of the snapshot, and the fold it completes: a terminal write reads the handle
    // the fold stored, so the write waits for the fold rather than for the connection alone.
    private fun CoroutineScope.collectingFleet(client: RemoteOrcaClient): Pair<Job, CompletableDeferred<Unit>> {
        val folded = CompletableDeferred<Unit>()
        val job = launch { client.snapshot.collect { folded.complete(Unit) } }
        return job to folded
    }

    @Test
    fun `a terminal send addresses the pane's handle and carries no envelope`() {
        val recordings = loadRecordings() + mapOf(
            "terminal.list" to terminalPanes(),
            "terminal.send" to terminalSendAccepted(),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val (collected, folded) = scope.collectingFleet(client)
            runBlocking {
                withTimeout(TIMEOUT_MS) { folded.await() }
                client.send(TERMINAL, "Yes")
                val params = checkNotNull(server.lastParams("terminal.send"))
                assertEquals("term_live", params["terminal"]?.jsonPrimitive?.content)
                assertEquals("Yes", params["text"]?.jsonPrimitive?.content)
                // The enter submits what the field holds: a terminal keeps it on its input line.
                assertEquals("true", params["enter"]?.jsonPrimitive?.content)
                assertEquals("mobile", params["client"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
                // A terminal write is not a structured mutation: no envelope around the fields.
                assertNull(params["envelope"])
                assertNull(params["sessionId"])
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a refused terminal send is the write's failure, with the reason the host gave`() {
        val recordings = loadRecordings() + mapOf(
            "terminal.list" to terminalPanes(),
            "terminal.send" to json.parseToJsonElement(
                """{"send":{"handle":"term_live","accepted":false,"bytesWritten":0,
                    "refusedReason":"the terminal is not writable"}}"""
            ).jsonObject,
        )
        val (server, client, scope) = harness(recordings)
        try {
            val (collected, folded) = scope.collectingFleet(client)
            runBlocking {
                withTimeout(TIMEOUT_MS) { folded.await() }
                val error = assertThrows(OrcaRemoteException::class.java) {
                    kotlinx.coroutines.runBlocking { client.send(TERMINAL, "Yes") }
                }
                assertEquals("the terminal is not writable", error.message)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `an interrupt signals the terminal instead of cancelling a chat`() {
        val recordings = loadRecordings() + mapOf(
            "terminal.list" to terminalPanes(),
            "terminal.send" to terminalSendAccepted(),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val (collected, folded) = scope.collectingFleet(client)
            runBlocking {
                withTimeout(TIMEOUT_MS) { folded.await() }
                client.interrupt(TERMINAL)
                val params = checkNotNull(server.lastParams("terminal.send"))
                assertEquals("term_live", params["terminal"]?.jsonPrimitive?.content)
                assertEquals("true", params["interrupt"]?.jsonPrimitive?.content)
                assertNull(params["text"])
                assertNull(server.lastParams("agentSession.cancel"))
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a terminal restart launches again in the worktree it already has`() {
        val recordings = loadRecordings() + mapOf(
            "terminal.list" to terminalPanes(),
            "agent.launch" to launchStarted(),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val (collected, folded) = scope.collectingFleet(client)
            runBlocking {
                withTimeout(TIMEOUT_MS) { folded.await() }
                client.restart(TERMINAL)
                val params = checkNotNull(server.lastParams("agent.launch"))
                val target = checkNotNull(params["target"]).jsonObject
                assertEquals("existing", target["kind"]?.jsonPrimitive?.content)
                // The worktree the agent already has, from the recorded agent.list row — not merely
                // one that is present.
                assertEquals(
                    "dc688b3c-12eb-d367-779a-694df4136db9::C:/synthetic/720992b0",
                    target["worktree"]?.jsonPrimitive?.content,
                )
                assertEquals("terminal", params["surface"]?.jsonPrimitive?.content)
                // A restart opens the agent: it carries no prompt.
                assertNull(params["prompt"])
                assertNull(server.lastParams("agentSession.continueInterrupted"))
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a launch carries the surface the screen offered`() {
        val recordings = loadRecordings() + mapOf(
            "terminal.list" to terminalPanes(),
            "agent.launch" to json.parseToJsonElement(
                """{"outcome":"started","worktreeId":"w9",
                    "receipt":{"sessionId":"s9"}}"""
            ).jsonObject,
        )
        val (server, client, scope) = harness(recordings)
        try {
            val (collected, folded) = scope.collectingFleet(client)
            runBlocking {
                withTimeout(TIMEOUT_MS) { folded.await() }
                client.launch(AgentLaunch("r1", "main", AgentKind.TERMINAL, "claude", null, "go"))
                val params = checkNotNull(server.lastParams("agent.launch"))
                assertEquals("terminal", params["surface"]?.jsonPrimitive?.content)
                assertEquals("go", params["prompt"]?.jsonObject?.get("text")?.jsonPrimitive?.content)
                client.launch(AgentLaunch("r1", "main", AgentKind.CHAT, "codex", null, "go"))
                assertEquals("chat", server.lastParams("agent.launch")?.get("surface")?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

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


    private companion object {
        const val INSTANCE_ID = "inst-1"
        const val TIMEOUT_MS = 30_000L
        val FINGERPRINT = Regex("^[0-9a-f]{64}$")
    }
}
