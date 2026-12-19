package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The notifications' pure core (docs/SPEC.md "Notifications"): the changes between two snapshots that
 * Dorsal tells the user about — an agent finished, failed or needs them. The two "needs" states are
 * one kind, so an agent moving from one to the other does not notify twice.
 */
class FleetEventsTest {

    @Test
    fun `the first snapshot notifies nothing`() {
        // The baseline anchors at the first snapshot: a launch never fires the fleet it loads.
        val snapshot = fleet(agent("a1", "w1", AgentState.DONE), agent("a2", "w2", AgentState.NEEDS_REPLY))

        assertEquals(emptyList<AgentEvent>(), FleetEvents.between(null, snapshot))
    }

    @Test
    fun `an agent reaching done notifies finished`() {
        val before = fleet(agent("a1", "w1", AgentState.RUNNING))
        val after = fleet(agent("a1", "w1", AgentState.DONE))

        assertEquals(listOf(AgentEventKind.FINISHED), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `an agent reaching error notifies failed`() {
        val before = fleet(agent("a1", "w1", AgentState.RUNNING))
        val after = fleet(agent("a1", "w1", AgentState.ERROR))

        assertEquals(listOf(AgentEventKind.FAILED), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `an agent blocked for approval notifies needs`() {
        val before = fleet(agent("a1", "w1", AgentState.RUNNING))
        val after = fleet(agent("a1", "w1", AgentState.NEEDS_APPROVAL))

        assertEquals(listOf(AgentEventKind.NEEDS), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `an agent waiting for reply notifies needs`() {
        val before = fleet(agent("a1", "w1", AgentState.RUNNING))
        val after = fleet(agent("a1", "w1", AgentState.NEEDS_REPLY))

        assertEquals(listOf(AgentEventKind.NEEDS), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `an agent moving from approval to reply notifies nothing`() {
        // Both are "needs you": one notification already told the user.
        val before = fleet(agent("a1", "w1", AgentState.NEEDS_APPROVAL))
        val after = fleet(agent("a1", "w1", AgentState.NEEDS_REPLY))

        assertEquals(emptyList<AgentEvent>(), FleetEvents.between(before, after))
    }

    @Test
    fun `an unchanged state notifies nothing`() {
        val before = fleet(agent("a1", "w1", AgentState.DONE))
        val after = fleet(agent("a1", "w1", AgentState.DONE))

        assertEquals(emptyList<AgentEvent>(), FleetEvents.between(before, after))
    }

    @Test
    fun `an agent moving from pending to running notifies nothing`() {
        val before = fleet(agent("a1", "w1", AgentState.PENDING))
        val after = fleet(agent("a1", "w1", AgentState.RUNNING))

        assertEquals(emptyList<AgentEvent>(), FleetEvents.between(before, after))
    }

    @Test
    fun `an agent appearing already needing notifies needs`() {
        val before = fleet()
        val after = fleet(agent("a1", "w1", AgentState.NEEDS_REPLY))

        assertEquals(listOf(AgentEventKind.NEEDS), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `an agent appearing done notifies finished`() {
        val before = fleet()
        val after = fleet(agent("a1", "w1", AgentState.DONE))

        assertEquals(listOf(AgentEventKind.FINISHED), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `an agent appearing running notifies nothing`() {
        val before = fleet()
        val after = fleet(agent("a1", "w1", AgentState.RUNNING))

        assertEquals(emptyList<AgentEvent>(), FleetEvents.between(before, after))
    }

    @Test
    fun `an agent moving from needs to error notifies failed`() {
        val before = fleet(agent("a1", "w1", AgentState.NEEDS_APPROVAL))
        val after = fleet(agent("a1", "w1", AgentState.ERROR))

        assertEquals(listOf(AgentEventKind.FAILED), FleetEvents.between(before, after).map { it.kind })
    }

    @Test
    fun `the event carries the project of the agent's worktree`() {
        val before = fleet(agent("a1", "w2", AgentState.RUNNING))
        val after = fleet(agent("a1", "w2", AgentState.DONE))

        val events = FleetEvents.between(before, after)

        assertEquals(1, events.size)
        assertEquals("p2", events.single().projectId)
        assertEquals("a1", events.single().agent.sessionId)
    }

    @Test
    fun `an agent whose worktree is gone carries no project`() {
        val before = FleetSnapshot(
            projects = fleet().projects,
            worktrees = listOf(Worktree("w1", "p1", "main", "/repos/northwind-api", null)),
            agents = listOf(agent("a1", "w1", AgentState.RUNNING)),
        )
        val after = FleetSnapshot(
            projects = before.projects,
            worktrees = emptyList(),
            agents = listOf(agent("a1", "w1", AgentState.DONE)),
        )

        val events = FleetEvents.between(before, after)

        assertEquals(1, events.size)
        assertEquals(null, events.single().projectId)
    }

    @Test
    fun `every agent that changed notifies`() {
        val before = fleet(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w2", AgentState.RUNNING),
            agent("a3", "w1", AgentState.RUNNING),
        )
        val after = fleet(
            agent("a1", "w1", AgentState.DONE),
            agent("a2", "w2", AgentState.ERROR),
            agent("a3", "w1", AgentState.RUNNING),
        )

        val events = FleetEvents.between(before, after)

        assertEquals(listOf("a1", "a2"), events.map { it.agent.sessionId })
        assertEquals(listOf(AgentEventKind.FINISHED, AgentEventKind.FAILED), events.map { it.kind })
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
