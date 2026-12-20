package io.lakio.dorsal.protocol.integration

import io.lakio.dorsal.protocol.e2ee.E2EE_VERSION
import io.lakio.dorsal.protocol.e2ee.E2EEAuthenticatedWire
import io.lakio.dorsal.protocol.e2ee.E2EEAuthWire
import io.lakio.dorsal.protocol.e2ee.E2EECipher
import io.lakio.dorsal.protocol.e2ee.E2EEDirection
import io.lakio.dorsal.protocol.e2ee.E2EEErrorBody
import io.lakio.dorsal.protocol.e2ee.E2EEErrorWire
import io.lakio.dorsal.protocol.e2ee.E2EEPayloadKind
import io.lakio.dorsal.protocol.e2ee.E2EEReadyWire
import io.lakio.dorsal.protocol.e2ee.E2EESelectionWire
import io.lakio.dorsal.protocol.e2ee.SessionKeys
import io.lakio.dorsal.protocol.e2ee.X25519KeyPair
import io.lakio.dorsal.protocol.e2ee.boxBeforeSharedSecret
import io.lakio.dorsal.protocol.e2ee.deriveSessionKeys
import io.lakio.dorsal.protocol.e2ee.encodeTranscript
import io.lakio.dorsal.protocol.e2ee.openFrame
import io.lakio.dorsal.protocol.e2ee.parseHello
import io.lakio.dorsal.protocol.e2ee.sealFrame
import io.lakio.dorsal.protocol.e2ee.validateHandshake
import io.lakio.dorsal.protocol.e2ee.verifyDeviceProof
import io.lakio.dorsal.protocol.rpc.RpcError
import io.lakio.dorsal.protocol.rpc.RpcResponse
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

// The host side of the remote protocol, in-process (ADR-007): it performs the v2 handshake the
// way Orca's desktop session does — the desktop keypair, the ready selecting a cipher the hello
// offered with a preference for aes-256-gcm, the transcript, the session keys — authenticates the
// client and replays the recorded exchanges, so the integration level runs in CI with no device
// and no live Orca. Only text-kind frames are served: every recorded exchange is one, and the
// binary kind needs no host logic the listings exercise.

class FakeOrcaServer(
    private val desktopKeyPair: X25519KeyPair,
    private val recorded: Map<String, JsonObject>,
    // The scripted subscription streams, by method: every frame answers the subscribe request with
    // its id, the first at once and the rest after it, as the live host streams a census then the
    // updates. Hand-written shapes (the D.7 decision): the client re-reads the listings on any of
    // them, so the frames' contents carry no weight beyond their arrival.
    private val streams: Map<String, List<JsonObject>> = emptyMap(),
    // The scripted answer sequences, by method: the nth call answers the nth result, the last
    // repeating. A host whose answer moves under a repeat read — a listing that settles between
    // the client's two reads — needs it; a plain recording answers the same result every call.
    private val sequences: Map<String, List<JsonObject>> = emptyMap(),
    // The code the sealed rejection carries. The live host names the device when the rejection is
    // about one; the test sets it to walk the client's rule table against the connection.
    private val authRejectionCode: String = "bad_auth",
    // The silent host of the timeout tests: it takes the websocket and never answers the hello, so
    // the client's handshake waits its timeout instead of meeting a ready frame.
    private val silentHello: Boolean = false
) {
    private val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }

    // The device keys registered over the connections, by the fork id a registerDeviceKey
    // response names: a later connection signs in with one of them.
    private val registeredDeviceKeys = mutableMapOf<String, String>()

    // The live connections, for the test drop: a reconnect test needs the host to close a socket
    // while the server stays up, which a stop() cannot do.
    private val activeConnections = mutableListOf<Connection>()

    private val requestCounts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val lastParamsByMethod = java.util.concurrent.ConcurrentHashMap<String, JsonObject>()

    val desktopPublicKeyB64: String = Base64.getEncoder().encodeToString(desktopKeyPair.publicKey)

    fun start(connections: Int): String {
        repeat(connections) {
            val connection = Connection()
            activeConnections += connection
            server.enqueue(MockResponse().withWebSocketUpgrade(connection))
        }
        server.start()
        return "ws://127.0.0.1:${server.port}/"
    }

    fun stop() {
        server.shutdown()
    }

    // Close every live connection the server still holds, leaving the server up: the client sees a
    // closing socket and reconnects onto the next enqueued upgrade.
    fun dropConnections() {
        activeConnections.forEach { it.webSocket?.close(1001, "the test drops the connection") }
    }

    fun requestCount(method: String): Int =
        requestCounts[method]?.get() ?: 0

    // The params of the last request of a method, for the tests that read what the client sent.
    fun lastParams(method: String): JsonObject? = lastParamsByMethod[method]

    private inner class Connection : WebSocketListener() {
        private var session: Session? = null
        var webSocket: WebSocket? = null

        override fun onMessage(webSocket: WebSocket, text: String) {
            this.webSocket = webSocket
            val current = session
            if (current == null) {
                handleHello(webSocket, text)
            } else {
                handleSealedFrame(webSocket, current, text)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            // A closed test connection is the end of it; nothing to answer on a dead socket.
        }

        // Answer the client's close so the handshake completes and the server can shut down.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
        }

        private fun handleHello(webSocket: WebSocket, text: String) {
            if (silentHello) return
            val hello = parseHello(text)
            if (hello == null) {
                webSocket.close(4001, "Invalid handshake")
                return
            }
            val offered = hello.capabilities.ciphers
            val selected = when {
                // Orca's rule: no offer, the default cipher, unselected on the wire.
                offered == null -> null
                "aes-256-gcm" in offered -> E2EECipher.AES_256_GCM
                "xsalsa20-poly1305" in offered -> E2EECipher.XSALSA20_POLY1305
                else -> {
                    webSocket.close(4001, "No usable cipher")
                    return
                }
            }
            val desktopNonce = randomBytes(32)
            val ready = E2EEReadyWire(
                type = "e2ee_ready",
                v = E2EE_VERSION,
                desktopPublicKeyB64 = desktopPublicKeyB64,
                clientNonceB64 = hello.clientNonceB64,
                desktopNonceB64 = Base64.getEncoder().encodeToString(desktopNonce),
                selection = E2EESelectionWire(
                    framing = 2,
                    payloadKinds = listOf("text", "binary"),
                    cipher = selected?.wireName()
                ),
                context = hello.context
            )
            webSocket.send(json.encodeToString(ready))
            val handshake = validateHandshake(hello, ready, desktopKeyPair.publicKey)
            if (handshake == null) {
                webSocket.close(4001, "Handshake rejected")
                return
            }
            val keys = deriveSessionKeys(
                boxBeforeSharedSecret(desktopKeyPair.secretKey, handshake.clientPublicKey),
                encodeTranscript(handshake),
                handshake.clientNonce,
                handshake.desktopNonce
            )
            session = Session(keys, selected ?: E2EECipher.XSALSA20_POLY1305)
        }

        private fun handleSealedFrame(webSocket: WebSocket, session: Session, text: String) {
            val frame = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
            if (frame == null) {
                webSocket.close(4003, "Undecodable frame")
                return
            }
            val payload = openFrame(
                frame, session.keys.mobileToDesktopKey, session.keys.sessionId,
                E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT,
                session.receiveCounter, session.cipher
            )
            if (payload == null) {
                webSocket.close(4003, "Decryption failed")
                return
            }
            session.receiveCounter++
            val request = runCatching {
                json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject
            }.getOrNull()
            if (request == null) {
                webSocket.close(4001, "Invalid request")
                return
            }
            when (request["type"]?.jsonPrimitive?.content) {
                "e2ee_auth" -> handleAuth(webSocket, session, request)
                else -> handleRpc(webSocket, session, request)
            }
        }

        private fun handleAuth(webSocket: WebSocket, session: Session, request: JsonObject) {
            val auth = runCatching { json.decodeFromJsonElement(E2EEAuthWire.serializer(), request) }.getOrNull()
            if (auth == null) {
                webSocket.close(4001, "Invalid auth")
                return
            }
            if (auth.transcriptHashB64 != Base64.getEncoder().encodeToString(session.keys.transcriptHash)) {
                webSocket.close(4001, "Transcript mismatch")
                return
            }
            val accepted = when {
                // The fake host binds no token: the recording carries none.
                auth.deviceToken != null -> true
                auth.deviceId != null && auth.deviceProofB64 != null -> {
                    val publicKeyB64 = registeredDeviceKeys[auth.deviceId]
                    publicKeyB64 != null &&
                        verifyDeviceProof(
                            session.keys.transcriptHash,
                            Base64.getDecoder().decode(publicKeyB64),
                            Base64.getDecoder().decode(auth.deviceProofB64),
                            "auth"
                        )
                }
                else -> false
            }
            if (!accepted) {
                // The live host seals the rejection before closing it (mobile-e2ee-auth-validation.ts),
                // so a client reads the code instead of meeting a closed socket (docs/PROTOCOL.md 3.4).
                sealAndSend(
                    webSocket,
                    session,
                    json.encodeToString(E2EEErrorWire("e2ee_error", E2EEErrorBody(authRejectionCode)))
                )
                webSocket.close(4001, "Invalid e2ee_auth")
                return
            }
            val authenticated = json.encodeToString(
                E2EEAuthenticatedWire(
                    type = "e2ee_authenticated",
                    v = E2EE_VERSION,
                    transcriptHashB64 = Base64.getEncoder().encodeToString(session.keys.transcriptHash)
                )
            )
            sealAndSend(webSocket, session, authenticated)
        }

        private fun handleRpc(webSocket: WebSocket, session: Session, request: JsonObject) {
            val id = request["id"]?.jsonPrimitive?.content
            val method = request["method"]?.jsonPrimitive?.content
            if (id == null || method == null) {
                webSocket.close(4001, "Invalid request")
                return
            }
            // The count of this call, taken from the increment itself: a scripted sequence indexes
            // on it, and a re-read could hand two concurrent calls the same answer.
            val call = requestCounts.computeIfAbsent(method) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
            lastParamsByMethod[method] = request["params"]?.jsonObject ?: JsonObject(emptyMap())
            val stream = streams[method]
            if (stream != null) {
                // A subscription: every scripted frame answers with the request id, marked streaming
                // as the live host marks them (docs/PROTOCOL.md section 4).
                for (frame in stream) {
                    val response = RpcResponse(id = id, ok = true, result = frame, streaming = true)
                    sealAndSend(webSocket, session, json.encodeToString(response))
                }
                return
            }
            val scripted = sequences[method]
            val result = if (scripted != null && scripted.isNotEmpty()) {
                scripted[(call - 1).coerceIn(0, scripted.lastIndex)]
            } else {
                recorded[method]
            }
            if (method == "pairing.registerDeviceKey" && result != null) {
                // Capture the key this request registers, under the fork the response names.
                val forkId = result["deviceId"]?.jsonPrimitive?.content
                val publicKey = request["params"]?.jsonObject?.get("devicePublicKeyB64")?.jsonPrimitive?.content
                if (forkId != null && publicKey != null) {
                    registeredDeviceKeys[forkId] = publicKey
                }
            }
            val response = if (result == null) {
                RpcResponse(id = id, ok = false, error = RpcError("method_not_found", "Unknown method $method"))
            } else {
                RpcResponse(id = id, ok = true, result = result)
            }
            sealAndSend(webSocket, session, json.encodeToString(response))
        }

        private fun sealAndSend(webSocket: WebSocket, session: Session, plaintext: String) {
            val frame = sealFrame(
                plaintext.toByteArray(Charsets.UTF_8), session.keys.desktopToMobileKey, session.keys.sessionId,
                E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.TEXT, session.sendCounter, session.cipher
            )
            session.sendCounter++
            webSocket.send(Base64.getEncoder().encodeToString(frame))
        }
    }

    private class Session(val keys: SessionKeys, val cipher: E2EECipher) {
        var receiveCounter = 0L
        var sendCounter = 0L
    }

    private fun E2EECipher.wireName(): String = when (this) {
        E2EECipher.AES_256_GCM -> "aes-256-gcm"
        E2EECipher.XSALSA20_POLY1305 -> "xsalsa20-poly1305"
    }

    private fun randomBytes(count: Int): ByteArray =
        ByteArray(count).also { SecureRandom().nextBytes(it) }
}
