package io.lakio.dorsal.data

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The repository folds the client's snapshot into a StateFlow and passes the rest through. */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetRepositoryTest {

    @Test
    fun `the snapshot starts empty and takes the client's emissions`() = runTest {
        val client = FakeOrcaClient()
        val repository = FleetRepository(client, backgroundScope)
        runCurrent()
        assertEquals(FleetSnapshot(emptyList(), emptyList(), emptyList()), repository.snapshot.value)

        val fleet = FleetSnapshot(
            projects = listOf(Project("p1", "Demo", "owner/demo", "main", "#737373", null, false, false)),
            worktrees = listOf(Worktree("w1", "p1", "main", "/repos/demo", null)),
            agents = listOf(
                Agent("a1", "w1", AgentKind.CHAT, "claude", null, "First work", AgentState.RUNNING, 0L, null),
            ),
        )
        client.fleet.value = fleet
        runCurrent()
        assertEquals(fleet, repository.snapshot.value)
    }

    @Test
    fun `the repository marks when the fleet first arrived`() = runTest {
        val client = FakeOrcaClient()
        val repository = FleetRepository(client, backgroundScope)
        runCurrent()
        assertFalse(repository.snapshotReceived.value, "the repository's placeholder counts as arrived")

        client.fleet.value = fleetOf("p1", "First")
        runCurrent()
        assertTrue(repository.snapshotReceived.value)
    }

    @Test
    fun `the mark follows the source — a switch un-marks it until the new client speaks`() = runTest {
        val first = FakeOrcaClient()
        val second = FakeOrcaClient()
        val source = MutableStateFlow<OrcaClient>(first)
        val repository = FleetRepository(source, backgroundScope)
        runCurrent()

        first.fleet.value = fleetOf("p1", "First")
        runCurrent()
        assertTrue(repository.snapshotReceived.value)

        source.value = second
        runCurrent()
        assertFalse(repository.snapshotReceived.value, "the switch left the old mark standing")

        second.fleet.value = fleetOf("p2", "Second")
        runCurrent()
        assertTrue(repository.snapshotReceived.value)
    }

    @Test
    fun `the reads and the writes reach the client`() = runTest {
        val client = FakeOrcaClient()
        val repository = FleetRepository(client, backgroundScope)

        // The conversation and the changes follow the source, so they never complete: a collector
        // reads them, a toList() would hang on the StateFlow that feeds the flatMapLatest.
        val conversations = mutableListOf<ConversationEvent>()
        val changes = mutableListOf<List<FileChange>>()
        backgroundScope.launch { repository.conversation("a1").collect { conversations += it } }
        backgroundScope.launch { repository.changes("w1").collect { changes += it } }
        runCurrent()
        assertEquals(listOf(ConversationEvent.Snapshot(emptyList())), conversations)
        assertEquals(listOf(emptyList<FileChange>()), changes)
        repository.send("a1", "hello")
        assertEquals("a1" to "hello", client.sent)
    }

    @Test
    fun `the conversation follows the source switch`() = runTest {
        val first = FakeOrcaClient()
        val second = FakeOrcaClient()
        first.conversationFlow = flowOf(ConversationEvent.Removed("from-first"))
        second.conversationFlow = flowOf(ConversationEvent.Removed("from-second"))
        val source = MutableStateFlow<OrcaClient>(first)
        val repository = FleetRepository(source, backgroundScope)

        val seen = mutableListOf<ConversationEvent>()
        backgroundScope.launch { repository.conversation("a1").collect { seen += it } }
        runCurrent()
        assertEquals(listOf(ConversationEvent.Removed("from-first")), seen)

        source.value = second
        runCurrent()
        assertEquals(
            listOf(ConversationEvent.Removed("from-first"), ConversationEvent.Removed("from-second")),
            seen,
        )
    }

    @Test
    fun `the switch of the source folds the new client's snapshot and writes`() = runTest {
        val first = FakeOrcaClient()
        val second = FakeOrcaClient()
        val source = MutableStateFlow<OrcaClient>(first)
        val repository = FleetRepository(source, backgroundScope)
        runCurrent()

        first.fleet.value = fleetOf("p1", "First")
        runCurrent()
        assertEquals("First", repository.snapshot.value.projects.single().name)

        source.value = second
        second.fleet.value = fleetOf("p2", "Second")
        runCurrent()
        assertEquals("Second", repository.snapshot.value.projects.single().name)

        repository.send("a2", "hello")
        assertEquals("a2" to "hello", second.sent)
    }

    @Test
    fun `the repository tracks the last hour of an opened chat conversation`() = runTest {
        val client = FakeOrcaClient()
        val repository = FleetRepository(client, backgroundScope)
        client.fleet.value = fleetWith(AgentKind.CHAT, "a1")
        client.conversationFlow = flowOf(
            // The Snapshot's order does not matter: the max of its items is the conversation's hour.
            ConversationEvent.Snapshot(
                listOf(
                    Message("i1", 3_000L, Role.ASSISTANT, "one"),
                    Message("i2", 1_000L, Role.ASSISTANT, "two"),
                ),
            ),
            // A streamed item arriving late never moves the conversation back.
            ConversationEvent.Item(Message("i3", 2_000L, Role.USER, "three")),
            // A removal says nothing about the hour: the activity stands.
            ConversationEvent.Removed("i3"),
        )
        runCurrent()
        backgroundScope.launch { repository.conversation("a1").collect { } }
        runCurrent()
        assertEquals(3_000L, repository.lastActivity.value["a1"], "the latest hour the conversation showed")
    }

    @Test
    fun `a terminal conversation tracks no activity`() = runTest {
        val client = FakeOrcaClient()
        val repository = FleetRepository(client, backgroundScope)
        client.fleet.value = fleetWith(AgentKind.TERMINAL, "a1", updatedAt = 5_000L)
        client.conversationFlow = flowOf(
            ConversationEvent.Snapshot(listOf(Message("i1", 5_000L, Role.ASSISTANT, "one"))),
        )
        runCurrent()
        backgroundScope.launch { repository.conversation("a1").collect { } }
        runCurrent()
        assertTrue(
            repository.lastActivity.value.isEmpty(),
            "a terminal item's hour is the agent's clock standing in, not conversation activity",
        )
    }

    @Test
    fun `an item with no hour tracks nothing`() = runTest {
        val client = FakeOrcaClient()
        val repository = FleetRepository(client, backgroundScope)
        client.fleet.value = fleetWith(AgentKind.CHAT, "a1")
        client.conversationFlow = flowOf(
            ConversationEvent.Snapshot(listOf(Message("i1", 0L, Role.ASSISTANT, "one"))),
        )
        runCurrent()
        backgroundScope.launch { repository.conversation("a1").collect { } }
        runCurrent()
        assertTrue(repository.lastActivity.value.isEmpty(), "a journal item with no observedAt reads 0, not an hour")
    }

    @Test
    fun `the switch of the source clears the tracked activity`() = runTest {
        val first = FakeOrcaClient()
        val second = FakeOrcaClient()
        first.fleet.value = fleetWith(AgentKind.CHAT, "a1")
        first.conversationFlow = flowOf(
            ConversationEvent.Snapshot(listOf(Message("i1", 1_000L, Role.ASSISTANT, "one"))),
        )
        val source = MutableStateFlow<OrcaClient>(first)
        val repository = FleetRepository(source, backgroundScope)
        runCurrent()
        backgroundScope.launch { repository.conversation("a1").collect { } }
        runCurrent()
        assertEquals(1_000L, repository.lastActivity.value["a1"])

        source.value = second
        runCurrent()
        assertTrue(repository.lastActivity.value.isEmpty(), "the old source's activity is not the new fleet's")
    }

    private fun fleetWith(kind: AgentKind, sessionId: String, updatedAt: Long = 0L) = FleetSnapshot(
        projects = listOf(Project("p1", "Demo", null, "main", "#737373", null, false, false)),
        worktrees = listOf(Worktree("w1", "p1", "main", "/repos/demo", null)),
        agents = listOf(Agent(sessionId, "w1", kind, "claude", null, "Agent", AgentState.RUNNING, updatedAt, null)),
    )

    private fun fleetOf(projectId: String, name: String) = FleetSnapshot(
        projects = listOf(Project(projectId, name, null, "main", "#737373", null, false, false)),
        worktrees = emptyList(),
        agents = emptyList(),
    )

    /** The client the repository is wired to: a snapshot the test sets, and the calls it records.
     * It speaks only when it has a fleet, as the real clients do — the demo starts on its fleet,
     * the remote one emits its first fold or its cache (RemoteOrcaClient) — so the repository's
     * "first arrival" mark means what it means in production (R-1.6, N.6). */
    private class FakeOrcaClient : OrcaClient {
        val fleet = MutableStateFlow<FleetSnapshot?>(null)
        override val snapshot: Flow<FleetSnapshot> = flow {
            fleet.collect { folded -> if (folded != null) emit(folded) }
        }
        override val connection: StateFlow<Connection> =
            MutableStateFlow(Connection(ConnectionState.CONNECTED))

        var conversationFlow = flowOf<ConversationEvent>(ConversationEvent.Snapshot(emptyList()))
        override fun conversation(agentSessionId: String): Flow<ConversationEvent> = conversationFlow

        val changesFlow = flowOf<List<FileChange>>(emptyList())
        override fun changes(worktreeId: String): Flow<List<FileChange>> = changesFlow

        var sent: Pair<String, String>? = null
        override suspend fun send(agentSessionId: String, text: String) {
            sent = agentSessionId to text
        }

        override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) {
            error("unused by this test")
        }

        override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) {
            error("unused by this test")
        }

        override suspend fun launch(spec: AgentLaunch): String = error("unused by this test")

        override suspend fun interrupt(agentSessionId: String) {
            error("unused by this test")
        }

        override suspend fun restart(agentSessionId: String) {
            error("unused by this test")
        }

        override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) {
            error("unused by this test")
        }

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
