package io.lakio.dorsal.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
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
 * agent they belong to, for its title, its state and the input bar, and the error that stopped the
 * read, when the conversation could not be opened (a terminal agent until R-2, a dead session). */
data class ConversationState(
    val items: List<ConversationItem>,
    val agent: Agent?,
    val loadError: String? = null,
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

    val state: StateFlow<ConversationState> = combine(items, loadError, fleet.snapshot) { current, error, snapshot ->
        ConversationState(
            items = current,
            agent = snapshot.agents.singleOrNull { it.sessionId == sessionId },
            loadError = error,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = ConversationState(items = emptyList(), agent = null),
    )

    init {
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
