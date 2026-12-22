package io.lakio.dorsal.ui.launch

import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.ModelOption
import io.lakio.dorsal.domain.OrcaClient
import io.lakio.dorsal.domain.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The new agent's view model: the choices fold, and the launch fans out over projects and count. */
@OptIn(ExperimentalCoroutinesApi::class)
class LaunchViewModelTest {

    @TempDir
    lateinit var tempDir: File

    private val client = ScriptedClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var job: Job? = null
    private lateinit var settings: SettingsStore

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        settings = SettingsStore(File(tempDir, "settings.json"), scope)
    }

    @AfterEach
    fun tearDown() {
        job?.cancel()
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the choices fold into the state, with the project's base branch`() {
        val vm = subscribe(preselected = "p1")

        vm.setAgentType("claude")
        vm.setModel("opus")
        vm.setKind(AgentKind.TERMINAL)
        vm.setPrompt("Fix the parser")
        vm.setCount(3)

        val state = vm.state.value
        assertEquals(setOf("p1"), state.selectedProjectIds)
        assertEquals("claude", state.agentType)
        assertEquals("opus", state.model)
        assertEquals(AgentKind.TERMINAL, state.kind)
        assertEquals("Fix the parser", state.prompt)
        assertEquals(3, state.count)
        assertEquals("main", state.baseBranch)
    }

    @Test
    fun `the launch fans the prompt over the projects and the count`() {
        val vm = subscribe(preselected = "p1")
        vm.toggleProject("p2")
        vm.setAgentType("claude")
        vm.setPrompt("Fix the parser")
        vm.setCount(2)
        var launched = 0

        vm.launch { launched += 1 }

        assertEquals(1, launched)
        assertEquals(4, client.launched.size)
        assertEquals(setOf("p1", "p2"), client.launched.map { it.projectId }.toSet())
        assertEquals("Fix the parser", client.launched.first().prompt)
        assertEquals("claude", client.launched.first().agentType)
    }

    @Test
    fun `the count stays inside its bounds`() {
        val vm = subscribe(preselected = "p1")

        vm.setCount(9)

        assertEquals(4, vm.state.value.count)
    }

    /** The view model over the scripted fleet and a settings file of its own, with a collector. */
    private fun subscribe(preselected: String?): LaunchViewModel {
        val vm = LaunchViewModel(FleetRepository(client, scope), settings, preselected)
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    /** The client the view model is wired to: two projects, the catalogue, and the launches recorded. */
    private class ScriptedClient : OrcaClient {
        val fleet = MutableStateFlow(
            FleetSnapshot(
                projects = listOf(
                    Project("p1", "one", null, "main", "#2E7D32", null, false, false),
                    Project("p2", "two", null, "main", "#1565C0", null, false, false),
                ),
                worktrees = emptyList(),
                agents = emptyList(),
            ),
        )
        override val snapshot: Flow<FleetSnapshot> = fleet
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        override val installedAgents: Flow<List<InstalledAgent>> =
            flowOf(listOf(InstalledAgent("claude", listOf(ModelOption("opus", "Opus"), ModelOption("sonnet", "Sonnet")))))

        val launched = mutableListOf<AgentLaunch>()
        override suspend fun launch(spec: AgentLaunch): String {
            launched += spec
            return "fake-${launched.size}"
        }

        override fun conversation(agentSessionId: String): Flow<ConversationEvent> =
            flowOf(ConversationEvent.Snapshot(emptyList()))

        override fun changes(worktreeId: String): Flow<List<FileChange>> = flowOf(emptyList())

        override suspend fun send(agentSessionId: String, text: String) = Unit

        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) = Unit

        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) = Unit

        override suspend fun interrupt(agentSessionId: String) = Unit

        override suspend fun restart(agentSessionId: String) = Unit

        override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) = Unit

        override suspend fun discardChanges(worktreeId: String) = Unit

        override suspend fun commitAndPush(worktreeId: String, message: String) = Unit

        override suspend fun mergePullRequest(worktreeId: String) = Unit

        override suspend fun cloneProject(url: String): String = error("unused by this test")

        override suspend fun addProjectFolder(path: String): String = error("unused by this test")

        override suspend fun renameProject(projectId: String, name: String) = Unit

        override suspend fun setProjectHidden(projectId: String, hidden: Boolean) = Unit

        override suspend fun setProjectBaseBranch(projectId: String, branch: String) = Unit
    }
}
