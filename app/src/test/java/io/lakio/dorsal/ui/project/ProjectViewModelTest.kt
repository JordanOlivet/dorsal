package io.lakio.dorsal.ui.project

import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.ModelOption
import io.lakio.dorsal.domain.OrcaClient
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The project detail's view model: the snapshot narrowed, the settings written, the group actions. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProjectViewModelTest {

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
    fun `the state narrows the snapshot to the project, with its changes and activity`() {
        val state = subscribe().state.value

        assertEquals("p1", state.project?.id)
        assertEquals(listOf("a1", "a2"), state.agents.map { it.sessionId })
        assertEquals(listOf("w1"), state.changesWaiting.map { it.id })
        assertEquals(listOf("a1", "a2"), state.activity.map { it.sessionId })
        assertEquals(listOf("claude"), state.installed.map { it.type })
    }

    @Test
    fun `pinning and notifications write the settings and come back`() {
        val vm = subscribe()

        vm.togglePinned()
        vm.toggleNotifications()

        assertTrue(vm.state.value.pinned)
        assertFalse(vm.state.value.defaults.notifications)
    }

    @Test
    fun `interrupt all interrupts the project's running agents`() {
        val vm = subscribe()

        vm.interruptAllRunning()

        assertEquals(listOf("a1"), client.interrupted)
    }

    /** The view model over the scripted fleet and a settings file of its own, with a collector. */
    private fun subscribe(): ProjectViewModel {
        val vm = ProjectViewModel(FleetRepository(client, scope), settings, "p1")
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    /** The client the view model is wired to: one project, its worktree, two agents and a change. */
    private class ScriptedClient : OrcaClient {
        val fleet = MutableStateFlow(
            FleetSnapshot(
                projects = listOf(Project("p1", "one", null, "main", "#2E7D32", null, false, false)),
                worktrees = listOf(Worktree("w1", "p1", "feat/x", "/repos/one", null)),
                agents = listOf(
                    Agent("a1", "w1", AgentKind.CHAT, "claude", null, "The running work", AgentState.RUNNING, 5L, null),
                    Agent("a2", "w1", AgentKind.CHAT, "claude", null, "The done work", AgentState.DONE, 3L, null),
                ),
            ),
        )
        override val snapshot: Flow<FleetSnapshot> = fleet
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        override fun conversation(agentSessionId: String): Flow<ConversationEvent> =
            flowOf(ConversationEvent.Snapshot(emptyList()))

        override fun changes(worktreeId: String): Flow<List<FileChange>> = flowOf(
            listOf(FileChange("w1", "src/A.kt", null, ChangeStatus.MODIFIED, 1, 0, "the patch")),
        )

        override val installedAgents: Flow<List<InstalledAgent>> =
            flowOf(listOf(InstalledAgent("claude", listOf(ModelOption("opus", "Opus"), ModelOption("sonnet", "Sonnet")))))

        val interrupted = mutableListOf<String>()
        override suspend fun interrupt(agentSessionId: String) {
            interrupted += agentSessionId
        }

        override suspend fun send(agentSessionId: String, text: String) = Unit

        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) = Unit

        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) = Unit

        override suspend fun launch(spec: AgentLaunch): String = error("unused by this test")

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
