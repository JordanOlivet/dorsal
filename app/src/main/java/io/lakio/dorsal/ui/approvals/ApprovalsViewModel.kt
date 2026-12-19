package io.lakio.dorsal.ui.approvals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.components.fleetLoad
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The approvals' screen state (docs/SPEC.md, screen 7): the agents that need a person, newest
 * first, each with what waits for an answer in its conversation. */
data class ApprovalsState(
    val entries: List<ApprovalEntry>,
    /** Where the screen stands with the fleet's first data (R-1.6, N.6). */
    val load: FleetLoad = FleetLoad(loading = false, error = null),
)

/** One agent that needs a person: its project, and the conversation items still unanswered. */
data class ApprovalEntry(
    val agent: Agent,
    val project: Project?,
    val pending: List<ConversationItem>,
) {
    val pendingApprovals: List<ApprovalItem> get() = pending.filterIsInstance<ApprovalItem>()
    val pendingQuestions: List<QuestionItem> get() = pending.filterIsInstance<QuestionItem>()
}

/** The approvals' view model: the needing-you agents from the snapshot, and their conversations
 * collected while they wait, so the screen can answer in place. */
@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalsViewModel(private val fleet: FleetRepository) : ViewModel() {

    private val pendingByAgent: Flow<Map<String, List<ConversationItem>>> = fleet.snapshot
        .map { snapshot -> snapshot.agents.filter { needsYou(it.state) }.map { it.sessionId } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyMap())
            } else {
                merge(*ids.map { fleet.conversationItems(it) }.toTypedArray())
                    .scan(emptyMap<String, List<ConversationItem>>()) { folded, entry -> folded + entry }
            }
        }

    val state: StateFlow<ApprovalsState> = combine(
        fleet.snapshot,
        fleet.connection,
        fleet.snapshotReceived,
        pendingByAgent,
    ) { snapshot, connection, received, pending ->
        ApprovalsState(
            entries = snapshot.agents
                .filter { needsYou(it.state) }
                .sortedByDescending { it.updatedAt }
                .map { agent ->
                    ApprovalEntry(
                        agent = agent,
                        project = projectOf(snapshot, agent),
                        pending = pending[agent.sessionId].orEmpty().filter { it.isPending() },
                    )
                },
            load = fleetLoad(received, connection),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = ApprovalsState(
            entries = emptyList(),
            load = fleetLoad(fleet.snapshotReceived.value, fleet.connection.value),
        ),
    )

    fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) {
        viewModelScope.launch { fleet.respondToApproval(agentSessionId, approvalItemId, intent) }
    }

    fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) {
        viewModelScope.launch { fleet.respondToQuestion(agentSessionId, questionItemId, answer) }
    }

    /** A terminal agent has no approval item: its quick replies send text to its terminal. */
    fun send(agentSessionId: String, text: String) {
        viewModelScope.launch { fleet.send(agentSessionId, text) }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(fleet: FleetRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return ApprovalsViewModel(fleet) as T
            }
        }
    }
}

/** The two states that wait for a person (docs/SPEC.md): approval or reply. */
private fun needsYou(state: AgentState): Boolean =
    state == AgentState.NEEDS_APPROVAL || state == AgentState.NEEDS_REPLY

private fun projectOf(snapshot: io.lakio.dorsal.domain.FleetSnapshot, agent: Agent): Project? =
    snapshot.worktrees.singleOrNull { it.id == agent.worktreeId }
        ?.let { worktree -> snapshot.projects.singleOrNull { it.id == worktree.projectId } }

/** The conversation folded into its items, tagged with the agent it belongs to. */
private fun FleetRepository.conversationItems(agentSessionId: String): Flow<Pair<String, List<ConversationItem>>> =
    conversation(agentSessionId)
        .scan(emptyList<ConversationItem>()) { items, event ->
            when (event) {
                is ConversationEvent.Snapshot -> event.items
                is ConversationEvent.Item -> items.with(event.item)
                is ConversationEvent.Removed -> items.filterNot { it.id == event.itemId }
            }
        }
        .map { agentSessionId to it }

private fun List<ConversationItem>.with(item: ConversationItem): List<ConversationItem> {
    val index = indexOfFirst { it.id == item.id }
    return if (index < 0) this + item else mapIndexed { at, existing -> if (at == index) item else existing }
}

/** An approval or a question still waits for an answer; anything else is history. */
private fun ConversationItem.isPending(): Boolean = when (this) {
    is ApprovalItem -> answeredWith == null
    is QuestionItem -> answeredWith == null
    else -> false
}
