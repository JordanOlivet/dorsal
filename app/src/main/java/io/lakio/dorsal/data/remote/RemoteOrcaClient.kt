package io.lakio.dorsal.data.remote

import android.util.Log
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.data.SnapshotCache
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.OrcaClient
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The remote implementation of OrcaClient (docs/ARCHITECTURE.md): the connection lives in
// RemoteConnection — the handshake, the auth, the frame router and the replayed subscriptions — and
// the client folds the listings into the snapshot, re-reading them on the fleet subscription's
// frames. A rejection no retry would fix ends at FAILED; a transport failure reconnects with the
// backoff Orca's app uses. The conversation folds the journal's bodies (ConversationFold) and the
// writes carry the mutation envelope (docs/PROTOCOL.md sections 4 and 7).

/** A failure of the remote side that the settings and the screens must show, never swallow. */
open class OrcaRemoteException(message: String) : Exception(message)

/** A rejection no retry would fix: the handshake, the version, the auth or a clear host error. */
class OrcaFatalException(message: String) : OrcaRemoteException(message)

class RemoteOrcaClient(
    private val instance: Instance,
    private val vault: CredentialVault,
    scope: CoroutineScope,
    private val cache: SnapshotCache? = null,
) : OrcaClient {

    // Null until the first fold: the snapshot flow must not emit the empty fleet as if it were data.
    private val fleet = MutableStateFlow<FleetSnapshot?>(null)

    private val connectionState = MutableStateFlow(Connection(ConnectionState.CONNECTING))

    override val connection: StateFlow<Connection> = connectionState

    private val host = RemoteConnection(instance, vault, scope)

    // The folds of the conversations opened, by session: shared by the collectors and read by the
    // writes for their targets (E.7c). One per session, held for the client's life.
    private val folds = java.util.concurrent.ConcurrentHashMap<String, ConversationFold>()

    // The panes of the last fold by the session their agent row names: a terminal write addresses
    // the handle of the agent's pane, and the fold is where the two listings meet. Kept beside the
    // snapshot rather than in the domain — the paneKey is the host's, and nothing above this layer
    // needs it.
    private val panesBySession = MutableStateFlow<Map<String, TerminalPane>>(emptyMap())

    override val snapshot: Flow<FleetSnapshot> = callbackFlow {
        // The cached fleet stands in until the connection folds a real one, marked stale (E.8).
        cache?.read()?.let { cached -> fleet.value = cached.copy(stale = true) }
        host.start(
            onState = { state ->
                connectionState.value = state
                // The fleet the connection dropped is no longer the live one: it stands marked
                // stale until the reconnect folds a real one.
                if (state.state == ConnectionState.RECONNECTING || state.state == ConnectionState.FAILED) {
                    markStale()
                }
            },
            onFatal = { reason ->
                Log.w(TAG, "the connection to ${instance.endpoint} ended for good: $reason")
                connectionState.value = Connection(ConnectionState.FAILED, reason)
                markStale()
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

    // The conversation of an agent (E.7b): one subscription per collector for a chat, folded into
    // the events the screens collect. The fold is shared per session: the conversation and the
    // approvals screens collect the same conversation, and the writes (E.7c) address the items and
    // the revisions the fold holds.
    override fun conversation(agentSessionId: String): Flow<ConversationEvent> = flow {
        // The fleet is what knows an agent's kind, and it is null until the first fold: waiting for
        // it keeps a terminal agent from taking the chat's subscription — which the host leaves
        // silent for it — and a chat agent from being read as a transcript.
        fleet.filter { it != null }.first()
        val agent = fleet.value?.agents?.singleOrNull { it.sessionId == agentSessionId }
        if (agent?.kind == AgentKind.TERMINAL) {
            emitAll(
                terminalConversation(agentSessionId, fleet, { method, params -> host.call(method, params) }) {
                    Log.w(TAG, it)
                }
            )
            return@flow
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

    // The changes of a worktree (E.7d): git.status reads the files, git.diff their patches. The
    // result shapes are hand-written from the sources (D.7) and stay "not verified": a status that
    // carries no files array is logged and reads as no changes.
    override fun changes(worktreeId: String): Flow<List<FileChange>> = flow {
        val status = host.call("git.status", worktreeParams(worktreeId, lineStats = true))
        val entries = statusEntries(status, worktreeId)
        emit(
            entries.mapNotNull { entry ->
                val path = entry.string("path") ?: return@mapNotNull null
                FileChange(
                    worktreeId = worktreeId,
                    path = path,
                    oldPath = entry.string("oldPath"),
                    status = changeStatus(entry.string("status"), path),
                    additions = entry.long("additions")?.toInt() ?: 0,
                    deletions = entry.long("deletions")?.toInt() ?: 0,
                    patch = diffOf(worktreeId, path),
                )
            }
        )
    }

    // The agents the host has installed, with the models each offers. The registered agents read
    // their ids; the model catalog is a union the MVP does not read, so the models stay empty and
    // the launch runs on the host's default model (the journal notes it).
    override val installedAgents: Flow<List<InstalledAgent>> = flow {
        val result = host.call("agentSession.agents")
        val agents = result["agents"] as? JsonArray ?: JsonArray(emptyList())
        emit(
            agents.mapNotNull { element ->
                val agent = element as? JsonObject ?: return@mapNotNull null
                val type = agent.string("id") ?: agent.string("agent") ?: agent.string("name")
                type?.let { InstalledAgent(it, emptyList()) }
            }
        )
    }

    // The writes of an agent, chat or terminal. A chat write (E.7c) is a mutation — the envelope
    // around the fields, the refusal answered inside an ok result thrown as the write's failure —
    // and its target reads the fold the conversation holds: the fence for the envelope, the revision
    // and the option for the field. A terminal write (R-2.2) carries no envelope and addresses the
    // handle of the agent's pane.
    override suspend fun send(agentSessionId: String, text: String) {
        if (isTerminal(agentSessionId)) {
            // The enter submits what the field holds: a terminal keeps it on its input line until a
            // carriage return, and a phone's send button means submit (docs/SPEC.md, screen 6).
            terminalSend(
                agentSessionId,
                JsonObject(mapOf("text" to JsonPrimitive(text), "enter" to JsonPrimitive(true))),
            )
            return
        }
        mutate(
            "agentSession.send",
            SEND_FINGERPRINT,
            agentSessionId,
            JsonObject(
                buildMap {
                    put(
                        "body",
                        JsonObject(
                            mapOf(
                                "kind" to JsonPrimitive("message"),
                                "role" to JsonPrimitive("user"),
                                "blocks" to JsonArray(
                                    listOf(
                                        JsonObject(
                                            mapOf(
                                                "type" to JsonPrimitive("text"),
                                                "text" to JsonPrimitive(text),
                                            )
                                        )
                                    )
                                ),
                            )
                        )
                    )
                }
            ),
        )
    }

    override suspend fun respondToApproval(
        agentSessionId: String,
        approvalItemId: String,
        intent: ApprovalIntent
    ) {
        val fold = openFold(agentSessionId)
        val optionId = fold.approvalOptionId(approvalItemId, intent)
            ?: throw OrcaRemoteException("the approval $approvalItemId offers no option of the intent $intent")
        mutate(
            "agentSession.respondToApproval",
            APPROVAL_FINGERPRINT,
            agentSessionId,
            promptFields(fold, approvalItemId, optionId),
        )
    }

    override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) {
        val fold = openFold(agentSessionId)
        mutate(
            "agentSession.respondToQuestion",
            QUESTION_FINGERPRINT,
            agentSessionId,
            promptFields(fold, questionItemId, fold.questionOptionId(questionItemId, answer)),
        )
    }

    override suspend fun interrupt(agentSessionId: String) {
        if (isTerminal(agentSessionId)) {
            // An interrupt is a signal to the terminal, not a chat cancel: terminal.send carries it
            // with no text of its own.
            terminalSend(agentSessionId, JsonObject(mapOf("interrupt" to JsonPrimitive(true))))
            return
        }
        mutate("agentSession.cancel", "agentSession.cancel", agentSessionId, JsonObject(emptyMap()))
    }

    // The launch (E.7d): the screen names a project and a base branch, Orca creates the worktree
    // and the agent. The session id reads the receipt, or joins the fleet by the worktree the
    // launch names — the shapes stay "not verified" (D.7) until a probe records them.
    override suspend fun launch(spec: AgentLaunch): String {
        val target = JsonObject(
            mapOf(
                "kind" to JsonPrimitive("create-worktree"),
                "create" to JsonObject(
                    buildMap {
                        put("repo", JsonPrimitive(spec.projectId))
                        if (spec.baseBranch.isNotBlank()) {
                            put("baseBranch", JsonPrimitive(spec.baseBranch))
                        }
                    }
                ),
            )
        )
        val result = host.call(
            "agent.launch",
            launchParams(target, spec.agentType, spec.kind, spec.prompt, spec.model)
        )
        val receipt = result["receipt"] as? JsonObject
        val sessionId = receipt?.string("sessionId") ?: result.string("sessionId")
        if (sessionId != null) return sessionId
        val worktreeId = result.string("worktreeId")
            ?: throw OrcaRemoteException("the launch named no worktree and no session")
        return sessionIdOfTheNewAgent(worktreeId)
    }

    // The session id of the agent the launch started: the fleet refolds on the launch's signal, so
    // the join waits for it, bounded.
    private suspend fun sessionIdOfTheNewAgent(worktreeId: String): String {
        val deadline = System.nanoTime() + LAUNCH_JOIN_NANOS
        while (System.nanoTime() < deadline) {
            val agent = fleet.value?.agents?.singleOrNull { it.worktreeId == worktreeId }
            if (agent != null) return agent.sessionId
            delay(500)
        }
        throw OrcaRemoteException("the fleet never carried the agent of the worktree $worktreeId")
    }

    // A stopped agent restarts: a chat continues its interrupted turn, a terminal launches again in
    // its own worktree (docs/SPEC.md, screen 6) — `agent.launch` takes a target that names the
    // workspace that already exists, and carries no prompt, since restarting opens the agent.
    // The phones gate the restart-continue on a capability, so the fallback answers when the first
    // method is not there (not verified, D.7).
    override suspend fun restart(agentSessionId: String) {
        val agent = fleet.value?.agents?.singleOrNull { it.sessionId == agentSessionId }
        if (agent?.kind == AgentKind.TERMINAL) {
            host.call(
                "agent.launch",
                launchParams(existingWorktreeTarget(agent.worktreeId), agent.agentType, AgentKind.TERMINAL)
            )
            return
        }
        val params = JsonObject(mapOf("sessionId" to JsonPrimitive(agentSessionId)))
        val continued = runCatching { host.call("agentSession.continueInterrupted", params) }
        if (continued.isFailure) {
            // The first failure stands in the log: the fallback's answer never hides why it stood in.
            Log.w(TAG, "continueInterrupted failed; the restart-continue stands in", continued.exceptionOrNull())
            host.call("agentSession.restartContinue", params)
        }
    }


    // The discards (E.7d): git.discard takes one file, so the worktree's changes go one by one.
    override suspend fun discardChanges(worktreeId: String) {
        for (path in changedPaths(worktreeId)) {
            host.call("git.discard", fileParams(worktreeId, path))
        }
    }

    // The commit and push (E.7d): Orca's commit takes the staged set, so the changed files are
    // staged first, then committed, then pushed.
    override suspend fun commitAndPush(worktreeId: String, message: String) {
        for (path in changedPaths(worktreeId)) {
            host.call("git.stage", fileParams(worktreeId, path))
        }
        host.call("git.commit", JsonObject(mapOf("worktree" to JsonPrimitive(worktreeId), "message" to JsonPrimitive(message))))
        host.call("git.push", worktreeParams(worktreeId))
    }

    // The merge (E.7d): the worktree's linked pull request, merged by its number in its project.
    // The merge method is the squash the phone flow uses; it stays "not verified" (D.7).
    override suspend fun mergePullRequest(worktreeId: String) {
        val snapshot = fleet.value ?: throw OrcaRemoteException("the fleet is not folded yet")
        val worktree = snapshot.worktrees.singleOrNull { it.id == worktreeId }
            ?: throw OrcaRemoteException("the worktree $worktreeId is not in the fleet")
        val pullRequest = worktree.linkedPullRequest
            ?: throw OrcaRemoteException("the worktree $worktreeId carries no pull request")
        host.call(
            "github.mergePR",
            JsonObject(
                mapOf(
                    "repo" to JsonPrimitive(worktree.projectId),
                    "prNumber" to JsonPrimitive(pullRequest.number),
                    "method" to JsonPrimitive("squash"),
                )
            )
        )
    }

    // The clone (E.7d): the host names its default parent, the clone lands there, and the answer
    // names the repo. The parent's shape stays "not verified" (D.7).
    override suspend fun cloneProject(url: String): String {
        val places = host.call("repo.defaultCreateParent")
        val destination = places.string("defaultParent")
            ?: throw OrcaRemoteException("the host named no default clone parent")
        val result = host.call("repo.clone", JsonObject(mapOf("url" to JsonPrimitive(url), "destination" to JsonPrimitive(destination))))
        return repoIdOf(result, "repo.clone")
    }

    // The folder opening (E.7d): the host's own add, its answer naming the repo.
    override suspend fun addProjectFolder(path: String): String {
        val result = host.call("repo.add", JsonObject(mapOf("path" to JsonPrimitive(path))))
        return repoIdOf(result, "repo.add")
    }

    // The project writes (E.7d): repo.update carries the display name, the base ref and the
    // visibility, and the hide reads as Orca's archive (docs/SPEC.md, screen 10).
    override suspend fun renameProject(projectId: String, name: String) {
        host.call("repo.update", repoUpdate(projectId, JsonObject(mapOf("displayName" to JsonPrimitive(name)))))
    }

    override suspend fun setProjectHidden(projectId: String, hidden: Boolean) {
        // hiddenAt is Orca's project-hidden flag (repo-types.ts: when the user hid the project from
        // the sidebar); hiding stamps it with now, showing clears it to null. externalWorktreeVisibility
        // is a different thing — whether worktrees Orca did not create show — and using it here and in
        // parseProjects dropped active projects from the dashboard (R-1.6 device run).
        val hiddenAt = if (hidden) JsonPrimitive(System.currentTimeMillis()) else JsonNull
        host.call(
            "repo.update",
            repoUpdate(projectId, JsonObject(mapOf("hiddenAt" to hiddenAt)))
        )
    }

    override suspend fun setProjectBaseBranch(projectId: String, branch: String) {
        host.call("repo.update", repoUpdate(projectId, JsonObject(mapOf("worktreeBaseRef" to JsonPrimitive(branch)))))
    }

    private fun repoUpdate(projectId: String, updates: JsonObject): JsonObject =
        JsonObject(mapOf("repo" to JsonPrimitive(projectId), "updates" to updates))

    private fun repoIdOf(result: JsonObject, method: String): String =
        (result["repo"] as? JsonObject)?.string("id") ?: result.string("id")
            ?: throw OrcaRemoteException("$method named no repo")

    private fun worktreeParams(worktreeId: String, lineStats: Boolean = false): JsonObject =
        JsonObject(
            buildMap {
                put("worktree", JsonPrimitive(worktreeId))
                if (lineStats) put("includeLineStats", JsonPrimitive(true))
            }
        )

    private fun fileParams(worktreeId: String, path: String): JsonObject =
        JsonObject(mapOf("worktree" to JsonPrimitive(worktreeId), "filePath" to JsonPrimitive(path)))

    // The files git.status lists, logged when the answer carries no files array (D.7: the shape is
    // hand-written, a host that answers differently reads as no changes, loudly logged).
    private suspend fun changedPaths(worktreeId: String): List<String> =
        statusEntries(host.call("git.status", worktreeParams(worktreeId)), worktreeId)
            .mapNotNull { it.string("path") }

    private fun statusEntries(status: JsonObject, worktreeId: String): List<JsonObject> {
        val entries = (status["files"] as? JsonArray) ?: (status["entries"] as? JsonArray)
        if (entries == null) {
            Log.w(TAG, "git.status for $worktreeId carried no files array; the worktree reads as unchanged")
            return emptyList()
        }
        return entries.mapNotNull { it as? JsonObject }
    }

    private suspend fun diffOf(worktreeId: String, path: String): String {
        val params = fileParams(worktreeId, path).toMutableMap().also { it["staged"] = JsonPrimitive(false) }
        val diff = host.call("git.diff", JsonObject(params))
        return (diff["diff"] as? JsonPrimitive)?.content
            ?: (diff["patch"] as? JsonPrimitive)?.content
            ?: ""
    }

    private fun changeStatus(status: String?, path: String): ChangeStatus = when (status) {
        "added", "untracked" -> ChangeStatus.ADDED
        "deleted" -> ChangeStatus.DELETED
        "renamed" -> ChangeStatus.RENAMED
        "modified" -> ChangeStatus.MODIFIED
        else -> {
            Log.w(TAG, "the file $path carried the unknown status '$status'; it reads as modified")
            ChangeStatus.MODIFIED
        }
    }

    private fun isTerminal(agentSessionId: String): Boolean =
        kindOf(fleet.value, agentSessionId) == AgentKind.TERMINAL

    // A terminal write (R-2.2): the params and the verdict read are RemoteTerminal's; the handle the
    // fold joined is the client's to look up, and a missing one is the write's failure, not a
    // silent no-op.
    private suspend fun terminalSend(agentSessionId: String, fields: JsonObject) {
        val handle = panesBySession.value[agentSessionId]?.handle
            ?: throw OrcaRemoteException(
                "no terminal pane is known for $agentSessionId; the fleet has not folded one, or the " +
                    "host lists none for it"
            )
        val refusal = terminalRefusal(host.call("terminal.send", terminalSendParams(handle, instance.id, fields)))
        if (refusal != null) throw OrcaRemoteException(refusal)
    }

    // The fold a write addresses: the conversation the screens opened, holding the fence, the
    // revisions and the options the write's fields name.
    private fun openFold(agentSessionId: String): ConversationFold =
        folds[agentSessionId]
            ?: throw OrcaRemoteException("no conversation is open for $agentSessionId; open it before answering")

    // The fields of an approval or a question answer: the item, the revision it waits at, the option.
    private fun promptFields(fold: ConversationFold, itemId: String, optionId: String): JsonObject {
        val revision = fold.revisionOf(itemId)
            ?: throw OrcaRemoteException("the item $itemId is not in the conversation Dorsal holds")
        return JsonObject(
            mapOf(
                "itemId" to JsonPrimitive(itemId),
                "expectedRevision" to JsonPrimitive(revision),
                "optionId" to JsonPrimitive(optionId),
            )
        )
    }

    // One structured write: the mutation envelope around the fields, then the refusal the host
    // answers with inside an ok result — a refusal is the write's failure, not the RPC's.
    private suspend fun mutate(
        method: String,
        fingerprintMethod: String,
        agentSessionId: String,
        fields: JsonObject,
    ) {
        val result = host.call(
            method,
            mutationParams(
                fingerprintMethod,
                agentSessionId,
                UUID.randomUUID().toString(),
                folds[agentSessionId]?.fence,
                fields,
            )
        )
        if (result["ok"]?.jsonPrimitive?.content == "false") {
            val refusal = result["refusal"]?.jsonObject
            throw OrcaRemoteException(
                refusal?.string("message") ?: refusal?.string("code") ?: "$method was refused"
            )
        }
    }

    private suspend fun foldQuietly() {
        try {
            foldListings()
        } catch (error: OrcaRemoteException) {
            Log.w(TAG, "a fold failed; the next fleet signal retries", error)
        }
    }

    // The three listings folded into the snapshot: read at the first connection and after every
    // frame of the fleet subscription. The fold is the live fleet: it clears the stale mark and
    // feeds the cache, written debounced. The terminal panes ride along — an agent's error and
    // stopped states and its writes' handle both read them — and a listing that fails leaves the
    // fleet folded without them rather than losing the fleet for it.
    private suspend fun foldListings() {
        val repos = host.call("repo.list")
        val worktrees = host.call("worktree.list")
        val agents = host.call("agent.list")
        val panes = terminalPanes()
        val projectArray = (repos["repos"] as? JsonArray) ?: JsonArray(emptyList())
        val worktreeArray = (worktrees["worktrees"] as? JsonArray) ?: JsonArray(emptyList())
        val agentArray = (agents["agents"] as? JsonArray) ?: JsonArray(emptyList())
        panesBySession.value = panesOfSessions(agentArray, panes)
        val snapshot = FleetSnapshot(
            projects = parseProjects(projectArray, mainBranchesOf(worktreeArray)) { Log.w(TAG, it) },
            worktrees = parseWorktrees(worktreeArray),
            agents = parseAgents(agentArray, panes) { Log.w(TAG, it) },
        )
        fleet.value = snapshot
        cache?.writeDebounced(snapshot)
    }

    // The host's panes, without the output tails and the visual layouts a phone never renders. Every
    // worktree is listed: the agents of a fleet span them, and the join is on the paneKey alone.
    private suspend fun terminalPanes(): Map<String, TerminalPane> {
        val params = JsonObject(
            mapOf(
                "includePreview" to JsonPrimitive(false),
                "includeVisualLayouts" to JsonPrimitive(false),
            )
        )
        val terminals = try {
            host.call("terminal.list", params)
        } catch (error: OrcaRemoteException) {
            Log.w(TAG, "terminal.list failed; the fleet folds without the panes", error)
            return emptyMap()
        }
        val rows = terminals["terminals"] as? JsonArray ?: JsonArray(emptyList())
        return parseTerminalPanes(rows)
    }

    private fun markStale() {
        val current = fleet.value ?: return
        if (!current.stale) fleet.value = current.copy(stale = true)
    }

    private companion object {
        const val TAG = "RemoteOrcaClient"

        // The bounded wait for the fleet to carry the agent a launch started.
        const val LAUNCH_JOIN_NANOS = 10_000_000_000L

        // The fingerprint method names the host computes the payload fingerprint with: the RPC name
        // for the send and the cancel, the domain name for the two answers (docs/PROTOCOL.md
        // section 7, the Orca sources).
        const val SEND_FINGERPRINT = "agentSession.send"
        const val APPROVAL_FINGERPRINT = "agentSession.respondTo:approval"
        const val QUESTION_FINGERPRINT = "agentSession.respondTo:question"
    }
}

private const val BACKOFF_START_MS = 500L
private const val BACKOFF_CAP_MS = 60_000L

// The backoff Orca's app uses (docs/PROTOCOL.md section 6): from 500ms, doubled, capped at 60s.
internal fun backoffMillis(attempt: Int): Long =
    minOf(BACKOFF_CAP_MS, BACKOFF_START_MS shl attempt.coerceIn(0, 7))
