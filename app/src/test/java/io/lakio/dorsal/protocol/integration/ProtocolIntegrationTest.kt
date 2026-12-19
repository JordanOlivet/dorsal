package io.lakio.dorsal.protocol.integration

import io.lakio.dorsal.protocol.e2ee.E2EECipher
import io.lakio.dorsal.protocol.e2ee.E2EEPayloadKind
import io.lakio.dorsal.protocol.e2ee.E2EEStream
import io.lakio.dorsal.protocol.e2ee.authWithDeviceKey
import io.lakio.dorsal.protocol.e2ee.authWithDeviceToken
import io.lakio.dorsal.protocol.e2ee.authenticatedMatches
import io.lakio.dorsal.protocol.e2ee.boxBeforeSharedSecret
import io.lakio.dorsal.protocol.e2ee.buildHello
import io.lakio.dorsal.protocol.e2ee.deriveSessionKeys
import io.lakio.dorsal.protocol.e2ee.deviceProof
import io.lakio.dorsal.protocol.e2ee.encodeTranscript
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.e2ee.parseAuthenticated
import io.lakio.dorsal.protocol.e2ee.parseHello
import io.lakio.dorsal.protocol.e2ee.parseReady
import io.lakio.dorsal.protocol.e2ee.validateHandshake
import io.lakio.dorsal.protocol.rpc.RpcCorrelator
import io.lakio.dorsal.protocol.rpc.RpcResponse
import io.lakio.dorsal.protocol.rpc.encodeRequest
import io.lakio.dorsal.protocol.rpc.parseResponse
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The integration level (ADR-007): the protocol stack — hello, ready, the validation against the
// pinned host key, the auth, the sealed stream, the RPC envelope — driven against the in-process
// fake Orca server, which replays the exchanges the live spike recorded on 2026-12-19 from Orca
// 1.4.313 (the fixture, scrubbed, at src/test/resources/spike). It runs in CI inside
// testDebugUnitTest, with no device and no live Orca.

class ProtocolIntegrationTest {

    private val json = Json { ignoreUnknownKeys = true }

    private data class Recording(val method: String, val params: JsonObject, val result: JsonObject)

    private class ClientSession(
        val webSocket: WebSocket,
        val stream: E2EEStream,
        val inbox: LinkedBlockingQueue<Any>,
        val correlator: RpcCorrelator,
        val transcriptHash: ByteArray,
        val cipher: E2EECipher
    ) {
        fun close() {
            webSocket.close(1000, "integration done")
        }
    }

    @Test
    fun `the stack replays the recorded exchanges against the fake orca`() {
        val recordings = loadRecordings()
        // The fake server answers per method: a method recorded twice must carry the same result,
        // or the replay would silently answer the second call with the first one's data.
        for ((method, group) in recordings.groupBy { it.method }) {
            if (group.size > 1) {
                assertEquals(1, group.map { it.result }.toSet().size, "the recordings disagree about $method")
            }
        }
        val recorded = recordings.associateBy { it.method }.mapValues { it.value.result }
        val desktop = generateX25519KeyPair()
        val server = FakeOrcaServer(desktop, recorded)
        val url = server.start(connections = 2)
        val client = OkHttpClient()
        try {
            val deviceSecret = randomBytes(32)
            val devicePublic = Ed25519PrivateKeyParameters(deviceSecret).generatePublicKey().encoded
            val session = connect(client, url, desktop.publicKey) { transcriptHash ->
                authWithDeviceToken(transcriptHash, "integration-test-token")
            }
            assertEquals(E2EECipher.AES_256_GCM, session.cipher, "the fake host prefers GCM as the live one does")

            var registeredForkId: String? = null
            for (recording in recordings) {
                if (recording.method == "pairing.registerDeviceKey") {
                    // Fresh params: the registration binds this run's device key, not the
                    // recording's ephemeral one; the fake host captures it under the fork the
                    // replayed response names.
                    val params = JsonObject(
                        mapOf(
                            "devicePublicKeyB64" to JsonPrimitive(Base64.getEncoder().encodeToString(devicePublic)),
                            "deviceProofB64" to JsonPrimitive(
                                Base64.getEncoder().encodeToString(
                                    deviceProof(session.transcriptHash, deviceSecret, "register")
                                )
                            ),
                            "deviceLabel" to JsonPrimitive("integration-test")
                        )
                    )
                    val response = call(session, recording.method, params)
                    assertTrue(response.ok, "registerDeviceKey failed: ${response.error}")
                    registeredForkId = response.result?.get("deviceId")?.jsonPrimitive?.content
                } else {
                    val response = call(session, recording.method, recording.params)
                    assertTrue(response.ok, "${recording.method} failed: ${response.error}")
                    assertEquals(recording.result, response.result, "${recording.method} differs from the recording")
                }
            }
            assertNotNull(registeredForkId, "registerDeviceKey named no fork")

            // The error path answers instead of staying silent, as the live host does.
            val unknown = call(session, "no.such.method", JsonObject(emptyMap()))
            assertFalse(unknown.ok)
            assertEquals("method_not_found", unknown.error?.code)
            session.close()

            // The second connection signs in with the registered device key and lists again.
            val forkId = checkNotNull(registeredForkId)
            val keyed = connect(client, url, desktop.publicKey) { transcriptHash ->
                authWithDeviceKey(transcriptHash, forkId, deviceSecret)
            }
            val repoList = recordings.first { it.method == "repo.list" }
            val response = call(keyed, "repo.list", repoList.params)
            assertTrue(response.ok, "repo.list over the device key failed: ${response.error}")
            assertEquals(repoList.result, response.result)
            keyed.close()
        } finally {
            client.dispatcher.executorService.shutdown()
            server.stop()
        }
    }

    private fun loadRecordings(): List<Recording> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("spike/exchanges.jsonl")) {
            "the recorded fixture is missing from the test resources"
        }
        return stream.bufferedReader().use { reader ->
            reader.lineSequence().filter { it.isNotBlank() }.map { line ->
                val obj = json.parseToJsonElement(line).jsonObject
                Recording(
                    method = obj.getValue("method").jsonPrimitive.content,
                    params = obj.getValue("params").jsonObject,
                    result = obj.getValue("result").jsonObject.getValue("result").jsonObject
                )
            }.toList()
        }
    }

    // One client connection: the hello and the ready in clear, the validation against the pinned
    // host key, the session keys, the sealed auth and the authenticated hash check.
    private fun connect(
        client: OkHttpClient,
        url: String,
        desktopPublicKey: ByteArray,
        auth: (ByteArray) -> String
    ): ClientSession {
        val keyPair = generateX25519KeyPair()
        val inbox = LinkedBlockingQueue<Any>()
        val webSocket = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    inbox.add(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    inbox.add(FailureMarker.of(t.message ?: "unknown failure"))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    inbox.add(FailureMarker.of("closing $code $reason"))
                }
            }
        )
        val helloText = buildHello(keyPair.publicKey, randomBytes(32))
        val helloWire = parseHello(helloText) ?: error("the built hello does not parse")
        webSocket.send(helloText)
        val ready = parseReady(awaitFrame(inbox)) ?: error("no ready frame")
        val handshake = validateHandshake(helloWire, ready, desktopPublicKey) ?: error("the handshake was rejected")
        val cipher = when (ready.selection.cipher) {
            "aes-256-gcm" -> E2EECipher.AES_256_GCM
            else -> E2EECipher.XSALSA20_POLY1305
        }
        val sessionKeys = deriveSessionKeys(
            boxBeforeSharedSecret(keyPair.secretKey, handshake.desktopPublicKey),
            encodeTranscript(handshake),
            handshake.clientNonce,
            handshake.desktopNonce
        )
        val stream = E2EEStream(sessionKeys, cipher)
        val authFrame = stream.seal(auth(sessionKeys.transcriptHash).toByteArray(), E2EEPayloadKind.TEXT)
        webSocket.send(Base64.getEncoder().encodeToString(authFrame))
        val authenticated = parseAuthenticated(openSealed(stream, inbox)) ?: error("no authenticated frame")
        assertTrue(authenticatedMatches(authenticated, sessionKeys.transcriptHash), "the authenticated hash differs")
        return ClientSession(webSocket, stream, inbox, RpcCorrelator(), sessionKeys.transcriptHash, cipher)
    }

    private fun call(session: ClientSession, method: String, params: JsonObject): RpcResponse {
        val id = session.correlator.nextRequestId()
        val frame = session.stream.seal(
            encodeRequest(id, method, params).toByteArray(),
            E2EEPayloadKind.TEXT
        )
        session.webSocket.send(Base64.getEncoder().encodeToString(frame))
        val response = parseResponse(openSealed(session.stream, session.inbox))
            ?: error("unparsable response to $method")
        assertEquals(id, response.id, "the response does not carry the request id")
        return response
    }

    private fun openSealed(stream: E2EEStream, inbox: LinkedBlockingQueue<Any>): String {
        val payload = stream.open(Base64.getDecoder().decode(awaitFrame(inbox)), E2EEPayloadKind.TEXT)
            ?: error("a frame did not open")
        return String(payload, Charsets.UTF_8)
    }

    private fun awaitFrame(inbox: LinkedBlockingQueue<Any>): String {
        val frame = inbox.poll(FRAME_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: error("timeout waiting for a frame")
        if (frame !is String) error("expected a text frame, got ${frame.javaClass.simpleName}")
        if (frame.startsWith(FailureMarker.PREFIX)) error("the websocket failed: $frame")
        return frame
    }

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also { SecureRandom().nextBytes(it) }

    private companion object {
        const val FRAME_TIMEOUT_SECONDS = 10L
    }

    private object FailureMarker {
        const val PREFIX = "integration-failure:"
        fun of(message: String): String = "$PREFIX$message"
    }
}
