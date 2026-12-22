package io.lakio.dorsal.ui.addproject

import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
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

/** The add-project's view model: the projects as they are, and the writes it passes on. */
@OptIn(ExperimentalCoroutinesApi::class)
class AddProjectViewModelTest {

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
    fun `the state holds the projects and the writes reach the client`() {
        val vm = subscribe()

        assertEquals(listOf("one"), vm.state.value.projects.map { it.name })

        vm.clone("https://github.com/o/r.git")
        vm.addFolder("/repos/notes")
        vm.rename("p1", "renamed")
        vm.setHidden("p1", true)

        assertEquals(listOf("https://github.com/o/r.git"), client.cloned)
        assertEquals(listOf("/repos/notes"), client.folders)
        assertEquals(listOf("p1" to "renamed"), client.renamed)
        assertEquals(listOf("p1" to true), client.hidden)
    }

    /** The view model over the scripted client, with a collector keeping its state folded. */
    private fun subscribe(): AddProjectViewModel {
        val vm = AddProjectViewModel(FleetRepository(client, scope))
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    /** The client the view model is wired to: one project and the writes recorded. */
    private class ScriptedClient : OrcaClient {
        val fleet = MutableStateFlow(
            FleetSnapshot(
                projects = listOf(Project("p1", "one", null, "main", "#2E7D32", null, false, false)),
                worktrees = emptyList(),
                agents = emptyList(),
            ),
        )
        override val snapshot: Flow<FleetSnapshot> = fleet
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        val cloned = mutableListOf<String>()
        override suspend fun cloneProject(url: String): String {
            cloned += url
            return "fake-1"
        }

        val folders = mutableListOf<String>()
        override suspend fun addProjectFolder(path: String): String {
            folders += path
            return "fake-2"
        }

        val renamed = mutableListOf<Pair<String, String>>()
        override suspend fun renameProject(projectId: String, name: String) {
            renamed += projectId to name
        }

        val hidden = mutableListOf<Pair<String, Boolean>>()
        override suspend fun setProjectHidden(projectId: String, hidden: Boolean) {
            this.hidden += projectId to hidden
        }

        override fun conversation(agentSessionId: String): Flow<ConversationEvent> =
            flowOf(ConversationEvent.Snapshot(emptyList()))

        override fun changes(worktreeId: String): Flow<List<FileChange>> = flowOf(emptyList())

        override suspend fun send(agentSessionId: String, text: String) = Unit

        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) = Unit

        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) = Unit

        override suspend fun launch(spec: AgentLaunch): String = error("unused by this test")

        override suspend fun interrupt(agentSessionId: String) = Unit

        override suspend fun restart(agentSessionId: String) = Unit

        override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) = Unit

        override val installedAgents: Flow<List<InstalledAgent>> = flowOf(emptyList())

        override suspend fun discardChanges(worktreeId: String) = Unit

        override suspend fun commitAndPush(worktreeId: String, message: String) = Unit

        override suspend fun mergePullRequest(worktreeId: String) = Unit

        override suspend fun setProjectBaseBranch(projectId: String, branch: String) = Unit
    }
}
