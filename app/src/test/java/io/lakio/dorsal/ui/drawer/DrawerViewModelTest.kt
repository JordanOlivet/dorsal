package io.lakio.dorsal.ui.drawer

import io.lakio.dorsal.FakeOrcaClient
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.Worktree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.TimeZone

/** The drawer's view model: the conversations grouped by project, then by day, and narrowed by query. */
@OptIn(ExperimentalCoroutinesApi::class)
class DrawerViewModelTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var job: Job
    private lateinit var originalZone: TimeZone

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @AfterEach
    fun tearDown() {
        job.cancel()
        scope.cancel()
        Dispatchers.resetMain()
        TimeZone.setDefault(originalZone)
    }

    @Test
    fun `the conversations group by project, then by day, the newest day first`() {
        val vm = start(sampleFleet())

        val groups = vm.state.value.groups
        assertEquals(listOf("one", "two"), groups.map { it.project.id })
        assertEquals(listOf(2L, 1L), groups.first().days.map { it.epochDay })
        assertEquals(listOf("a1"), groups.first().days.first().agents.map { it.sessionId })
        assertEquals(listOf("a3"), groups.first().days.last().agents.map { it.sessionId })
    }

    @Test
    fun `the query narrows the conversations`() {
        val vm = start(sampleFleet())

        vm.setQuery("parser")

        assertEquals(listOf("one"), vm.state.value.groups.map { it.project.id })
        assertEquals(listOf("a1"), vm.state.value.groups.single().days.single().agents.map { it.sessionId })
    }

    @Test
    fun `the days group on the device zone, not on the UTC day`() {
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"))
        // 00:30 on the 19th in the device zone is 22:30 UTC on the 18th: the day is the local one.
        val localMorningOfTheNextDay = LocalDateTime.of(2026, 12, 19, 0, 30).toInstant(ZoneOffset.ofHours(2)).toEpochMilli()

        val vm = start(fleetWithOneAgentUpdatedAt(localMorningOfTheNextDay))

        assertEquals(listOf(LocalDate.of(2026, 12, 19).toEpochDay()), vm.state.value.groups.single().days.map { it.epochDay })
    }

    @Test
    fun `the days group on the conversation's last activity where the fleet holds one`() {
        val client = FakeOrcaClient(sampleFleet())
        client.conversationFlow = flowOf(
            ConversationEvent.Snapshot(listOf(Message("i1", 3 * DAY_MS, Role.ASSISTANT, "newest"))),
        )
        val repository = FleetRepository(client, scope)
        val vm = DrawerViewModel(repository)
        job = scope.launch { vm.state.collect { } }
        scope.launch { repository.conversation("a1").collect { } }

        // a1's row says two days, its opened conversation showed three: the day is the activity's.
        val groups = vm.state.value.groups
        assertEquals(listOf(3L, 1L), groups.first().days.map { it.epochDay })
        assertEquals(listOf("a1"), groups.first().days.first().agents.map { it.sessionId })
    }

    /** The view model over the fake fleet, with a collector keeping its state folded. */
    private fun start(fleet: FleetSnapshot): DrawerViewModel {
        val vm = DrawerViewModel(FleetRepository(FakeOrcaClient(fleet), scope))
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    private fun sampleFleet(): FleetSnapshot = FleetSnapshot(
        projects = listOf(
            Project("one", "one", null, "main", "#2E7D32", null, false, false),
            Project("two", "two", null, "main", "#1565C0", null, false, false),
        ),
        worktrees = listOf(
            Worktree("w1", "one", "main", "/repos/one", null),
            Worktree("w2", "two", "main", "/repos/two", null),
        ),
        agents = listOf(
            agent("a1", "w1", "Fix the parser", DAY_2_MS),
            agent("a3", "w1", "Write the tests", DAY_1_MS),
            agent("a2", "w2", "Ship the release", DAY_1_MS),
        ),
    )

    private fun fleetWithOneAgentUpdatedAt(at: Long): FleetSnapshot = FleetSnapshot(
        projects = listOf(Project("one", "one", null, "main", "#2E7D32", null, false, false)),
        worktrees = listOf(Worktree("w1", "one", "main", "/repos/one", null)),
        agents = listOf(agent("a1", "w1", "Fix the parser", at)),
    )

    private fun agent(id: String, worktreeId: String, title: String, at: Long) = Agent(
        sessionId = id,
        worktreeId = worktreeId,
        kind = AgentKind.CHAT,
        agentType = "claude",
        model = null,
        title = title,
        state = AgentState.DONE,
        updatedAt = at,
        lastMessage = null,
    )

    private companion object {
        const val DAY_MS = 86_400_000L
        const val DAY_1_MS = DAY_MS
        const val DAY_2_MS = 2 * DAY_MS
    }
}
