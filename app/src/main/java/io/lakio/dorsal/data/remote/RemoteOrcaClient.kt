package io.lakio.dorsal.data.remote

import android.util.Log
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.domain.AgentKind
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The remote implementation of OrcaClient (docs/ARCHITECTURE.md): the connection lives in
// RemoteConnection — the handshake, the auth, the frame router and the replayed subscriptions — and
// the client folds the listings into the snapshot, re-reading them on the fleet subscription's
// frames. A rejection no retry would fix ends at FAILED; a transport failure reconnects with the
// backoff Orca's app uses. The conversation and the writes land with the rest of R-1.5; until then
// the members that need them fail loudly instead of pretending to work.

/** A failure of the remote side that the settings and the screens must show, never swallow. */
open class OrcaRemoteException(message: String) : Exception(message)

/** A rejection no retry would fix: the handshake, the version, the auth or a clear host error. */
class OrcaFatalException(message: String) : OrcaRemoteException(message)

class RemoteOrcaClient(
    private val instance: Instance,
    private val vault: CredentialVault,
    scope: CoroutineScope,
) : OrcaClient {

    // Null until the first fold: the snapshot flow must not emit the empty fleet as if it were data.
    private val fleet = MutableStateFlow<FleetSnapshot?>(null)

    private val connectionState = MutableStateFlow(Connection(ConnectionState.CONNECTING))

    override val connection: StateFlow<Connection> = connectionState

    private val host = RemoteConnection(instance, vault, scope)

    // The folds of the conversations opened, by session: shared by the collectors and read by the
    // writes for their targets (E.7c). One per session, held for the client's life.
    private val folds = java.util.concurrent.ConcurrentHashMap<String, ConversationFold>()

    override val snapshot: Flow<FleetSnapshot> = callbackFlow {
        host.start(
            onState = { connectionState.value = it },
            onFatal = { reason ->
                Log.w(TAG, "the connection to ${instance.endpoint} ended for good: $reason")
                connectionState.value = Connection(ConnectionState.FAILED, reason)
            },
        )
        // The first fold and every fleet signal re-read the listings: the census of the fleet
        // subscription anchors the snapshot, and every updated frame keeps it current. A fold that
        // fails waits for the next signal; the connection state does not end on it.
        val folding = launch {
            connectionState.collect { state ->
                if (state.state == ConnectionState.CONNECTED) foldQuietly()
            }
        }
        val signals = launch {
            while (true) {
                host.fleetSignals.receive()
                foldQuietly()
            }
        }
        fleet.collect { folded -> if (folded != null) trySend(folded) }
        awaitClose {
            folding.cancel()
            signals.cancel()
            host.close()
        }
    }

    // The conversation of a chat agent (E.7b): one subscription per collector, folded into the
    // events the screens collect. The fold is shared per session: the conversation and the approvals
    // screens collect the same conversation, and the writes (E.7c) address the items and the
    // revisions the fold holds. A terminal agent has no structured session: its conversation arrives
    // with R-2, the session id to terminal handle mapping (the D.6 decision).
    override fun conversation(agentSessionId: String): Flow<ConversationEvent> = flow {
        val agent = fleet.value?.agents?.singleOrNull { it.sessionId == agentSessionId }
        if (agent?.kind == AgentKind.TERMINAL) {
            throw OrcaRemoteException("the terminal conversation arrives with R-2")
        }
        val worktreeId = agent?.worktreeId ?: ""
        val fold = folds.getOrPut(agentSessionId) { ConversationFold { Log.w(TAG, it) } }
        val subscription = host.subscribe(
            "agentSession.subscribe",
            JsonObject(mapOf("sessionId" to JsonPrimitive(agentSessionId))),
        )
        try {
            while (true) {
                val frame = subscription.frames.receive()
                for (event in fold.apply(frame, agentSessionId, worktreeId)) {
                    emit(event)
                }
                if (fold.ended) break
            }
        } finally {
            subscription.cancel()
        }
    }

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

    private suspend fun foldQuietly() {
        try {
            foldListings()
        } catch (error: OrcaRemoteException) {
            Log.w(TAG, "a fold failed; the next fleet signal retries", error)
        }
    }

    // The three listings folded into the snapshot: read at the first connection and after every
    // frame of the fleet subscription.
    private suspend fun foldListings() {
        val repos = host.call("repo.list")
        val worktrees = host.call("worktree.list")
        val agents = host.call("agent.list")
        val projectArray = (repos["repos"] as? JsonArray) ?: JsonArray(emptyList())
        val worktreeArray = (worktrees["worktrees"] as? JsonArray) ?: JsonArray(emptyList())
        val agentArray = (agents["agents"] as? JsonArray) ?: JsonArray(emptyList())
        fleet.value = FleetSnapshot(
            projects = parseProjects(projectArray, mainBranchesOf(worktreeArray)) { Log.w(TAG, it) },
            worktrees = parseWorktrees(worktreeArray),
            agents = parseAgents(agentArray) { Log.w(TAG, it) },
        )
    }

    private companion object {
        const val TAG = "RemoteOrcaClient"
    }
}

private const val BACKOFF_START_MS = 500L
private const val BACKOFF_CAP_MS = 60_000L

// The backoff Orca's app uses (docs/PROTOCOL.md section 6): from 500ms, doubled, capped at 60s.
internal fun backoffMillis(attempt: Int): Long =
    minOf(BACKOFF_CAP_MS, BACKOFF_START_MS shl attempt.coerceIn(0, 7))
