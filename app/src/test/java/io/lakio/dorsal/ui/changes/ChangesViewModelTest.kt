package io.lakio.dorsal.ui.changes

import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.OrcaClient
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

/** The changes' view model: the worktree's changes and the actions Orca offers on them. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangesViewModelTest {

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
    fun `the state holds the worktree's changes and the file read`() {
        val vm = subscribe()

        val state = vm.state.value
        assertEquals(listOf("src/A.kt"), state.files.map { it.path })
        assertEquals("src/A.kt", state.selected?.path)

        vm.select("src/A.kt")
        assertEquals("src/A.kt", vm.state.value.selected?.path)
    }

    @Test
    fun `the actions reach the client`() {
        val vm = subscribe()

        vm.discard()
        vm.commitAndPush("The review's fixes")
        vm.mergePullRequest()

        assertEquals(listOf("w1"), client.discarded)
        assertEquals(listOf("w1" to "The review's fixes"), client.committed)
        assertEquals(listOf("w1"), client.merged)
    }

    /** The view model over the scripted fleet, with a collector keeping its state folded. */
    private fun subscribe(): ChangesViewModel {
        val vm = ChangesViewModel(FleetRepository(client, scope), "w1")
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    /** The client the view model is wired to: one changed file and the actions recorded. */
    private class ScriptedClient : OrcaClient {
        val changes = MutableStateFlow(
            listOf(FileChange("w1", "src/A.kt", null, ChangeStatus.MODIFIED, 1, 1, "@@ -1,2 +1,2 @@\n-old\n+new")),
        )

        override val snapshot: Flow<FleetSnapshot> = flowOf(FleetSnapshot(emptyList(), emptyList(), emptyList()))
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        override fun conversation(agentSessionId: String): Flow<ConversationEvent> =
            flowOf(ConversationEvent.Snapshot(emptyList()))

        override fun changes(worktreeId: String): Flow<List<FileChange>> = changes

        val discarded = mutableListOf<String>()
        override suspend fun discardChanges(worktreeId: String) {
            discarded += worktreeId
        }

        val committed = mutableListOf<Pair<String, String>>()
        override suspend fun commitAndPush(worktreeId: String, message: String) {
            committed += worktreeId to message
        }

        val merged = mutableListOf<String>()
        override suspend fun mergePullRequest(worktreeId: String) {
            merged += worktreeId
        }

        override suspend fun send(agentSessionId: String, text: String) = Unit

        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) = Unit

        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) = Unit

        override suspend fun launch(spec: AgentLaunch): String = error("unused by this test")

        override suspend fun interrupt(agentSessionId: String) = Unit

        override suspend fun restart(agentSessionId: String) = Unit

        override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) = Unit

        override val installedAgents: Flow<List<io.lakio.dorsal.domain.InstalledAgent>> = flowOf(emptyList())

        override suspend fun cloneProject(url: String): String = error("unused by this test")

        override suspend fun addProjectFolder(path: String): String = error("unused by this test")

        override suspend fun renameProject(projectId: String, name: String) = Unit

        override suspend fun setProjectHidden(projectId: String, hidden: Boolean) = Unit

        override suspend fun setProjectBaseBranch(projectId: String, branch: String) = Unit
    }
}
