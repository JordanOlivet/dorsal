package io.lakio.dorsal.protocol.spike

import io.lakio.dorsal.protocol.e2ee.E2EECipher
import io.lakio.dorsal.protocol.e2ee.E2EEPayloadKind
import io.lakio.dorsal.protocol.e2ee.E2EEStream
import io.lakio.dorsal.protocol.e2ee.authWithDeviceToken
import io.lakio.dorsal.protocol.e2ee.authenticatedMatches
import io.lakio.dorsal.protocol.e2ee.boxBeforeSharedSecret
import io.lakio.dorsal.protocol.e2ee.buildHello
import io.lakio.dorsal.protocol.e2ee.deriveSessionKeys
import io.lakio.dorsal.protocol.e2ee.encodeTranscript
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.e2ee.parseAuthenticated
import io.lakio.dorsal.protocol.e2ee.parseHello
import io.lakio.dorsal.protocol.e2ee.parseReady
import io.lakio.dorsal.protocol.e2ee.validateHandshake
import io.lakio.dorsal.protocol.pairing.PairCode
import io.lakio.dorsal.protocol.pairing.parsePairingLink
import io.lakio.dorsal.protocol.rpc.RpcCorrelator
import io.lakio.dorsal.protocol.rpc.encodeRequest
import io.lakio.dorsal.protocol.rpc.parseResponse
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

// The R-1.5 probe (docs/PROTOCOL.md section 8): which subscription carries the fleet's state changes.
// Skipped unless DORSAL_SPIKE=1. It subscribes to both candidates on one connection, launches one
// throwaway chat agent on a fresh worktree, logs which stream carries the state change and the shape
// of its frames, then removes the worktree and revokes the pairing. Diagnostic like the spike's
// probes: it logs rather than asserts, and the cleanup runs in a finally block.
class FleetSubscriptionProbeTest {

    @Serializable
    private data class OfferEnvelope(val id: String, val ok: Boolean, val result: OfferResult)

    @Serializable
    private data class OfferResult(val pairingUrl: String, val endpoint: String, val deviceId: String)

    private class ProbeSession(
        val client: OkHttpClient,
        val webSocket: WebSocket,
        val stream: E2EEStream,
        val inbox: LinkedBlockingQueue<Any>,
        val correlator: RpcCorrelator,
        val queues: ConcurrentHashMap<String, LinkedBlockingQueue<String>>,
    ) {
        fun close() {
            webSocket.close(1000, "probe done")
            client.dispatcher.executorService.shutdown()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `subscribe both candidates and watch a throwaway launch`() {
        assumeTrue(
            System.getenv("DORSAL_SPIKE") == "1",
            "the probe needs DORSAL_SPIKE=1 and a running Orca"
        )

        val offer = json.decodeFromString<OfferEnvelope>(runOrca("pair", "--mobile", "--json"))
        val code = parsePairingLink(offer.result.pairingUrl) ?: fail("the pairing link does not parse")
        log("paired device ${offer.result.deviceId} at ${code.endpoint}")
        var worktreeId: String? = null
        try {
            val session = openSession(code)
            log("status.get: ${call(session, "status.get", JsonObject(emptyMap())).toString().take(300)}")
            // The structured-session methods and the chat launch are gated on the client capabilities
            // the phone declares after the auth (docs/PROTOCOL.md section 5): an empty list was refused.
            call(
                session,
                "runtime.clientCapabilities.update",
                JsonObject(
                    mapOf(
                        "clientCapabilities" to
                            JsonArray(listOf(JsonPrimitive(CAPABILITY), JsonPrimitive(LAUNCH_CAPABILITY))),
                    )
                )
            )
            log("capabilities declared: $CAPABILITY and $LAUNCH_CAPABILITY")
            val statusId = subscribe(session, "agentSession.subscribeStatus", JsonObject(emptyMap()))
            val tabsId = subscribe(session, "session.tabs.subscribeAll", JsonObject(emptyMap()))
            observe(session, CENSUS_WAIT_MS)
            drain(session, statusId, "subscribeStatus census")
            drain(session, tabsId, "tabs census")

            val launched = call(session, "agent.launch", launchParams(firstRepoIdFrom(session)))
            worktreeId = worktreeIdOf(launched)
            log("launch result: ${launched.toString().take(400)}")
            observe(session, LAUNCH_WAIT_MS)
            drain(session, statusId, "subscribeStatus after launch")
            drain(session, tabsId, "tabs after launch")

            val removed = worktreeId?.let {
                // The RPC selector does not resolve the workspace-suffixed id the launch names
                // (selector_not_found, live 2026-12-19); the CLI removes the entry by the same id.
                runOrca("worktree", "rm", "--worktree", "id:$it")
            }
            log("worktree rm: ${removed?.take(160) ?: "no worktree id in the launch result"}")
            session.close()
        } finally {
            runOrca("pair", "revoke", offer.result.deviceId)
            log("pairing revoked for device ${offer.result.deviceId}")
        }
    }

    // The repo the throwaway agent launches in: the first one the host lists.
    private fun firstRepoIdFrom(session: ProbeSession): String {
        val result = call(session, "repo.list", JsonObject(emptyMap()))
        val id = result.jsonObject["repos"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("id")?.toString()?.trim('"')
        return id ?: fail("repo.list carried no repo")
    }

    private fun launchParams(repoId: String): JsonObject = JsonObject(
        mapOf(
            "agent" to JsonPrimitive("claude"),
            "target" to JsonObject(
                mapOf(
                    "kind" to JsonPrimitive("create-worktree"),
                    "create" to JsonObject(mapOf("repo" to JsonPrimitive(repoId))),
                )
            ),
            "prompt" to JsonObject(
                mapOf(
                    "text" to JsonPrimitive("Reply with the single word ok."),
                    "delivery" to JsonPrimitive("submit"),
                )
            ),
        )
    )

    // The worktree the launch created, by whichever id field the host carries.
    private fun worktreeIdOf(result: JsonElement): String? {
        val fields = result.jsonObject
        for (field in listOf("worktreeId", "worktree", "id")) {
            val value = fields[field]?.toString()?.trim('"')
            if (value != null && value.isNotBlank()) return value
        }
        return null
    }

    // One connection: the hello and the ready in clear, the handshake validated against the pinned
    // host key, the session keys derived, and the first sealed frame the auth with the pairing token.
    private fun openSession(code: PairCode): ProbeSession {
        val keyPair = generateX25519KeyPair()
        val clientNonce = randomBytes(32)
        val helloText = buildHello(keyPair.publicKey, clientNonce)
        val helloWire = parseHello(helloText) ?: fail("the built hello does not parse")
        val inbox = LinkedBlockingQueue<Any>()
        val client = OkHttpClient()
        val webSocket = client.newWebSocket(
            Request.Builder().url(code.endpoint).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    inbox.add(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    inbox.add(bytes)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    inbox.add(FailureMarker.of(t.message ?: "unknown failure"))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    inbox.add(FailureMarker.of("closing $code $reason"))
                }
            }
        )
        webSocket.send(helloText)
        val ready = parseReady(awaitFrame(inbox) as? String ?: fail("no ready frame")) ?: fail("the ready does not parse")
        val handshake = validateHandshake(
            helloWire, ready, Base64.getDecoder().decode(code.publicKeyB64)
        ) ?: fail("the handshake was rejected")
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
        val authFrame = stream.seal(
            authWithDeviceToken(sessionKeys.transcriptHash, code.deviceToken).toByteArray(),
            E2EEPayloadKind.TEXT
        )
        webSocket.send(Base64.getEncoder().encodeToString(authFrame))
        val firstFrame = openSealed(stream, awaitFrame(inbox)) ?: fail("no authenticated frame")
        val authenticated = parseAuthenticated(firstFrame) ?: fail("the authenticated frame does not parse")
        if (!authenticatedMatches(authenticated, sessionKeys.transcriptHash)) fail("the authenticated hash differs")
        log("handshake and auth ok, cipher $cipher")
        return ProbeSession(client, webSocket, stream, inbox, RpcCorrelator(), ConcurrentHashMap())
    }

    // A subscription: the request id is registered, and every frame reusing it lands in its queue.
    private fun subscribe(session: ProbeSession, method: String, params: JsonObject): String {
        val id = session.correlator.nextRequestId()
        session.queues[id] = LinkedBlockingQueue()
        send(session, id, method, params)
        return id
    }

    // One request answered on the same connection: the frames that are not its answer are routed to
    // their subscription queues, so a subscription never starves a call.
    private fun call(session: ProbeSession, method: String, params: JsonObject): kotlinx.serialization.json.JsonElement {
        val id = session.correlator.nextRequestId()
        send(session, id, method, params)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CALL_TIMEOUT_SECONDS)
        while (System.nanoTime() < deadline) {
            val text = openSealed(session.stream, session.inbox.poll(250, TimeUnit.MILLISECONDS)) ?: continue
            val response = parseResponse(text) ?: continue
            val queue = session.queues[response.id]
            if (queue != null) {
                queue.add(text)
                continue
            }
            if (response.id == id) {
                if (!response.ok) fail("$method failed: ${response.error?.code} ${response.error?.message}")
                return response.result ?: JsonObject(emptyMap())
            }
            log("unrouted response ${response.id}: ${text.take(160)}")
        }
        fail("no answer to $method")
    }

    private fun send(session: ProbeSession, id: String, method: String, params: JsonObject) {
        val frame = session.stream.seal(
            encodeRequest(id, method, params).toByteArray(), E2EEPayloadKind.TEXT
        )
        val sent = session.webSocket.send(Base64.getEncoder().encodeToString(frame))
        if (!sent) fail("the websocket refused the $method frame")
    }

    // The read loop of an observation window: every sealed frame is routed or logged, nothing waits.
    private fun observe(session: ProbeSession, millis: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)
        while (System.nanoTime() < deadline) {
            val frame = session.inbox.poll(200, TimeUnit.MILLISECONDS) ?: continue
            val text = openSealed(session.stream, frame) ?: continue
            val response = parseResponse(text)
            val queue = response?.let { session.queues[it.id] }
            if (queue != null) queue.add(text) else log("frame without queue: ${text.take(160)}")
        }
    }

    private fun drain(session: ProbeSession, id: String, label: String) {
        val queue = session.queues[id] ?: return
        val frames = queue.toList()
        log("$label: ${frames.size} frames")
        frames.take(FRAMES_TO_LOG).forEach { log("  $label frame: ${it.take(220)}") }
    }

    private fun openSealed(stream: E2EEStream, frame: Any?): String? {
        if (frame == null) return null
        val bytes = when (frame) {
            is String -> {
                if (frame.startsWith(FailureMarker.PREFIX)) {
                    log("websocket failed: ${frame.removePrefix(FailureMarker.PREFIX)}")
                    return null
                }
                Base64.getDecoder().decode(frame)
            }
            is ByteString -> frame.toByteArray()
            else -> return null
        }
        val payload = stream.open(bytes, E2EEPayloadKind.TEXT)
            ?: stream.open(bytes, E2EEPayloadKind.BINARY)
        return payload?.toString(Charsets.UTF_8)
    }

    private fun awaitFrame(inbox: LinkedBlockingQueue<Any>): Any? {
        val frame = inbox.poll(FRAME_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: fail("timeout waiting for a frame")
        if (frame is String && frame.startsWith(FailureMarker.PREFIX)) {
            fail("the websocket failed: ${frame.removePrefix(FailureMarker.PREFIX)}")
        }
        return frame
    }

    // The Orca CLI on this machine, through cmd.exe on Windows.
    private fun runOrca(vararg args: String): String {
        val process = ProcessBuilder(listOf("cmd.exe", "/c", "orca") + args)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        val exit = process.waitFor()
        if (exit != 0) fail("orca ${args.joinToString(" ")} exited $exit: ${output.take(400)}")
        return output
    }

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also { SecureRandom().nextBytes(it) }

    private fun log(message: String) {
        println("[probe] $message")
    }

    private fun fail(message: String): Nothing = throw AssertionError(message)

    private companion object {
        // The capabilities the host gates the structured sessions and the launch on.
        const val CAPABILITY = "agent-session.structured.v1"
        const val LAUNCH_CAPABILITY = "agent.launch.v2"
        const val FRAME_TIMEOUT_SECONDS = 15L
        const val CALL_TIMEOUT_SECONDS = 20L
        const val CENSUS_WAIT_MS = 4000L
        const val LAUNCH_WAIT_MS = 30000L
        const val FRAMES_TO_LOG = 6
    }

    private object FailureMarker {
        const val PREFIX = "probe-failure:"
        fun of(message: String): String = "$PREFIX$message"
    }
}
