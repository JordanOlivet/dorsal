package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.integration.FakeOrcaServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The integration level of the remote client (ADR-007): the whole client — handshake, auth, the
// version check, the capabilities and the listings — driven against the in-process fake Orca server
// replaying the recorded exchanges, so it runs in CI with no device and no live Orca.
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
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault
        )
        try {
            val snapshot = runBlocking { withTimeout(TIMEOUT_MS) { client.snapshot.first() } }
            assertTrue(snapshot.projects.isNotEmpty(), "the snapshot carried no project")
            assertTrue(snapshot.worktrees.isNotEmpty(), "the snapshot carried no worktree")
            assertTrue(snapshot.agents.isNotEmpty(), "the snapshot carried no agent")
            val projectIds = snapshot.projects.map { it.id }.toSet()
            snapshot.worktrees.forEach { assertTrue(it.projectId in projectIds, "worktree ${it.id} joins no project") }
            val worktreeIds = snapshot.worktrees.map { it.id }.toSet()
            snapshot.agents.forEach { assertTrue(it.worktreeId in worktreeIds, "agent ${it.sessionId} joins no worktree") }
            snapshot.projects.forEach { assertTrue(it.color.matches(COLOR), "project ${it.id} carried ${it.color}") }
        } finally {
            server.stop()
        }
    }

    @Test
    fun `a host outside the supported versions is refused with a clear message`() {
        val recordings = loadRecordings() + (
            "status.get" to JsonObject(mapOf("runtimeProtocolVersion" to JsonPrimitive(4)))
            )
        val server = FakeOrcaServer(generateX25519KeyPair(), recordings)
        val url = server.start(connections = 1)
        val vault = FakeCredentialVault()
        vault.putToken(INSTANCE_ID, "integration-test-token")
        val client = RemoteOrcaClient(
            Instance(INSTANCE_ID, "Desk", url, server.desktopPublicKeyB64, null, null),
            vault
        )
        try {
            val error = assertThrows(OrcaRemoteException::class.java) {
                runBlocking { withTimeout(TIMEOUT_MS) { client.snapshot.first() } }
            }
            assertTrue(error.message!!.contains("protocol version 4"), "the message says: ${error.message}")
        } finally {
            server.stop()
        }
    }

    private companion object {
        const val INSTANCE_ID = "inst-1"
        const val TIMEOUT_MS = 30_000L
        val COLOR = Regex("^#[0-9A-Fa-f]{6}$")
    }
}
