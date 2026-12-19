package io.lakio.dorsal.data.remote

import android.util.Log
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.OrcaClient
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
import io.lakio.dorsal.protocol.e2ee.parseAuthenticated
import io.lakio.dorsal.protocol.e2ee.parseHello
import io.lakio.dorsal.protocol.e2ee.parseReady
import io.lakio.dorsal.protocol.e2ee.validateHandshake
import io.lakio.dorsal.protocol.rpc.RpcCorrelator
import io.lakio.dorsal.protocol.rpc.encodeRequest
import io.lakio.dorsal.protocol.rpc.parseResponse
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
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

// The remote implementation of OrcaClient (docs/ARCHITECTURE.md): one WebSocket per instance carrying
// the E2EE v2 session of `protocol`, the listings folded into a snapshot, the fleet stream keeping it
// current and the backoff reconnecting it. A rejection no retry would fix ends at FAILED; a transport
// failure reconnects with the backoff Orca's app uses. The conversation and the writes land with
// R-1.5 E.7; until then the members that need them fail loudly instead of pretending to work.

/** A failure of the remote side that the settings and the screens must show, never swallow. */
open class OrcaRemoteException(message: String) : Exception(message)

/** A rejection no retry would fix: the handshake, the version, the auth or a clear host error. */
class OrcaFatalException(message: String) : OrcaRemoteException(message)

class RemoteOrcaClient(
    private val instance: Instance,
    private val vault: CredentialVault,
    private val scope: CoroutineScope,
) : OrcaClient {

    // Null until the first fold: the snapshot flow must not emit the empty fleet as if it were data.
    private val fleet = MutableStateFlow<FleetSnapshot?>(null)

    private val connectionState = MutableStateFlow(Connection(ConnectionState.CONNECTING))

    override val connection: StateFlow<Connection> = connectionState

    private var session: Session? = null

    override val snapshot: Flow<FleetSnapshot> = callbackFlow {
        val supervision = launch { supervise() }
        fleet.collect { folded -> if (folded != null) trySend(folded) }
        awaitClose {
            supervision.cancel()
            session?.close()
        }
    }

    override fun conversation(agentSessionId: String): Flow<ConversationEvent> = failingFlow("the conversation")

    override fun changes(worktreeId: String): Flow<List<FileChange>> = failingFlow("the changes")

    override val installedAgents: Flow<List<InstalledAgent>> = failingFlow("the installed agents")

    override suspend fun send(agentSessionId: String, text: String): Unit = notYet("the sends")

    override suspend fun respondToApproval(
        agentSessionId: String,
        approvalItemId: String,
        intent: ApprovalIntent
    ): Unit = notYet("the approval answers")

    override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String): Unit =
        notYet("the question answers")

    override suspend fun launch(spec: AgentLaunch): String = notYet("the launches")

    override suspend fun interrupt(agentSessionId: String): Unit = notYet("the interrupts")

    override suspend fun restart(agentSessionId: String): Unit = notYet("the restarts")

    override suspend fun discardChanges(worktreeId: String): Unit = notYet("the discards")

    override suspend fun commitAndPush(worktreeId: String, message: String): Unit = notYet("the commits")

    override suspend fun mergePullRequest(worktreeId: String): Unit = notYet("the merges")

    override suspend fun cloneProject(url: String): String = notYet("the clones")

    override suspend fun addProjectFolder(path: String): String = notYet("the folder openings")

    override suspend fun renameProject(projectId: String, name: String): Unit = notYet("the renames")

    override suspend fun setProjectHidden(projectId: String, hidden: Boolean): Unit = notYet("the hides")

    override suspend fun setProjectBaseBranch(projectId: String, branch: String): Unit = notYet("the base branches")

    private fun notYet(feature: String): Nothing =
        throw OrcaRemoteException("$feature of a paired host lands with the next R-1.5 step")

    private fun <T> failingFlow(feature: String): Flow<T> = flow { throw notYet(feature) }

    // The life of the client: connect, stay connected while the stream lives, and reconnect with the
    // backoff on a transport failure. A fatal rejection ends the loop at FAILED.
    private suspend fun supervise() {
        var attempt = 0
        // While true: the supervision coroutine is cancelled from awaitClose, and delay and the
        // stream collect raise CancellationException, rethrown below.
        while (true) {
            connectionState.value = Connection(ConnectionState.CONNECTING)
            try {
                val opened = connectOnce()
                session = opened
                attempt = 0
                connectionState.value = Connection(ConnectionState.CONNECTED)
                // The fleet stream: every frame is a change signal, and the listings are read again
                // and folded — the tab payloads themselves belong to R-2's mapping. The receive ends
                // the loop when the socket dies or the supervision is cancelled.
                while (true) {
                    onFleetFrame(opened, opened.frames.receive())
                }
            } catch (error: OrcaFatalException) {
                Log.w(TAG, "the connection to ${instance.endpoint} is fatal: ${error.message}")
                connectionState.value = Connection(ConnectionState.FAILED, error.message)
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Log.w(TAG, "the connection to ${instance.endpoint} failed; retrying", error)
            }
            val waitMs = backoffMillis(attempt)
            attempt++
            connectionState.value = Connection(ConnectionState.RECONNECTING, "retrying in ${waitMs}ms")
            delay(waitMs)
        }
    }

    // One connection: the handshake against the pinned host key, the auth with the stored credential,
    // the version check and the capabilities, then the three listings folded into the snapshot.
    private suspend fun connectOnce(): Session {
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
            opened.stream = handshake(webSocket, frames)
            val status = call(opened, "status.get")
            val version = (status["runtimeProtocolVersion"] as? JsonPrimitive)?.content?.toIntOrNull()
                ?: throw OrcaFatalException("the host carried no protocol version in its status")
            if (version !in SUPPORTED_PROTOCOL_VERSIONS) {
                throw OrcaFatalException(
                    "the Orca host speaks protocol version $version; Dorsal supports $SUPPORTED_PROTOCOL_VERSIONS"
                )
            }
            call(opened, "runtime.clientCapabilities.update", capabilitiesParams())
            foldListings(opened)
        } catch (error: Throwable) {
            opened.close()
            throw error
        }
        return opened
    }

    // The three listings folded into the snapshot: called at connect and after every fleet frame.
    private suspend fun foldListings(opened: Session) {
        val repos = call(opened, "repo.list")
        val worktrees = call(opened, "worktree.list")
        val agents = call(opened, "agent.list")
        val projectArray = (repos["repos"] as? JsonArray) ?: JsonArray(emptyList())
        val worktreeArray = (worktrees["worktrees"] as? JsonArray) ?: JsonArray(emptyList())
        val agentArray = (agents["agents"] as? JsonArray) ?: JsonArray(emptyList())
        fleet.value = FleetSnapshot(
            projects = parseProjects(projectArray, mainBranchesOf(worktreeArray)) { Log.w(TAG, it) },
            worktrees = parseWorktrees(worktreeArray),
            agents = parseAgents(agentArray) { Log.w(TAG, it) },
        )
    }

    // One frame of the fleet stream: the change signal of a frame, the listings re-read. A frame the
    // stream cannot open is logged; the host closes at its fifth decrypt failure (docs/PROTOCOL.md).
    private suspend fun onFleetFrame(opened: Session, frame: Any) {
        val sealed = when (frame) {
            is Failure -> throw OrcaRemoteException(frame.message)
            is String -> Base64.getDecoder().decode(frame)
            is ByteString -> frame.toByteArray()
            else -> return
        }
        openPayload(opened, sealed) ?: return
        foldListings(opened)
    }

    // The handshake and the auth: hello and ready in clear, the session validated against the pinned
    // key, then the first sealed frame the auth with the credential the vault holds.
    private suspend fun handshake(webSocket: WebSocket, frames: Channel<Any>): E2EEStream {
        val keyPair = generateX25519KeyPair()
        val clientNonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val helloText = buildHello(keyPair.publicKey, clientNonce)
        val helloWire = parseHello(helloText) ?: throw OrcaRemoteException("the built hello does not parse")
        webSocket.send(helloText)
        val ready = parseReady(awaitText(frames)) ?: throw OrcaRemoteException("the host sent no ready frame")
        val handshake = validateHandshake(helloWire, ready, Base64.getDecoder().decode(instance.hostKey))
            ?: throw OrcaFatalException("the handshake was rejected: the host key or the context differs")
        val cipher = when (ready.selection.cipher) {
            "aes-256-gcm" -> E2EECipher.AES_256_GCM
            else -> E2EECipher.XSALSA20_POLY1305
        }
        val keys = deriveSessionKeys(
            boxBeforeSharedSecret(keyPair.secretKey, handshake.desktopPublicKey),
            encodeTranscript(handshake),
            handshake.clientNonce,
            handshake.desktopNonce
        )
        val stream = E2EEStream(keys, cipher)
        val auth = authFrame(keys.transcriptHash)
        webSocket.send(Base64.getEncoder().encodeToString(stream.seal(auth.toByteArray(), E2EEPayloadKind.TEXT)))
        // The host seals its answer like every frame after the ready: open it before parsing.
        val sealed = Base64.getDecoder().decode(awaitText(frames))
        val payload = stream.open(sealed, E2EEPayloadKind.TEXT)
            ?: throw OrcaRemoteException("the host's answer did not open")
        val authenticated = parseAuthenticated(String(payload, Charsets.UTF_8))
            ?: throw OrcaRemoteException("the host answered no authenticated frame")
        if (!authenticatedMatches(authenticated, keys.transcriptHash)) {
            throw OrcaFatalException("the authenticated transcript hash differs from ours")
        }
        return stream
    }

    // The first sealed frame: the device key proof once the vault holds one, the token until then.
    private fun authFrame(transcriptHash: ByteArray): String {
        val deviceKey = vault.deviceKey(instance.id)
        if (deviceKey != null) {
            val deviceId = instance.deviceId
                ?: throw OrcaFatalException("the instance holds a device key but no device id")
            return authWithDeviceKey(transcriptHash, deviceId, deviceKey)
        }
        return authWithDeviceToken(
            transcriptHash,
            vault.token(instance.id)
                ?: throw OrcaFatalException("the instance holds no credential; pair it again")
        )
    }

    private fun capabilitiesParams(): JsonObject = JsonObject(
        mapOf(
            "clientCapabilities" to JsonArray(
                listOf(JsonPrimitive(STRUCTURED_CAPABILITY), JsonPrimitive(LAUNCH_CAPABILITY))
            )
        )
    )

    // One request on the open connection: the frames that are not its answer are logged, the answer
    // ends the call. A host error is fatal: it answered, and a retry would answer the same.
    private suspend fun call(
        opened: Session,
        method: String,
        params: JsonObject = JsonObject(emptyMap())
    ): JsonObject {
        val id = opened.correlator.nextRequestId()
        val frame = opened.stream.seal(encodeRequest(id, method, params).toByteArray(), E2EEPayloadKind.TEXT)
        if (!opened.webSocket.send(Base64.getEncoder().encodeToString(frame))) {
            throw OrcaRemoteException("the websocket refused the $method frame")
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CALL_TIMEOUT_SECONDS)
        while (System.nanoTime() < deadline) {
            val frame = try {
                withTimeout(POLL_MS) { opened.frames.receive() }
            } catch (error: TimeoutCancellationException) {
                continue
            }
            val text = when (frame) {
                is Failure -> throw OrcaRemoteException(frame.message)
                is String -> openPayload(opened, Base64.getDecoder().decode(frame))
                is ByteString -> openPayload(opened, frame.toByteArray())
                else -> continue
            } ?: continue
            val response = parseResponse(text) ?: continue
            if (response.id == id) {
                if (!response.ok) {
                    throw OrcaFatalException("$method failed: ${response.error?.code} ${response.error?.message}")
                }
                return response.result ?: JsonObject(emptyMap())
            }
            Log.w(TAG, "a frame for ${response.id} arrived while waiting for $method")
        }
        throw OrcaRemoteException("the host never answered $method")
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
        val frame = withTimeout(HANDSHAKE_TIMEOUT_MS) { frames.receive() }
        return when (frame) {
            is String -> frame
            is Failure -> throw OrcaRemoteException(frame.message)
            else -> throw OrcaRemoteException("the handshake expected a text frame")
        }
    }

    private class Session(
        val client: OkHttpClient,
        val webSocket: WebSocket,
        val frames: Channel<Any>,
    ) {
        val correlator = RpcCorrelator()
        lateinit var stream: E2EEStream

        fun close() {
            webSocket.close(1000, "the client disconnected")
            client.dispatcher.executorService.shutdown()
        }
    }

    private class Failure(val message: String)

    private companion object {
        const val TAG = "RemoteOrcaClient"
        const val HANDSHAKE_TIMEOUT_MS = 15_000L
        const val CALL_TIMEOUT_SECONDS = 20L
        const val POLL_MS = 250L
        val SUPPORTED_PROTOCOL_VERSIONS = setOf(3)
        const val STRUCTURED_CAPABILITY = "agent-session.structured.v1"
        const val LAUNCH_CAPABILITY = "agent.launch.v2"
    }
}

private const val BACKOFF_START_MS = 500L
private const val BACKOFF_CAP_MS = 60_000L

// The backoff Orca's app uses (docs/PROTOCOL.md section 6): from 500ms, doubled, capped at 60s.
internal fun backoffMillis(attempt: Int): Long =
    minOf(BACKOFF_CAP_MS, BACKOFF_START_MS shl attempt.coerceIn(0, 7))
