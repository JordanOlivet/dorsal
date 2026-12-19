package io.lakio.dorsal

import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.OrcaClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The OrcaClient the view models are tested against: a snapshot the test sets and the calls it
 * records. It lives in the test sources, next to the tests that drive it.
 */
class FakeOrcaClient(
    initial: FleetSnapshot = FleetSnapshot(emptyList(), emptyList(), emptyList()),
) : OrcaClient {

    val fleet = MutableStateFlow(initial)
    override val snapshot: Flow<FleetSnapshot> = fleet

    val conversationFlow = flowOf<ConversationEvent>(ConversationEvent.Snapshot(emptyList()))
    override fun conversation(agentSessionId: String): Flow<ConversationEvent> = conversationFlow

    val changesFlow = flowOf<List<FileChange>>(emptyList())
    override fun changes(worktreeId: String): Flow<List<FileChange>> = changesFlow

    val sent = mutableListOf<Pair<String, String>>()
    override suspend fun send(agentSessionId: String, text: String) {
        sent += agentSessionId to text
    }

    val launched = mutableListOf<AgentLaunch>()
    override suspend fun launch(spec: AgentLaunch): String {
        launched += spec
        return "fake-1"
    }

    override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) = Unit

    override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) = Unit

    override suspend fun interrupt(agentSessionId: String) = Unit

    override suspend fun restart(agentSessionId: String) = Unit
}
