package io.lakio.dorsal.ui.approvals

import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Approval
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ApprovalKind
import io.lakio.dorsal.domain.ApprovalOption
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.OrcaClient
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.Worktree
import io.lakio.dorsal.data.FleetRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The approvals' view model: the agents that need a person, newest first, with what waits. */
@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalsViewModelTest {

    private val client = ScriptedClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var job: Job? = null

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        job?.cancel()
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the agents that need a person come newest first, with their pending approval`() {
        val vm = subscribe(ApprovalsViewModel(FleetRepository(client, scope)))
        client.conversations.getValue("a1").tryEmit(
            ConversationEvent.Snapshot(
                listOf(
                    approval("ap1", "Run the suite"),
                    Message("m1", 0L, Role.ASSISTANT, "Before that."),
                ),
            ),
        )

        val entries = vm.state.value.entries
        assertEquals(listOf("a2", "a1"), entries.map { it.agent.sessionId })
        assertEquals(listOf("Run the suite"), entries.last().pendingApprovals.map { it.approval.title })
    }

    @Test
    fun `answering in place reaches the client`() {
        val vm = subscribe(ApprovalsViewModel(FleetRepository(client, scope)))
        client.conversations.getValue("a1").tryEmit(ConversationEvent.Snapshot(listOf(approval("ap1", "Run the suite"))))

        vm.respondToApproval("a1", "ap1", ApprovalIntent.ALLOW_ONCE)

        assertEquals(listOf(Triple("a1", "ap1", ApprovalIntent.ALLOW_ONCE)), client.approvals)
    }

    @Test
    fun `a conversation that cannot be read leaves the screen standing and says so`() {
        // The terminal agent of the scripted fleet: its transcript read fails, as one on a real host
        // can. The other agent keeps its place, and the screen says what failed rather than showing
        // an agent with nothing pending as if nothing waited (R-2.2, E.6).
        client.unreadable += "a2"
        val vm = subscribe(ApprovalsViewModel(FleetRepository(client, scope)))
        client.conversations.getValue("a1").tryEmit(
            ConversationEvent.Snapshot(listOf(approval("ap1", "Run the suite")))
        )

        val state = vm.state.value
        assertEquals(listOf("a2", "a1"), state.entries.map { it.agent.sessionId })
        assertEquals(listOf("Run the suite"), state.entries.last().pendingApprovals.map { it.approval.title })
        assertEquals(
            "the conversation of a2 could not be read: the host never answered agent.read",
            state.readError,
        )
    }

    private fun approval(id: String, title: String) = ApprovalItem(
        id = id,
        at = 0L,
        approval = Approval(
            agentSessionId = "a1",
            kind = ApprovalKind.SHELL_COMMAND,
            title = title,
            detail = "npm test",
            options = listOf(ApprovalOption("o1", "Allow once", ApprovalIntent.ALLOW_ONCE)),
        ),
        answeredWith = null,
    )

    /** The state stops folding when nothing collects it: keep a collector, as the screen does. */
    private fun subscribe(vm: ApprovalsViewModel): ApprovalsViewModel {
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    /** The client the view model is wired to: a fleet and one conversation flow per agent. */
    private class ScriptedClient : OrcaClient {
        val fleet = MutableStateFlow(
            FleetSnapshot(
                projects = listOf(Project("p1", "one", null, "main", "#2E7D32", null, false, false)),
                worktrees = listOf(Worktree("w1", "p1", "main", "/repos/one", null)),
                agents = listOf(
                    agent("a1", AgentKind.CHAT, AgentState.NEEDS_APPROVAL, 2L),
                    agent("a2", AgentKind.TERMINAL, AgentState.NEEDS_REPLY, 3L),
                    agent("a3", AgentKind.CHAT, AgentState.DONE, 1L),
                ),
            ),
        )
        override val snapshot: Flow<FleetSnapshot> = fleet
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        val conversations = mutableMapOf<String, MutableSharedFlow<ConversationEvent>>()

        /** The agents whose conversation read fails: the screen must stand, not die with it. */
        val unreadable = mutableSetOf<String>()

        override fun conversation(agentSessionId: String): Flow<ConversationEvent> =
            if (agentSessionId in unreadable) {
                flow { throw IllegalStateException("the host never answered agent.read") }
            } else {
                conversations.getOrPut(agentSessionId) { MutableSharedFlow(extraBufferCapacity = 16) }
            }

        override fun changes(worktreeId: String): Flow<List<FileChange>> = flowOf(emptyList())

        val approvals = mutableListOf<Triple<String, String, ApprovalIntent>>()
        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) {
            approvals += Triple(agentSessionId, approvalItemId, intent)
        }

        override suspend fun send(agentSessionId: String, text: String) = Unit

        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) = Unit

        override suspend fun interrupt(agentSessionId: String) = Unit

        override suspend fun restart(agentSessionId: String) = Unit

        override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) = Unit

        override suspend fun launch(spec: AgentLaunch): String = error("unused by this test")

        override val installedAgents: Flow<List<InstalledAgent>> = flowOf(emptyList())

        override suspend fun discardChanges(worktreeId: String) = Unit

        override suspend fun commitAndPush(worktreeId: String, message: String) = Unit

        override suspend fun mergePullRequest(worktreeId: String) = Unit

        override suspend fun cloneProject(url: String): String = "fake-project"

        override suspend fun addProjectFolder(path: String): String = "fake-project"

        override suspend fun renameProject(projectId: String, name: String) = Unit

        override suspend fun setProjectHidden(projectId: String, hidden: Boolean) = Unit

        override suspend fun setProjectBaseBranch(projectId: String, branch: String) = Unit
    }

}

private fun agent(id: String, kind: AgentKind, state: AgentState, updatedAt: Long) = Agent(
    sessionId = id,
    worktreeId = "w1",
    kind = kind,
    agentType = "claude",
    model = null,
    title = "Work on $id",
    state = state,
    updatedAt = updatedAt,
    lastMessage = null,
)
