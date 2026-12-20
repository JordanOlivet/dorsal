package io.lakio.dorsal.data.remote

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.integration.FakeOrcaServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The shared harness of the remote client's integration tests (ADR-007): the in-process fake Orca
// server replays the sanitized recordings — the listings of 2026-12-19 and the git shapes the
// 2026-12-20 probe added — and the client talks to it over a real WebSocket, so a test stops
// server, client and scope in its finally. Extracted when the git tests outgrew
// RemoteOrcaClientWritesTest (R-2.5); RemoteOrcaClientTest keeps its own copies for now.

private val harnessJson = Json { ignoreUnknownKeys = true }

internal const val INSTANCE_ID = "inst-1"
internal const val TIMEOUT_MS = 30_000L

/** The recorded exchanges by method: the fixture's result, the inner one, unknown fields ignored. */
internal fun loadRecordings(): Map<String, JsonObject> {
    val stream = checkNotNull(object {}.javaClass.classLoader?.getResourceAsStream("spike/exchanges.jsonl")) {
        "the recorded fixture is missing from the test resources"
    }
    return stream.bufferedReader().use { reader ->
        reader.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
            val obj = harnessJson.parseToJsonElement(line).jsonObject
            val method = obj.getValue("method").jsonPrimitive.content
            method to obj.getValue("result").jsonObject.getValue("result").jsonObject
        }.toMap()
    }
}

// A client against the fake server replaying these recordings: the server, the client and the
// scope that owns them, so a test stops all three in its finally.
internal fun harness(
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
