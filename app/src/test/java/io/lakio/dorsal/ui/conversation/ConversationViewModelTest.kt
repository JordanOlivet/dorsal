package io.lakio.dorsal.ui.conversation

import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ApprovalIntent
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The conversation's view model: the events fold into items, the intents reach the client. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {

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
    fun `the snapshot opens the conversation and a streamed item replaces itself`() {
        val vm = subscribe(viewModel())
        client.events.tryEmit(ConversationEvent.Snapshot(listOf(message("m1", "On it."))))
        client.events.tryEmit(ConversationEvent.Item(message("m1", "On it. The whole reply.")))

        assertEquals(listOf("On it. The whole reply."), vm.state.value.items.filterIsInstance<Message>().map { it.text })
    }

    @Test
    fun `the agent comes from the snapshot`() {
        val vm = subscribe(viewModel())

        assertEquals("a1", vm.state.value.agent?.sessionId)
    }

    @Test
    fun `a removal takes the item away`() {
        val vm = subscribe(viewModel())
        client.events.tryEmit(ConversationEvent.Snapshot(listOf(message("m1", "One"), message("m2", "Two"))))
        client.events.tryEmit(ConversationEvent.Removed("m1"))

        assertEquals(listOf("m2"), vm.state.value.items.map { it.id })
    }

    @Test
    fun `a failed read ends in the load error, never in a crash`() {
        client.conversationFailure = "the host never answered agent.read"
        val vm = subscribe(viewModel())

        assertEquals("the host never answered agent.read", vm.state.value.loadError)
        assertEquals(emptyList<String>(), vm.state.value.items.map { it.id })
    }

    @Test
    fun `the intents reach the client`() {
        val vm = viewModel()

        vm.send("hello")
        vm.interrupt()
        vm.respondToApproval("ap1", ApprovalIntent.ALLOW_ONCE)
        vm.respondToQuestion("q1", "yes")
        vm.restart()

        assertEquals(listOf("a1" to "hello"), client.sent)
        assertEquals(listOf("a1"), client.interrupted)
        assertEquals(listOf(Triple("a1", "ap1", ApprovalIntent.ALLOW_ONCE)), client.approvals)
        assertEquals(listOf(Triple("a1", "q1", "yes")), client.questions)
        assertEquals(listOf("a1"), client.restarted)
    }

    // The ended terminal's relaunch (R-2.11): the agent leaves the fleet the moment its terminal
    // dies, and the relaunch carries what the agent held — the worktree, the CLI, the model.

    @Test
    fun `the ended terminal's relaunch target comes from the agent the fleet held`() {
        val custom = terminalAliveClient()
        val vm = subscribe(viewModel(custom))
        // The agent leaves the fleet: its terminal died on its own (R-2.11).
        custom.fleet.value = FleetSnapshot(emptyList(), emptyList(), emptyList())

        val ended = vm.state.value.endedTerminal
        assertEquals(EndedTerminal("w7", "claude", "opus"), ended)
        assertEquals(null, vm.state.value.agent)
    }

    @Test
    fun `the relaunch opens a new agent in the ended terminal's worktree`() {
        val custom = terminalAliveClient()
        val vm = subscribe(viewModel(custom))
        custom.fleet.value = FleetSnapshot(emptyList(), emptyList(), emptyList())

        vm.relaunch()

        assertEquals(listOf(Triple("w7", "claude", "opus")), custom.relaunched)
        assertEquals(Relaunch(), vm.state.value.relaunch)
    }

    @Test
    fun `the relaunch failure stands on the state, in the host's words`() {
        val custom = terminalAliveClient()
        custom.relaunchFailure = "the host refused the launch"
        val vm = subscribe(viewModel(custom))
        custom.fleet.value = FleetSnapshot(emptyList(), emptyList(), emptyList())

        vm.relaunch()

        assertEquals("the host refused the launch", vm.state.value.relaunch.error)
        assertEquals(false, vm.state.value.relaunch.running)
    }

    @Test
    fun `a double tap opens one agent, not two`() {
        val custom = terminalAliveClient()
        val gate = CompletableDeferred<Unit>()
        custom.relaunchGate = gate
        val vm = subscribe(viewModel(custom))
        custom.fleet.value = FleetSnapshot(emptyList(), emptyList(), emptyList())

        vm.relaunch()
        vm.relaunch()
        gate.complete(Unit)

        assertEquals(1, custom.relaunched.size)
    }

    @Test
    fun `a chat agent that leaves the fleet shows no ended terminal`() {
        val vm = subscribe(viewModel())

        client.fleet.value = FleetSnapshot(emptyList(), emptyList(), emptyList())

        assertEquals(null, vm.state.value.endedTerminal)
    }

    @Test
    fun `the relaunch without an ended terminal does nothing`() {
        val vm = subscribe(viewModel())

        vm.relaunch()

        assertEquals(emptyList<Triple<String, String, String?>>(), client.relaunched)
    }

    /** A client whose fleet holds the terminal agent the conversation opens on (R-2.11): the test
     * takes the agent away once the view model has captured it. */
    private fun terminalAliveClient(): ScriptedClient {
        val custom = ScriptedClient()
        custom.fleet.value = FleetSnapshot(
            projects = listOf(Project("p1", "one", null, "main", "#2E7D32", null, false, false)),
            worktrees = listOf(Worktree("w7", "p1", "main", "/repos/one", null)),
            agents = listOf(
                Agent("a1", "w7", AgentKind.TERMINAL, "claude", "opus", "The work", AgentState.RUNNING, 0L, null),
            ),
        )
        return custom
    }

    private fun viewModel(client: OrcaClient = this.client) =
        ConversationViewModel(FleetRepository(client, scope), "a1")

    /** The state stops folding when nothing collects it: keep a collector, as the screen does. */
    private fun subscribe(vm: ConversationViewModel): ConversationViewModel {
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    private fun message(id: String, text: String) = Message(id, 0L, Role.ASSISTANT, text)

    /** The client the view model is wired to: scripted conversation events and recorded calls. */
    private class ScriptedClient : OrcaClient {
        val fleet = MutableStateFlow(
            FleetSnapshot(
                projects = listOf(Project("p1", "one", null, "main", "#2E7D32", null, false, false)),
                worktrees = listOf(Worktree("w1", "p1", "main", "/repos/one", null)),
                agents = listOf(
                    Agent("a1", "w1", AgentKind.CHAT, "claude", null, "The work", AgentState.RUNNING, 0L, null),
                ),
            ),
        )
        override val snapshot: Flow<FleetSnapshot> = fleet
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        val events = MutableSharedFlow<ConversationEvent>(extraBufferCapacity = 16)
        var conversationFailure: String? = null
        override fun conversation(agentSessionId: String): Flow<ConversationEvent> =
            conversationFailure?.let { failure -> flow { throw IllegalStateException(failure) } } ?: events

        override fun changes(worktreeId: String): Flow<List<FileChange>> = flowOf(emptyList())

        val sent = mutableListOf<Pair<String, String>>()
        override suspend fun send(agentSessionId: String, text: String) {
            sent += agentSessionId to text
        }

        val approvals = mutableListOf<Triple<String, String, ApprovalIntent>>()
        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) {
            approvals += Triple(agentSessionId, approvalItemId, intent)
        }

        val questions = mutableListOf<Triple<String, String, String>>()
        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) {
            questions += Triple(agentSessionId, questionItemId, answer)
        }

        val interrupted = mutableListOf<String>()
        override suspend fun interrupt(agentSessionId: String) {
            interrupted += agentSessionId
        }

        val restarted = mutableListOf<String>()
        override suspend fun restart(agentSessionId: String) {
            restarted += agentSessionId
        }

        val relaunched = mutableListOf<Triple<String, String, String?>>()
        var relaunchFailure: String? = null
        var relaunchGate: CompletableDeferred<Unit>? = null
        override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) {
            relaunched += Triple(worktreeId, agentType, model)
            relaunchGate?.await()
            relaunchFailure?.let { throw IllegalStateException(it) }
        }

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
