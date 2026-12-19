package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The model's read side (docs/SPEC.md, screens 2 and 3): the dashboard's four counters, global and per
 * project, and the filters that narrow the fleet. The counters are derived from the snapshot, never
 * stored (docs/ARCHITECTURE.md).
 */
class FleetQueriesTest {

    @Test
    fun `the counters count the fleet's states`() {
        val snapshot = fleet(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w1", AgentState.RUNNING),
            agent("a3", "w1", AgentState.NEEDS_APPROVAL),
            agent("a4", "w2", AgentState.NEEDS_REPLY),
            agent("a5", "w2", AgentState.DONE),
            agent("a6", "w1", AgentState.DONE),
            agent("a7", "w2", AgentState.ERROR),
            agent("a8", "w1", AgentState.PENDING),
            agent("a9", "w2", AgentState.STOPPED),
        )

        // The dashboard's four counters (docs/SPEC.md, screen 2): pending and stopped are in no counter.
        assertEquals(FleetCounters(running = 2, needsYou = 2, done = 2, error = 1), snapshot.counters())
    }

    @Test
    fun `the counters of a project count only its agents`() {
        val snapshot = fleet(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w2", AgentState.RUNNING),
            agent("a3", "w2", AgentState.ERROR),
        )

        assertEquals(FleetCounters(running = 1, needsYou = 0, done = 0, error = 0), snapshot.counters("p1"))
        assertEquals(FleetCounters(running = 1, needsYou = 0, done = 0, error = 1), snapshot.counters("p2"))
    }

    @Test
    fun `a filter keeps the agents of the project it names`() {
        val snapshot = fleet(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w2", AgentState.RUNNING),
        )

        val kept = snapshot.agentsMatching(AgentFilter(projectId = "p1"))

        assertEquals(listOf("a1"), kept.map { it.sessionId })
    }

    @Test
    fun `a filter keeps the states it names`() {
        val snapshot = fleet(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w1", AgentState.NEEDS_APPROVAL),
            agent("a3", "w2", AgentState.NEEDS_REPLY),
            agent("a4", "w1", AgentState.DONE),
        )

        val kept = snapshot.agentsMatching(AgentFilter(states = setOf(AgentState.NEEDS_APPROVAL, AgentState.NEEDS_REPLY)))

        assertEquals(listOf("a2", "a3"), kept.map { it.sessionId })
    }

    @Test
    fun `an empty filter keeps the whole fleet`() {
        val snapshot = fleet(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w2", AgentState.DONE),
        )

        val kept = snapshot.agentsMatching(AgentFilter())

        assertEquals(listOf("a1", "a2"), kept.map { it.sessionId })
    }

    private fun fleet(vararg agents: Agent): FleetSnapshot = FleetSnapshot(
        projects = listOf(
            Project("p1", "northwind-api", "harborline/northwind-api", "main", "#2E7D32", null, pinned = false, hidden = false),
            Project("p2", "atlas-web", "lumenworks/atlas-web", "main", "#1565C0", null, pinned = false, hidden = false),
        ),
        worktrees = listOf(
            Worktree("w1", "p1", "main", "/repos/northwind-api", null),
            Worktree("w2", "p2", "main", "/repos/atlas-web", null),
        ),
        agents = agents.toList(),
    )

    private fun agent(id: String, worktreeId: String, state: AgentState): Agent = Agent(
        sessionId = id,
        worktreeId = worktreeId,
        kind = AgentKind.CHAT,
        agentType = "claude",
        model = null,
        title = id,
        state = state,
        updatedAt = 0L,
        lastMessage = null,
    )
}
