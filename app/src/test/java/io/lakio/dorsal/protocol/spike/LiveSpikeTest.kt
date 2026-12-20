package io.lakio.dorsal.protocol.spike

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
import io.lakio.dorsal.protocol.e2ee.E2EECipher
import io.lakio.dorsal.protocol.rpc.RpcCorrelator
import io.lakio.dorsal.protocol.rpc.encodeRequest
import io.lakio.dorsal.protocol.rpc.parseResponse
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

// The live spike of R-1.7 (docs/PROTOCOL.md, docs/journal/2026-12-19-R-1.7.md): skipped unless
// DORSAL_SPIKE=1, because CI has no Orca. It pairs a test device with the Orca of this machine,
// runs the handshake and the listing calls, records the exchanges with the credentials scrubbed,
// exchanges the ticket, registers a device key, reconnects with it, and revokes the pairing — the
// cleanup the user asked for runs in a finally block. The file also carries the R-2.5 probe, the
// read-only recording of the git.status and git.diff shapes (docs/journal/2026-12-20-R-2.5.md).
class LiveSpikeTest {

    @Serializable
    private data class OfferEnvelope(val id: String, val ok: Boolean, val result: OfferResult)

    @Serializable
    private data class OfferResult(val pairingUrl: String, val endpoint: String, val deviceId: String)

    @Serializable
    private data class PairCode(
        val v: Int,
        val endpoint: String,
        val deviceToken: String,
        val publicKeyB64: String,
        val pairedDeviceId: String
    )

    private data class RecordedExchange(val method: String, val params: String, val result: String)

    private class SpikeSession(
        val client: OkHttpClient,
        val webSocket: WebSocket,
        val stream: E2EEStream,
        val inbox: LinkedBlockingQueue<Any>,
        val correlator: RpcCorrelator,
        val transcriptHash: ByteArray
    ) {
        fun close() {
            webSocket.close(1000, "spike done")
            client.dispatcher.executorService.shutdown()
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val recorded = mutableListOf<RecordedExchange>()
    private val secrets = mutableListOf<String>()

    @Test
    fun `pair with the live orca, handshake, list and record`() {
        assumeTrue(
            System.getenv("DORSAL_SPIKE") == "1",
            "the live spike needs DORSAL_SPIKE=1 and a running Orca"
        )

        val offer = json.decodeFromString<OfferEnvelope>(runOrca("pair", "--mobile", "--json"))
        val deviceId = offer.result.deviceId
        log("pairing offer for device $deviceId")
        try {
            // The decode sits inside the try: a failure here still reaches the revoke, no orphan pairing.
            val code = decodePairCode(offer.result.pairingUrl)
            secrets.add(code.deviceToken)
            log("pairedDeviceId ${code.pairedDeviceId} at ${code.endpoint}")
            val session = openSession(code) { transcriptHash ->
                authWithDeviceToken(transcriptHash, code.deviceToken)
            }
            call(session, "status.get", JsonObject(emptyMap()))
            call(
                session,
                "runtime.clientCapabilities.update",
                JsonObject(mapOf("clientCapabilities" to JsonArray(emptyList())))
            )
            call(session, "repo.list", JsonObject(emptyMap()))
            call(session, "worktree.list", JsonObject(emptyMap()))
            val agents = call(session, "agent.list", JsonObject(emptyMap()))
            val firstTerminal = firstTerminalAgent(agents)
            if (firstTerminal != null) {
                log("first terminal agent $firstTerminal")
                call(session, "agent.show", JsonObject(mapOf("id" to JsonPrimitive(firstTerminal))))
                call(
                    session,
                    "agent.read",
                    JsonObject(mapOf("id" to JsonPrimitive(firstTerminal), "limit" to JsonPrimitive(20)))
                )
            } else {
                log("no terminal agent to show or read; those points stay not verified")
            }

            // The ticket exchange and the device key, then a second connection authenticated by the
            // device key instead of the pairing token. Registering the key forks a key-only device
            // row and the response names it; the reconnect authenticates as that fork, because the
            // token row keeps no key of its own.
            val newToken = randomHex(32)
            secrets.add(newToken)
            call(session, "pairing.exchangeTicket", JsonObject(mapOf("deviceToken" to JsonPrimitive(newToken))))
            val deviceSecret = randomBytes(32)
            val devicePublic = Ed25519PrivateKeyParameters(deviceSecret).generatePublicKey().encoded
            val proof = deviceProof(session.transcriptHash, deviceSecret, "register")
            val registered = call(
                session,
                "pairing.registerDeviceKey",
                JsonObject(
                    mapOf(
                        "devicePublicKeyB64" to JsonPrimitive(Base64.getEncoder().encodeToString(devicePublic)),
                        "deviceProofB64" to JsonPrimitive(Base64.getEncoder().encodeToString(proof)),
                        "deviceLabel" to JsonPrimitive("dorsal-spike")
                    )
                )
            )
            val keyedDeviceId = registered.jsonObject["deviceId"]?.jsonPrimitive?.content
                ?: fail("registerDeviceKey returned no deviceId")
            log("device key registered on the forked device $keyedDeviceId")
            session.close()
            log("first connection closed")

            val second = openSession(code) { transcriptHash ->
                authWithDeviceKey(transcriptHash, keyedDeviceId, deviceSecret)
            }
            call(second, "repo.list", JsonObject(emptyMap()))
            second.close()
            log("second connection authenticated by the device key")
        } finally {
            runOrca("pair", "revoke", deviceId)
            log("pairing revoked for device $deviceId")
        }
        writeRecordings()
    }

    // The R-1.7 diagnostic probe: after a successful handshake and auth, five random frames go to
    // the host. Five consecutive decrypt failures close the socket with 4003 (the host channel's
    // trackDecryptFailure), so a close proves the frames reach the decryption stage, and no close
    // proves they never get there.
    @Test
    fun `five garbage frames after auth probe the host channel`() {
        assumeTrue(
            System.getenv("DORSAL_SPIKE") == "1",
            "the live spike needs DORSAL_SPIKE=1 and a running Orca"
        )

        val offer = json.decodeFromString<OfferEnvelope>(runOrca("pair", "--mobile", "--json"))
        val deviceId = offer.result.deviceId
        log("probe pairing for device $deviceId")
        try {
            val code = decodePairCode(offer.result.pairingUrl)
            secrets.add(code.deviceToken)
            log("probe endpoint ${code.endpoint}")
            val session = openSession(code) { transcriptHash ->
                authWithDeviceToken(transcriptHash, code.deviceToken)
            }
            for (index in 0 until 5) {
                val sent = session.webSocket.send(
                    Base64.getEncoder().encodeToString(randomBytes(60))
                )
                log("probe frame $index, sent=$sent")
            }
            val frame = session.inbox.poll(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            when (frame) {
                null -> log("probe result: no frame and no close in ${PROBE_TIMEOUT_SECONDS}s")
                is String -> log("probe result: text frame ${frame.take(160)}")
                is ByteString -> log("probe result: binary frame ${frame.size} bytes")
                else -> log("probe result: ${frame.javaClass.simpleName} $frame")
            }
            session.close()
        } finally {
            runOrca("pair", "revoke", deviceId)
            log("probe pairing revoked for device $deviceId")
        }
    }

    // The second R-1.7 probe: four garbage frames leave the host at four decrypt failures and its
    // inbound counter untouched; a status.get at counter 1 then either fails as the fifth (a 4003
    // close, so its frame is malformed for the host) or opens and resets the failures (a reply, or
    // silence with no close, so the frame opens and the reply is lost on the host's send side).
    @Test
    fun `four garbage frames then status get discriminate decrypt from dispatch`() {
        assumeTrue(
            System.getenv("DORSAL_SPIKE") == "1",
            "the live spike needs DORSAL_SPIKE=1 and a running Orca"
        )

        val offer = json.decodeFromString<OfferEnvelope>(runOrca("pair", "--mobile", "--json"))
        val deviceId = offer.result.deviceId
        log("probe2 pairing for device $deviceId")
        try {
            val code = decodePairCode(offer.result.pairingUrl)
            secrets.add(code.deviceToken)
            log("probe2 endpoint ${code.endpoint}")
            val session = openSession(code) { transcriptHash ->
                authWithDeviceToken(transcriptHash, code.deviceToken)
            }
            for (index in 0 until 4) {
                val sent = session.webSocket.send(
                    Base64.getEncoder().encodeToString(randomBytes(60))
                )
                log("probe2 garbage $index, sent=$sent")
            }
            val id = session.correlator.nextRequestId()
            val request = session.stream.seal(
                encodeRequest(id, "status.get", JsonObject(emptyMap())).toByteArray(),
                E2EEPayloadKind.TEXT
            )
            log("probe2 status.get at counter 1, sent=${session.webSocket.send(Base64.getEncoder().encodeToString(request))}")
            val frame = session.inbox.poll(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            when (frame) {
                null -> log("probe2 result: no close and no reply — status.get opened, the reply was lost")
                is String -> log("probe2 result: text frame ${frame.take(200)}")
                is ByteString -> log("probe2 result: binary frame ${frame.size} bytes")
                else -> log("probe2 result: ${frame.javaClass.simpleName} $frame")
            }
            session.close()
        } finally {
            runOrca("pair", "revoke", deviceId)
            log("probe2 pairing revoked for device $deviceId")
        }
    }

    // The R-2.5 probe (docs/PROTOCOL.md section 8's first line): the live shapes of git.status and
    // git.diff, recorded for the integration fixtures. Read-only — it lists the worktrees, reads
    // each one's status with line stats, and reads the diff of the first entry of each distinct
    // status and area, with the exact params the adjusted parser sends: the bare worktree id, the
    // staging area as staged, and oldPath on a staged rename. The pairing is revoked in the
    // finally, as the other probes' are.
    @Test
    fun `record the live shapes of git status and git diff`() {
        assumeTrue(
            System.getenv("DORSAL_SPIKE") == "1",
            "the live spike needs DORSAL_SPIKE=1 and a running Orca"
        )

        val offer = json.decodeFromString<OfferEnvelope>(runOrca("pair", "--mobile", "--json"))
        val deviceId = offer.result.deviceId
        log("git probe: pairing offer for device $deviceId")
        try {
            val code = decodePairCode(offer.result.pairingUrl)
            secrets.add(code.deviceToken)
            log("git probe: pairedDeviceId ${code.pairedDeviceId} at ${code.endpoint}")
            val session = openSession(code) { transcriptHash ->
                authWithDeviceToken(transcriptHash, code.deviceToken)
            }
            call(session, "status.get", JsonObject(emptyMap()))
            val worktrees = call(session, "worktree.list", JsonObject(emptyMap()))
            val ids = worktrees.jsonObject["worktrees"]?.jsonArray
                ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
                ?: emptyList()
            log("git probe: ${ids.size} worktrees to read")
            val seen = mutableSetOf<String>()
            var diffs = 0
            for (id in ids) {
                if (diffs >= MAX_DIFFS) break
                val status = callTolerant(
                    session,
                    "git.status",
                    JsonObject(mapOf(
                        "worktree" to JsonPrimitive(id),
                        "includeLineStats" to JsonPrimitive(true),
                    ))
                ) ?: continue
                val entries = status["entries"] as? JsonArray ?: continue
                log("git probe: git.status for $id carries ${entries.size} entries")
                for (element in entries) {
                    if (diffs >= MAX_DIFFS) break
                    val entry = element as? JsonObject ?: continue
                    val path = entry["path"]?.jsonPrimitive?.content ?: continue
                    val statusValue = entry["status"]?.jsonPrimitive?.content ?: "?"
                    val area = entry["area"]?.jsonPrimitive?.content
                    if (!seen.add("$statusValue/$area")) continue
                    val staged = area == "staged"
                    val params = buildMap {
                        put("worktree", JsonPrimitive(id))
                        put("filePath", JsonPrimitive(path))
                        put("staged", JsonPrimitive(staged))
                        if (staged) {
                            entry["oldPath"]?.jsonPrimitive?.content
                                ?.let { put("oldPath", JsonPrimitive(it)) }
                        }
                    }
                    callTolerant(session, "git.diff", JsonObject(params))
                    diffs += 1
                }
            }
            session.close()
            log("git probe: $diffs diffs read over the worktrees")
        } finally {
            runOrca("pair", "revoke", deviceId)
            log("git probe: pairing revoked for device $deviceId")
        }
        writeRecordings()
    }

    // A call whose host error is evidence, not a probe failure: the raw answer is logged, the ok
    // ones are recorded for the fixtures, and the result is returned — null on a refusal.
    private fun callTolerant(session: SpikeSession, method: String, params: JsonObject): JsonObject? {
        val id = session.correlator.nextRequestId()
        val request = session.stream.seal(
            encodeRequest(id, method, params).toByteArray(),
            E2EEPayloadKind.TEXT
        )
        log("sending $method, sent=${session.webSocket.send(Base64.getEncoder().encodeToString(request))}")
        val text = openSealedJson(session.stream, session.inbox)
        val response = parseResponse(text) ?: fail("unparsable response to $method")
        if (response.ok) {
            recorded.add(RecordedExchange(method, scrub(params.toString()), scrub(text)))
            log("$method ok: ${truncateForLog(text)}")
            return response.result ?: JsonObject(emptyMap())
        }
        log("$method refused: ${response.error?.code} ${response.error?.message}: ${truncateForLog(text)}")
        return null
    }

    private fun truncateForLog(text: String): String =
        if (text.length <= LOG_LIMIT) text else "${text.take(LOG_LIMIT)}... (${text.length} chars)"

    // One connection: the hello and the ready in clear, the handshake validated against the pinned
    // host key, the session keys derived, and the first sealed frame the auth.
    private fun openSession(code: PairCode, auth: (ByteArray) -> String): SpikeSession {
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
                    log("recv text frame, ${text.length} chars")
                    inbox.add(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    log("recv binary frame, ${bytes.size} bytes")
                    inbox.add(bytes)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    log("websocket failure: ${t.message}")
                    inbox.add(FailureMarker.of(t.message ?: "unknown failure"))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    log("websocket closing: $code $reason")
                    inbox.add(FailureMarker.of("closing $code $reason"))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    log("websocket closed: $code $reason")
                }
            }
        )
        webSocket.send(helloText)
        val ready = parseReady(awaitText(inbox)) ?: fail("no ready frame")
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
        val authFrame = stream.seal(auth(sessionKeys.transcriptHash).toByteArray(), E2EEPayloadKind.TEXT)
        // The host's channel reads text-kind sealed frames as base64 in a text message, and
        // binary-kind frames as raw binary messages.
        log(
            "sending the auth frame, ${authFrame.size} bytes, " +
                "sent=${webSocket.send(Base64.getEncoder().encodeToString(authFrame))}"
        )
        val firstFrame = openSealedJson(stream, inbox)
        val authenticated = parseAuthenticated(firstFrame)
            // The host seals an e2ee_error frame before closing on a failed auth; log its code.
            ?: fail("no authenticated frame; the host sealed: ${scrub(firstFrame)}")
        if (!authenticatedMatches(authenticated, sessionKeys.transcriptHash)) {
            fail("the authenticated hash differs from ours")
        }
        log("handshake and auth ok, cipher $cipher")
        return SpikeSession(client, webSocket, stream, inbox, RpcCorrelator(), sessionKeys.transcriptHash)
    }

    // One RPC call: seal the request, open the response, record the exchange with the credentials
    // scrubbed, and stop on a host error.
    private fun call(session: SpikeSession, method: String, params: JsonObject): JsonElement {
        val id = session.correlator.nextRequestId()
        val request = session.stream.seal(
            encodeRequest(id, method, params).toByteArray(),
            E2EEPayloadKind.TEXT
        )
        log("sending $method, sent=${session.webSocket.send(Base64.getEncoder().encodeToString(request))}")
        val text = openSealedJson(session.stream, session.inbox)
        val response = parseResponse(text) ?: fail("unparsable response to $method")
        // The params carry the exchanged ticket, so they are scrubbed like the response.
        recorded.add(RecordedExchange(method, scrub(params.toString()), scrub(json.encodeToString(response))))
        log("$method ok")
        if (!response.ok) {
            fail("$method failed: ${response.error?.code} ${response.error?.message}")
        }
        return response.result ?: JsonObject(emptyMap())
    }

    // The next sealed frame as its JSON text: the stream opens it with the text kind, or the
    // binary one when the host seals its payloads that way.
    // The next sealed frame as its JSON text: a text message carries the base64 of a text-kind
    // frame, a binary message carries a binary-kind frame.
    private fun openSealedJson(stream: E2EEStream, inbox: LinkedBlockingQueue<Any>): String {
        val frame = inbox.poll(FRAME_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: fail("timeout waiting for a frame")
        val bytes = when (frame) {
            is String -> {
                if (frame.startsWith(FailureMarker.PREFIX)) {
                    fail("the websocket failed: ${frame.removePrefix(FailureMarker.PREFIX)}")
                }
                Base64.getDecoder().decode(frame)
            }
            is ByteString -> frame.toByteArray()
            else -> fail("unexpected frame of ${frame.javaClass.simpleName}")
        }
        val payload = stream.open(bytes, E2EEPayloadKind.TEXT)
            ?: stream.open(bytes, E2EEPayloadKind.BINARY)
            ?: fail("a frame did not open")
        return String(payload, Charsets.UTF_8)
    }

    private fun awaitText(inbox: LinkedBlockingQueue<Any>): String {
        val frame = inbox.poll(FRAME_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: fail("timeout waiting for a frame")
        if (frame !is String) fail("expected a text frame, got ${frame.javaClass.simpleName}")
        if (frame.startsWith(FailureMarker.PREFIX)) {
            fail("the websocket failed: ${frame.removePrefix(FailureMarker.PREFIX)}")
        }
        return frame
    }

    // The first terminal agent of a listing, by whichever id field the host carries.
    private fun firstTerminalAgent(agents: JsonElement): String? {
        val list = agents.jsonObject["agents"]?.jsonArray ?: return null
        for (element in list) {
            val agent = element.jsonObject
            if (agent["kind"]?.jsonPrimitive?.content != "terminal") continue
            for (field in listOf("id", "orcaSessionId", "sessionId")) {
                val value = agent[field]?.jsonPrimitive?.content
                if (value != null) return value
            }
        }
        return null
    }

    private fun decodePairCode(pairingUrl: String): PairCode {
        val encoded = pairingUrl.substringAfter("code=")
        val decoded = String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        return json.decodeFromString<PairCode>(decoded)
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

    private fun writeRecordings() {
        val file = File("build/spike-exchanges.jsonl")
        file.parentFile?.mkdirs()
        file.writeText(
            recorded.joinToString("\n") { """{"method":"${it.method}","params":${it.params},"result":${it.result}}""" }
        )
        log("recorded ${recorded.size} exchanges in ${file.path}")
    }

    // The credentials never reach the recordings: the pairing token and the exchanged token are
    // replaced by a marker.
    private fun scrub(text: String): String =
        secrets.fold(text) { current, secret -> current.replace(secret, "<scrubbed>") }

    private fun log(message: String) {
        println("[spike] $message")
    }

    private fun fail(message: String): Nothing = throw AssertionError(message)

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also { SecureRandom().nextBytes(it) }

    private fun randomHex(bytes: Int): String =
        randomBytes(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val FRAME_TIMEOUT_SECONDS = 15L
        const val PROBE_TIMEOUT_SECONDS = 12L
        const val MAX_DIFFS = 4
        const val LOG_LIMIT = 1_500
    }

    private object FailureMarker {
        const val PREFIX = "spike-failure:"
        fun of(message: String): String = "$PREFIX$message"
    }
}
