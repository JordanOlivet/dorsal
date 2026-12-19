package io.lakio.dorsal.data.demo

import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.AgentStates
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.DiffItem
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.domain.ToolCall
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The shape of the demo fleet (docs/SPEC.md "Demo mode", and the mission prompt §3.2): at least four
 * credible projects in different languages, at least four agents each, chat and terminal agents in
 * every state, conversations with tool calls, approvals, questions and diffs. The states are read
 * through [AgentStates], so the script drives the same mapping the remote client will.
 */
class DemoFleetTest {

    // A fixed instant: the script's timestamps are relative to it, so the assertions are deterministic.
    private val now = 1_766_000_000_000L

    @Test
    fun `the fleet is four projects of four agents`() {
        val fleet = demoFleet(now)

        assertEquals(4, fleet.projects.size)
        assertEquals(16, fleet.agents.size)
    }

    @Test
    fun `the projects are distinct and carry a GitHub repo`() {
        val fleet = demoFleet(now)

        assertEquals(4, fleet.projects.mapTo(mutableSetOf()) { it.name }.size)
        assertEquals(4, fleet.projects.mapTo(mutableSetOf()) { it.color }.size)
        assertTrue(fleet.projects.all { project -> project.ownerRepo?.count { it == '/' } == 1 })
        assertTrue(fleet.projects.none { it.hidden } && fleet.projects.count { it.pinned } == 1)
    }

    @Test
    fun `every agent hangs on a worktree of the fleet`() {
        val fleet = demoFleet(now)
        val worktreeIds = fleet.worktrees.mapTo(mutableSetOf()) { it.id }

        assertEquals(fleet.worktrees.size, worktreeIds.size)
        assertTrue(fleet.agents.all { it.worktreeId in worktreeIds })
        assertTrue(fleet.worktrees.all { worktree -> fleet.projects.any { it.id == worktree.projectId } })
    }

    @Test
    fun `the session ids are unique`() {
        val fleet = demoFleet(now)

        assertEquals(fleet.agents.size, fleet.agents.mapTo(mutableSetOf()) { it.sessionId }.size)
    }

    @Test
    fun `the fleet covers every state Dorsal shows`() {
        val states = demoFleet(now).agents.mapTo(mutableSetOf()) { dorsalStateOf(it) }

        assertEquals(AgentState.entries.toSet(), states)
    }

    @Test
    fun `the fleet mixes chat and terminal agents`() {
        val kinds = demoFleet(now).agents.mapTo(mutableSetOf()) { it.kind }

        assertEquals(setOf(AgentKind.CHAT, AgentKind.TERMINAL), kinds)
    }

    @Test
    fun `every agent has a conversation and a last message, except the ones that have not reported`() {
        val fleet = demoFleet(now)

        assertTrue(fleet.agents.all { it.items.isNotEmpty() })
        assertTrue(
            fleet.agents.all { it.lastMessage != null || dorsalStateOf(it) == AgentState.PENDING },
        )
    }

    @Test
    fun `the conversations carry tool calls, an approval, a question and a diff waiting`() {
        val items = demoFleet(now).agents.flatMap { it.items }

        assertTrue(items.any { it is ToolCall })
        assertTrue(items.any { it is ApprovalItem && it.answeredWith == null })
        assertTrue(items.any { it is QuestionItem && it.answeredWith == null })
        assertTrue(items.any { it is DiffItem })
    }

    @Test
    fun `every running agent has a message being written`() {
        val running = demoFleet(now).agents.filter { dorsalStateOf(it) == AgentState.RUNNING }

        assertTrue(running.isNotEmpty())
        assertTrue(running.all { it.writing != null })
    }

    private fun dorsalStateOf(script: AgentScript): AgentState =
        AgentStates.dorsalState(script.reported, script.pendingApproval, script.endedInError, script.interrupted)
}
