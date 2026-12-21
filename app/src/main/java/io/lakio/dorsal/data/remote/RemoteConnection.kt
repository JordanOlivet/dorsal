package io.lakio.dorsal.data.remote

import android.util.Log
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.e2ee.E2EECipher
import io.lakio.dorsal.protocol.e2ee.E2EEPayloadKind
import io.lakio.dorsal.protocol.e2ee.E2EEStream
import io.lakio.dorsal.protocol.e2ee.authWithDeviceKey
import io.lakio.dorsal.protocol.e2ee.authWithDeviceToken
import io.lakio.dorsal.protocol.e2ee.authenticatedMatches
import io.lakio.dorsal.protocol.e2ee.boxBeforeSharedSecret
import io.lakio.dorsal.protocol.e2ee.buildHello
import io.lakio.dorsal.protocol.e2ee.deriveSessionKeys
import io.lakio.dorsal.protocol.e2ee.encodeTranscript
import io.lakio.dorsal.protocol.e2ee.generateX25519KeyPair
import io.lakio.dorsal.protocol.e2ee.parseAuthError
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
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

// The life of the connection to a paired host (docs/ARCHITECTURE.md): the E2EE v2 handshake and the
// auth against the pinned key, the version check, the capabilities, then one reader routing every
// frame — the RPC answers to the calls waiting on their id, the subscription frames to their sinks.
// The subscriptions are registered for replay: a reconnect re-sends them with fresh ids, so the
// streams resume without the caller knowing the socket died (docs/PROTOCOL.md section 6).

/** A frame of a subscription, as its result JSON text: the caller parses what its method carries. */
class Subscription internal constructor(
    internal val method: String,
    internal val params: JsonObject,
    internal val sink: Channel<String>,
) {
    @Volatile
    internal var active: Boolean = true

    /** The frames as they arrive. */
    val frames: ReceiveChannel<String> get() = sink

    /** Stop listening: the subscription is no longer replayed and its frames are dropped. The host
     *  releases the stream when the socket closes; the unsubscribe RPC waits for a caller that
     *  proves it needs it (docs/PROTOCOL.md section 4). */
    internal fun cancel() {
        active = false
        sink.close()
    }
}

class RemoteConnection(
    private val instance: Instance,
    private val vault: CredentialVault,
    private val scope: CoroutineScope,
    // The device id the host named when Dorsal registered its key (R-2.4): the container persists it
    // on the instance, so the next connection signs in with the fork and not with the token row.
    private val onDeviceKeyRegistered: (String) -> Unit,
    // The handshake's patience: the production value, injectable so a test can watch a silent host
    // time out without waiting the fifteen seconds.
    private val handshakeTimeoutMs: Long = HANDSHAKE_TIMEOUT_MS,
) {
    // The frames of the fleet subscription: the client re-reads the listings on every one of them.
    val fleetSignals: Channel<String> = Channel(Channel.UNLIMITED)

    // The replay set: the collector thread adds to it while the supervision thread reads it, so it
    // takes the concurrent list, and a subscription's active flag is read across the two threads.
    private val subscriptions = java.util.concurrent.CopyOnWriteArrayList<Subscription>()
    private val subscriptionById = ConcurrentHashMap<String, Subscription>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<RpcResponse>>()

    private var job: Job? = null

    @Volatile
    private var live: Session? = null

    // The device id the registration named on an earlier connection of this process: it stands ahead
    // of the stored instance, whose rewrite the container runs through the callback (R-2.4). Without
    // it a reconnect presents the key against the token row's id, which the host refuses.
    @Volatile
    private var registeredDeviceId: String? = null

    init {
        // The fleet subscription the E.3 probe settled: a census, then an updated frame per change,
        // chat and terminal alike. Its frames go to the client's fold, never to a caller.
        subscriptions += Subscription(FLEET_METHOD, JsonObject(emptyMap()), fleetSignals)
    }

    // Start the connection loop: it runs until the client closes it or a fatal rejection ends it.
    // A second start while one runs is ignored: the snapshot flow has one collector in practice.
    fun start(onState: (Connection) -> Unit, onFatal: (String) -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch { supervise(onState, onFatal) }
    }

    fun close() {
        val running = job
        job = null
        running?.cancel()
        live?.close()
        live = null
        fleetSignals.close()
    }

    // One request on the live connection: the answer ends the call, a host error is fatal (it
    // answered, and a retry would answer the same), and a call on a dead connection fails loudly.
    suspend fun call(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
        val session = live ?: throw OrcaRemoteException("the connection is not live for $method")
        return callOn(session, method, params)
    }

    // Register a subscription: it joins the replay set at once, and is sent now when the connection
    // is live. The caller collects [Subscription.frames] and parses what its method carries.
    fun subscribe(method: String, params: JsonObject, sink: Channel<String> = Channel(Channel.UNLIMITED)): Subscription {
        val subscription = Subscription(method, params, sink)
        subscriptions += subscription
        val session = live
        if (session != null) sendSubscription(session, subscription)
        return subscription
    }

    private suspend fun supervise(onState: (Connection) -> Unit, onFatal: (String) -> Unit) {
        var attempt = 0
        while (true) {
            onState(Connection(ConnectionState.CONNECTING))
            try {
                coroutineScope {
                    val session = openAndHandshake()
                    live = session
                    val routing = launch { route(session) }
                    var migration: Job? = null
                    try {
                        val hostCapabilities = checkVersion(session)
                        sendCapabilities(session)
                        replaySubscriptions(session)
                        onState(Connection(ConnectionState.CONNECTED))
                        // The device-key migration runs beside the reader (R-2.4): a host that takes
                        // the socket and never answers the registration must not delay the fleet, and
                        // one that refuses it must not end the connection — the instance keeps its token.
                        migration = launch { migrate(session, hostCapabilities) }
                        // The reader ends when the socket dies; the loop below then retries.
                        routing.join()
                    } finally {
                        routing.cancel()
                        migration?.cancel()
                    }
                }
                attempt = 0
                throw OrcaRemoteException("the connection to ${instance.endpoint} ended")
            } catch (error: OrcaFatalException) {
                Log.w(TAG, "the connection to ${instance.endpoint} is fatal: ${error.message}")
                onFatal(error.message ?: "the connection failed")
                return
            } catch (error: TimeoutCancellationException) {
                // A host that accepted and never answered is a transport stall, not a rejection:
                // the timeout cancels its own scope, and the loop retries it as any failure.
                Log.w(TAG, "the connection to ${instance.endpoint} timed out; retrying", error)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Log.w(TAG, "the connection to ${instance.endpoint} failed; retrying", error)
            }
            val waitMs = backoffMillis(attempt)
            attempt++
            onState(Connection(ConnectionState.RECONNECTING, "retrying in ${waitMs}ms"))
            delay(waitMs)
        }
    }

    // One connection attempt: the websocket, the handshake against the pinned host key, the auth
    // with the stored credential. The frames before the stream exists are read directly; from the
    // authenticated frame on, the reader routes them.
    private suspend fun openAndHandshake(): Session {
        val frames = Channel<Any>(Channel.UNLIMITED)
        val client = OkHttpClient()
        val webSocket = client.newWebSocket(
            Request.Builder().url(instance.endpoint).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    frames.trySend(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    frames.trySend(bytes)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    frames.trySend(Failure(t.message ?: "the websocket failed"))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    frames.trySend(Failure("the websocket is closing: $code $reason"))
                }
            }
        )
        val opened = Session(client, webSocket, frames)
        try {
            handshake(opened, webSocket, frames)
        } catch (error: Throwable) {
            opened.close()
            throw error
        }
        return opened
    }

    // The handshake and the auth: hello and ready in clear, the session validated against the pinned
    // key, then the first sealed frame the auth with the credential the vault holds.
    private suspend fun handshake(opened: Session, webSocket: WebSocket, frames: Channel<Any>) {
        val keyPair = generateX25519KeyPair()
        val clientNonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val helloText = buildHello(keyPair.publicKey, clientNonce)
        val helloWire = parseHello(helloText) ?: throw OrcaRemoteException("the built hello does not parse")
        webSocket.send(helloText)
        val ready = parseReady(awaitText(frames)) ?: throw OrcaRemoteException("the host sent no ready frame")
        // A host key that will not decode is the instance's own corruption: no retry reads it anew.
        val hostKey = runCatching { Base64.getDecoder().decode(instance.hostKey) }.getOrNull()
            ?: throw OrcaFatalException("the instance's host key is not readable base64; pair it again")
        val handshake = validateHandshake(helloWire, ready, hostKey)
            ?: throw OrcaFatalException("the handshake was rejected: the host key or the context differs")
        val cipher = when (ready.selection.cipher) {
            // The host selected nothing: its default, unselected on the wire (docs/PROTOCOL.md section 3).
            null -> E2EECipher.XSALSA20_POLY1305
            "aes-256-gcm" -> E2EECipher.AES_256_GCM
            "xsalsa20-poly1305" -> E2EECipher.XSALSA20_POLY1305
            else -> throw OrcaFatalException(
                "the host selected cipher '${ready.selection.cipher}'; Dorsal supports aes-256-gcm and xsalsa20-poly1305"
            )
        }
        val keys = deriveSessionKeys(
            boxBeforeSharedSecret(keyPair.secretKey, handshake.desktopPublicKey),
            encodeTranscript(handshake),
            handshake.clientNonce,
            handshake.desktopNonce
        )
        val stream = E2EEStream(keys, cipher)
        // Whether this attempt signs in with a key decides what a rejection costs (R-2.4, D.3).
        val deviceKeyUsed = vault.deviceKey(instance.id) != null
        val auth = authFrame(keys.transcriptHash)
        webSocket.send(Base64.getEncoder().encodeToString(stream.seal(auth.toByteArray(), E2EEPayloadKind.TEXT)))
        // The host seals its answer like every frame after the ready: open it before parsing.
        val sealed = Base64.getDecoder().decode(awaitText(frames))
        val payload = stream.open(sealed, E2EEPayloadKind.TEXT)
            ?: throw OrcaRemoteException("the host's answer did not open")
        val answer = String(payload, Charsets.UTF_8)
        val authenticated = parseAuthenticated(answer) ?: throw authRejection(answer, deviceKeyUsed)
        if (!authenticatedMatches(authenticated, keys.transcriptHash)) {
            throw OrcaFatalException("the authenticated transcript hash differs from ours")
        }
        opened.stream = stream
        opened.transcriptHash = keys.transcriptHash
    }

    // The host seals an error frame before closing on a rejected auth (docs/PROTOCOL.md section 3.4).
    // A key it refuses is dropped from the vault, so the next attempt signs in with the pairing token
    // instead of presenting the same key forever; a device the host revoked ends the loop instead.
    private fun authRejection(answer: String, deviceKeyUsed: Boolean): Throwable {
        val code = parseAuthError(answer)?.error?.code
            ?: return OrcaRemoteException("the host answered no authenticated frame")
        return when (val rejection = classifyAuthRejection(code, deviceKeyUsed)) {
            is AuthRejection.Fatal -> {
                Log.w(TAG, "the host refused this device: $code")
                OrcaFatalException("the host refused this device: $code; pair the instance again")
            }
            is AuthRejection.Fallback -> {
                Log.w(TAG, "the host refused the device key ($code); the pairing token stands for the next attempt")
                vault.removeDeviceKey(instance.id)
                OrcaRemoteException("the host refused the device key: $code")
            }
            is AuthRejection.Retry -> {
                Log.w(TAG, "the host refused the auth ($code); the loop retries it")
                OrcaRemoteException("the host refused the auth: $code")
            }
        }
    }

    // The first sealed frame: the device key proof once the vault holds one, the token until then.
    private fun authFrame(transcriptHash: ByteArray): String {
        val deviceKey = vault.deviceKey(instance.id)
        if (deviceKey != null) {
            val deviceId = registeredDeviceId ?: instance.deviceId
                ?: throw OrcaFatalException("the instance holds a device key but no device id")
            return authWithDeviceKey(transcriptHash, deviceId, deviceKey)
        }
        return authWithDeviceToken(
            transcriptHash,
            vault.token(instance.id)
                ?: throw OrcaFatalException("the instance holds no credential; pair it again")
        )
    }

    private suspend fun checkVersion(opened: Session): List<String> {
        val status = callOn(opened, "status.get")
        val version = (status["runtimeProtocolVersion"] as? JsonPrimitive)?.content?.toIntOrNull()
            ?: throw OrcaFatalException("the host carried no protocol version in its status")
        if (version !in SUPPORTED_PROTOCOL_VERSIONS) {
            throw OrcaFatalException(
                "the Orca host speaks protocol version $version; Dorsal supports $SUPPORTED_PROTOCOL_VERSIONS"
            )
        }
        // The host's own capabilities: the device-key migration registers only where one is honoured
        // (docs/PROTOCOL.md section 5), and an absent listing reads as a host that knows none.
        return (status["capabilities"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()
    }

    // One registration attempt on this session (R-2.4). Its gates, its failures and its log are the
    // migration's own; the connection only lends it the call, the transcript and the host's word.
    private suspend fun migrate(session: Session, hostCapabilities: List<String>) {
        CredentialMigration(vault, instance.id) { deviceId ->
            registeredDeviceId = deviceId
            onDeviceKeyRegistered(deviceId)
        }.register({ method, params -> callOn(session, method, params) }, session.transcriptHash, hostCapabilities)
    }

    private suspend fun sendCapabilities(opened: Session) {
        // The host gates the structured sessions, the launch and the coherent model catalog scope
        // on these (docs/PROTOCOL.md sections 5 and 7); the official mobile client declares them too.
        callOn(
            opened,
            "runtime.clientCapabilities.update",
            JsonObject(
                mapOf(
                    "clientCapabilities" to
                        JsonArray(
                            listOf(
                                JsonPrimitive(STRUCTURED_CAPABILITY),
                                JsonPrimitive(LAUNCH_CAPABILITY),
                                JsonPrimitive(COHERENT_CATALOG_CAPABILITY),
                            )
                        )
                )
            )
        )
    }

    // The reader: every frame is opened, then routed to the call waiting on its id or to the
    // subscription holding it; a frame with no waiter is logged. The reader ends on the socket's
    // death, fails the calls waiting and closes the session; the supervision loop then retries.
    private suspend fun route(session: Session) {
        try {
            while (true) {
                val frame = session.frames.receive()
                val text = when (frame) {
                    is Failure -> throw OrcaRemoteException(frame.message)
                    is String -> openPayload(session, Base64.getDecoder().decode(frame))
                    is ByteString -> openPayload(session, frame.toByteArray())
                    else -> continue
                } ?: continue
                val response = parseResponse(text)
                if (response == null) {
                    Log.w(TAG, "a frame did not parse as an RPC response")
                    continue
                }
                val waiter = pending.remove(response.id)
                if (waiter != null) {
                    waiter.complete(response)
                    continue
                }
                val subscription = subscriptionById[response.id]
                if (subscription != null) {
                    if (!subscription.active) continue // the caller cancelled: the frames are dropped
                    if (response.ok && response.result != null) {
                        subscription.sink.trySend(response.result.toString())
                    } else {
                        Log.w(TAG, "a subscription frame for ${response.id} failed: ${response.error?.code}")
                    }
                    continue
                }
                Log.w(TAG, "a frame for ${response.id} arrived with no waiter")
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(TAG, "the frame reader ended: ${error.message}")
        } finally {
            live = null
            session.close()
            val lost = OrcaRemoteException("the connection was lost while the call waited")
            pending.values.forEach { it.completeExceptionally(lost) }
            pending.clear()
        }
    }

    private suspend fun callOn(session: Session, method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
        val id = session.correlator.nextRequestId()
        val waiter = CompletableDeferred<RpcResponse>()
        pending[id] = waiter
        try {
            send(session, id, method, params)
        } catch (error: Throwable) {
            pending.remove(id)
            throw error
        }
        val response = try {
            withTimeout(CALL_TIMEOUT_MS) { waiter.await() }
        } catch (error: TimeoutCancellationException) {
            pending.remove(id)
            throw OrcaRemoteException("the host never answered $method")
        }
        if (!response.ok) {
            throw OrcaFatalException("$method failed: ${response.error?.code} ${response.error?.message}")
        }
        return response.result ?: JsonObject(emptyMap())
    }

    private fun replaySubscriptions(session: Session) {
        subscriptionById.clear()
        subscriptions.filter { it.active }.forEach { sendSubscription(session, it) }
    }

    private fun sendSubscription(session: Session, subscription: Subscription) {
        val id = session.correlator.nextRequestId()
        subscriptionById[id] = subscription
        send(session, id, subscription.method, subscription.params)
    }

    // One frame on the wire: the seal and the send are one critical section, because the counter
    // rides in the frame's nonce and header. Two callers sealing and then sending out of turn put
    // a frame on the wire ahead of its counter, the host's open fails on it and ends the
    // connection — the R-2.7 family met exactly this: the fold, the migration and the test's own
    // call seal concurrently, the host closed at its decrypt failure, and every waiting call died
    // on "the connection was lost while the call waited".
    private fun send(session: Session, id: String, method: String, params: JsonObject) {
        synchronized(session.sendLock) {
            val frame = session.stream.seal(encodeRequest(id, method, params).toByteArray(), E2EEPayloadKind.TEXT)
            if (!session.webSocket.send(Base64.getEncoder().encodeToString(frame))) {
                throw OrcaRemoteException("the websocket refused the $method frame")
            }
        }
    }

    // A sealed frame as its payload text: the text kind travels as base64 in a text message and the
    // binary kind as a raw message (docs/PROTOCOL.md section 8); a frame that will not open is
    // logged, the host closing at its fifth one.
    private fun openPayload(opened: Session, sealed: ByteArray): String? {
        val payload = opened.stream.open(sealed, E2EEPayloadKind.TEXT)
            ?: opened.stream.open(sealed, E2EEPayloadKind.BINARY)
            ?: run {
                Log.w(TAG, "a frame did not open; the host closes at its fifth decrypt failure")
                return null
            }
        return String(payload, Charsets.UTF_8)
    }

    private suspend fun awaitText(frames: Channel<Any>): String {
        val frame = withTimeout(handshakeTimeoutMs) { frames.receive() }
        return when (frame) {
            is String -> frame
            is Failure -> throw OrcaRemoteException(frame.message)
            else -> throw OrcaRemoteException("the handshake expected a text frame")
        }
    }

    internal class Session(
        val client: OkHttpClient,
        val webSocket: WebSocket,
        val frames: Channel<Any>,
    ) {
        val correlator = RpcCorrelator()

        // The lock around the seal and the send of one frame — see send().
        val sendLock = Any()

        lateinit var stream: E2EEStream

        // The transcript hash the device-key registration proves over (R-2.4): one per connection,
        // and the proof binds to it, so a registration never carries over to another socket.
        lateinit var transcriptHash: ByteArray

        fun close() {
            webSocket.close(1000, "the client disconnected")
            client.dispatcher.executorService.shutdown()
        }
    }

    internal class Failure(val message: String)

    private companion object {
        const val TAG = "RemoteConnection"
        const val HANDSHAKE_TIMEOUT_MS = 15_000L
        const val CALL_TIMEOUT_MS = 20_000L
        val SUPPORTED_PROTOCOL_VERSIONS = setOf(3)
        const val STRUCTURED_CAPABILITY = "agent-session.structured.v1"
        const val LAUNCH_CAPABILITY = "agent.launch.v2"
        const val COHERENT_CATALOG_CAPABILITY = "agent-session.coherent-model-catalog.v1"
        const val FLEET_METHOD = "session.tabs.subscribeAll"
    }
}
