package io.lakio.dorsal.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.ConversationItem
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The conversation's screen state (docs/SPEC.md, screen 6): the items folded from the events, the
 * agent they belong to, for its title, its state and the input bar, the error that stopped the
 * read, when the conversation could not be opened (a terminal agent until R-2, a dead session), and
 * the ended terminal's relaunch, when the agent has left the fleet (R-2.11). */
data class ConversationState(
    val items: List<ConversationItem>,
    val agent: Agent?,
    val loadError: String? = null,
    /** The terminal agent this conversation held has left the fleet: its terminal has ended and
     * the transcript is frozen. The relaunch's target, captured while the fleet still held the
     * agent. Null while the agent stands, or was never a terminal one. */
    val endedTerminal: EndedTerminal? = null,
    /** The relaunch stands: running while the call is in flight, the failure's words once it failed. */
    val relaunch: Relaunch = Relaunch(),
)

/** What the relaunch of an ended terminal agent needs (R-2.11): the worktree it worked in, the
 * agent CLI and the model it carried, captured when the fleet last held the agent. */
data class EndedTerminal(
    val worktreeId: String,
    val agentType: String,
    val model: String?,
)

/** The relaunch's standing: one call at a time, and a failure says so on the screen — the phone
 * never shows a log. */
data class Relaunch(
    val running: Boolean = false,
    val error: String? = null,
)

/** The conversation's view model: the events fold into items — a streamed message replaces the item
 * at its id, a removal takes one away — and the intents pass through to the client. A read that
 * fails ends in [ConversationState.loadError], never in a crash. */
class ConversationViewModel(
    private val fleet: FleetRepository,
    private val sessionId: String,
) : ViewModel() {

    private val items = MutableStateFlow<List<ConversationItem>>(emptyList())
    private val loadError = MutableStateFlow<String?>(null)

    // The agent the fleet last held, for the ended terminal's relaunch target (R-2.11): the fleet
    // drops the agent the moment its terminal dies, and the relaunch needs what the agent carried.
    private val captured = MutableStateFlow<Agent?>(null)
    private val relaunch = MutableStateFlow(Relaunch())

    val state: StateFlow<ConversationState> = combine(
        items,
        loadError,
        fleet.snapshot,
        captured,
        relaunch,
    ) { current, error, snapshot, held, relaunchStanding ->
        val agent = snapshot.agents.singleOrNull { it.sessionId == sessionId }
        val ended = held != null && held.kind == AgentKind.TERMINAL && agent == null
        ConversationState(
            items = current,
            agent = agent,
            loadError = error,
            endedTerminal = if (ended) EndedTerminal(held.worktreeId, held.agentType, held.model) else null,
            relaunch = relaunchStanding,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = ConversationState(items = emptyList(), agent = null),
    )

    init {
        viewModelScope.launch {
            fleet.snapshot.collect { snapshot ->
                val agent = snapshot.agents.singleOrNull { it.sessionId == sessionId }
                if (agent != null && captured.value == null) captured.value = agent
            }
        }
        viewModelScope.launch {
            try {
                fleet.conversation(sessionId).collect { event ->
                    items.value = when (event) {
                        is ConversationEvent.Snapshot -> event.items
                        is ConversationEvent.Item -> items.value.with(event.item)
                        is ConversationEvent.Removed -> items.value.filterNot { it.id == event.itemId }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loadError.value = error.message ?: "the conversation could not be read"
            }
        }
    }

    fun send(text: String) {
        viewModelScope.launch { fleet.send(sessionId, text) }
    }

    fun interrupt() {
        viewModelScope.launch { fleet.interrupt(sessionId) }
    }

    fun restart() {
        viewModelScope.launch { fleet.restart(sessionId) }
    }

    /** Opens a new agent in the ended terminal's worktree (R-2.11): the relaunch the screen offers
     * once the agent has left the fleet. One call at a time — a double tap must not open two — and
     * a failure stands on the state, in the host's words, rather than dying in a log. */
    fun relaunch() {
        val target = state.value.endedTerminal ?: return
        if (relaunch.value.running) return
        relaunch.value = Relaunch(running = true)
        viewModelScope.launch {
            val failure = try {
                fleet.launchInWorktree(target.worktreeId, target.agentType, target.model)
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error.message ?: "the relaunch failed"
            }
            relaunch.value = Relaunch(error = failure)
        }
    }

    fun respondToApproval(approvalItemId: String, intent: ApprovalIntent) {
        viewModelScope.launch { fleet.respondToApproval(sessionId, approvalItemId, intent) }
    }

    fun respondToQuestion(questionItemId: String, answer: String) {
        viewModelScope.launch { fleet.respondToQuestion(sessionId, questionItemId, answer) }
    }

    /** The items with [item] in place of the one at its id, or appended when it is new. */
    private fun List<ConversationItem>.with(item: ConversationItem): List<ConversationItem> {
        val index = indexOfFirst { it.id == item.id }
        return if (index < 0) this + item else mapIndexed { at, existing -> if (at == index) item else existing }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(fleet: FleetRepository, sessionId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return ConversationViewModel(fleet, sessionId) as T
                }
            }
    }
}
