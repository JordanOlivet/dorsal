package io.lakio.dorsal.data

import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.OrcaClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Folds the client's snapshot into a [StateFlow] so a screen arriving late sees the fleet at once
 * (docs/ARCHITECTURE.md "Data flow"). The repository folds the source the container names — the
 * demo or a paired instance — so switching the source swaps the client underneath it (E.9); the
 * reads and the writes pass through to the current client. [snapshotReceived] marks when the fleet
 * first arrived: the repository's own initial empty snapshot is the placeholder, and the screens
 * owe a loading state before it (R-1.6, N.6). The view models derive their screen states from
 * [snapshot] and do not know the source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetRepository(
    client: StateFlow<OrcaClient>,
    scope: CoroutineScope,
) {
    constructor(client: OrcaClient, scope: CoroutineScope) : this(MutableStateFlow(client), scope)

    private val current = client

    private val received = MutableStateFlow(false)

    // The last conversation activity per agent, epoch millis, fed by the conversations that open
    // (R-2.9). The drawer groups on it where it holds an agent, on the agent's clock where it does
    // not: the fleet snapshot never carries the journal's hour, only an opened conversation shows it.
    private val activity = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** True from the client's first emission on: before it, the screens show the loading state.
     * A source switch un-marks it — the new client has not spoken, and the screens owe the loading
     * state again (R-1.6 review). */
    val snapshotReceived: StateFlow<Boolean> = received.asStateFlow()

    // The snapshot tagged with the client that produced it: the notifier re-anchors on a client
    // change without reading the settings at delivery time, where an in-flight emission of the
    // outgoing client would be mislabelled and the two fleets compared (R-1.6 review).
    val taggedSnapshot: StateFlow<Pair<OrcaClient, FleetSnapshot>> = client
        .flatMapLatest { folded ->
            received.value = false
            // The old source's activity is not the new fleet's: the hours an opened conversation
            // showed belong to the client that showed them (R-2.9).
            activity.value = emptyMap()
            folded.snapshot.map { folded to it }
        }
        .onEach { received.value = true }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = client.value to FleetSnapshot(emptyList(), emptyList(), emptyList()),
        )

    val snapshot: StateFlow<FleetSnapshot> = taggedSnapshot
        .map { it.second }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = FleetSnapshot(emptyList(), emptyList(), emptyList()),
        )

    /** The last conversation activity per agent the drawer can read: the latest hour an opened
     * conversation showed, epoch millis. An agent the fleet never opened is absent, and the drawer
     * groups it on the agent's own clock (R-2.9). */
    val lastActivity: StateFlow<Map<String, Long>> = activity.asStateFlow()

    val installedAgents: Flow<List<InstalledAgent>> = client.flatMapLatest { it.installedAgents }

    val connection: StateFlow<Connection> = client
        .flatMapLatest { it.connection }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = Connection(ConnectionState.CONNECTING),
        )

    // The conversation and the changes follow the source: a switch cancels the old client's flow
    // and starts the new one's, so a screen left open never hangs on a dead host.
    fun conversation(agentSessionId: String): Flow<ConversationEvent> =
        current.flatMapLatest { it.conversation(agentSessionId) }
            .onEach { event -> trackActivity(agentSessionId, event) }

    /** Records the hour an opened conversation showed, for the drawer's grouping (R-2.9). Chat
     * agents only: a terminal item's hour is the agent's own last change standing in for the
     * transcript's missing clock, and tracking it would pin the drawer to the read's age. An hour
     * of 0 is a journal item with no `observedAt` (JournalParsing), not activity. The latest hour
     * wins: a streamed item arriving late never moves the conversation back. */
    private fun trackActivity(agentSessionId: String, event: ConversationEvent) {
        val seen = when (event) {
            is ConversationEvent.Snapshot -> event.items.maxOfOrNull { it.at }
            is ConversationEvent.Item -> event.item.at
            is ConversationEvent.Removed -> null
        } ?: return
        val kind = snapshot.value.agents.singleOrNull { it.sessionId == agentSessionId }?.kind
        if (kind != AgentKind.CHAT || seen <= 0L) return
        activity.update { tracked ->
            val known = tracked[agentSessionId]
            if (known == null || known < seen) tracked + (agentSessionId to seen) else tracked
        }
    }

    fun changes(worktreeId: String): Flow<List<FileChange>> =
        current.flatMapLatest { it.changes(worktreeId) }

    suspend fun send(agentSessionId: String, text: String) = current.value.send(agentSessionId, text)

    suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) =
        current.value.respondToApproval(agentSessionId, approvalItemId, intent)

    suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) =
        current.value.respondToQuestion(agentSessionId, questionItemId, answer)

    suspend fun launch(spec: AgentLaunch): String = current.value.launch(spec)

    suspend fun interrupt(agentSessionId: String) = current.value.interrupt(agentSessionId)

    suspend fun restart(agentSessionId: String) = current.value.restart(agentSessionId)

    suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) =
        current.value.launchInWorktree(worktreeId, agentType, model)

    suspend fun setProjectBaseBranch(projectId: String, branch: String) = current.value.setProjectBaseBranch(projectId, branch)

    suspend fun discardChanges(worktreeId: String) = current.value.discardChanges(worktreeId)

    suspend fun commitAndPush(worktreeId: String, message: String) = current.value.commitAndPush(worktreeId, message)

    suspend fun mergePullRequest(worktreeId: String) = current.value.mergePullRequest(worktreeId)

    suspend fun cloneProject(url: String): String = current.value.cloneProject(url)

    suspend fun addProjectFolder(path: String): String = current.value.addProjectFolder(path)

    suspend fun renameProject(projectId: String, name: String) = current.value.renameProject(projectId, name)

    suspend fun setProjectHidden(projectId: String, hidden: Boolean) = current.value.setProjectHidden(projectId, hidden)
}
