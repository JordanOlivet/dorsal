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
import org.junit.internal.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.shadows.ShadowLog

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

// The diagnosis of the flaky family (R-2.7): the route logs why its reader ended — "the frame
// reader ended: <reason>" — through android.util.Log, which Robolectric records in the ShadowLog
// and never prints, so a CI red run showed the lost exception alone. This rule dumps the logs
// recorded during the test into the failure message, and the drop gets named: the websocket
// closing, the websocket failing, or the exception that ended the reader. The dump is a snapshot
// at the catch: logs recorded after the test method throws — a teardown after it — are not in it.
// It named the family's drop because the reader logged why it ended before it ended the calls.
class RecordedLogsRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                ShadowLog.clear()
                try {
                    base.evaluate()
                } catch (failure: Throwable) {
                    // An assumption's skip is not a failure: it stands as it is, and the logs of a
                    // skipped test are no one's business.
                    if (failure is AssumptionViolatedException) throw failure
                    val logs = ShadowLog.getLogs().joinToString("\n") { item ->
                        "[${item.tag}] ${item.msg}" + item.throwable?.let { " — ${it.message}" }.orEmpty()
                    }
                    throw AssertionError("the test failed; the android logs recorded beside it:\n$logs", failure)
                }
            }
        }
}
