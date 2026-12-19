package io.lakio.dorsal.ui.dashboard

import io.lakio.dorsal.FakeOrcaClient
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentFilter
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.FleetCounters
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The dashboard's view model: the counters stay global, the sections and the rows follow the filter. */
@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var job: Job

    @BeforeEach
    fun setUp() {
        // The view model's scope is the Main dispatcher: the test gives it an unconfined one, so the
        // folded state is ready the moment the filter moves.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        job.cancel()
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the counters are global, the sections follow the snapshot and the pinned project leads`() {
        val vm = start(sampleFleet())

        assertEquals(FleetCounters(running = 1, needsYou = 1, done = 1, error = 0), vm.state.value.counters)
        assertEquals(listOf("two", "one"), vm.state.value.sections.map { it.project.id })
        assertEquals(listOf("one", "two"), vm.state.value.projectRows.map { it.project.id })
    }

    @Test
    fun `a state group filter narrows the sections and leaves the counters global`() {
        val vm = start(sampleFleet())

        vm.toggleStateGroup(setOf(AgentState.RUNNING))

        assertEquals(listOf("one"), vm.state.value.sections.map { it.project.id })
        assertEquals(listOf("a1"), vm.state.value.sections.single().agents.map { it.sessionId })
        assertEquals(FleetCounters(running = 1, needsYou = 1, done = 1, error = 0), vm.state.value.counters)
        assertEquals(setOf(AgentState.RUNNING), vm.state.value.filter.states)
    }

    @Test
    fun `the project filter keeps one section`() {
        val vm = start(sampleFleet())

        vm.setProject("two")

        assertEquals(listOf("two"), vm.state.value.sections.map { it.project.id })
        assertEquals(listOf("a3"), vm.state.value.sections.single().agents.map { it.sessionId })
        assertEquals("two", vm.state.value.filter.projectId)
    }

    @Test
    fun `the connection state reaches the screen state`() {
        val client = FakeOrcaClient(sampleFleet())
        val vm = DashboardViewModel(FleetRepository(client, scope))
        job = scope.launch { vm.state.collect { } }

        assertEquals(Connection(ConnectionState.CONNECTED), vm.state.value.connection)

        client.connectionState.value = Connection(ConnectionState.RECONNECTING, "the host went away")

        assertEquals(Connection(ConnectionState.RECONNECTING, "the host went away"), vm.state.value.connection)
    }

    /** The view model over the fake fleet, with a collector keeping its state folded. */
    private fun start(fleet: FleetSnapshot): DashboardViewModel {
        val vm = DashboardViewModel(FleetRepository(FakeOrcaClient(fleet), scope))
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    private fun sampleFleet(): FleetSnapshot = FleetSnapshot(
        projects = listOf(
            Project("two", "two", null, "main", "#1565C0", null, pinned = false, hidden = false),
            Project("one", "one", null, "main", "#2E7D32", null, pinned = true, hidden = false),
        ),
        worktrees = listOf(
            Worktree("w1", "one", "main", "/repos/one", null),
            Worktree("w2", "two", "main", "/repos/two", null),
        ),
        agents = listOf(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w1", AgentState.DONE),
            agent("a3", "w2", AgentState.NEEDS_REPLY),
        ),
    )

    private fun agent(id: String, worktreeId: String, state: AgentState) = Agent(
        sessionId = id,
        worktreeId = worktreeId,
        kind = AgentKind.CHAT,
        agentType = "claude",
        model = null,
        title = "Work on $id",
        state = state,
        updatedAt = 0L,
        lastMessage = null,
    )
}
