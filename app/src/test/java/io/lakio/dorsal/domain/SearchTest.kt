package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The drawer's search (docs/SPEC.md, screen 4): across projects, on the name and the last message. */
class SearchTest {

    private val fleet = FleetSnapshot(
        projects = listOf(Project("p1", "one", null, "main", "#2E7D32", null, false, false)),
        worktrees = listOf(Worktree("w1", "p1", "main", "/repos/one", null)),
        agents = listOf(
            agent("a1", "Fix the parser", "claude", "The parser is fixed."),
            agent("a2", "Ship the release", "opencode", null),
        ),
    )

    @Test
    fun `an empty query keeps the whole fleet`() {
        assertEquals(listOf("a1", "a2"), fleet.search("").map { it.sessionId })
        assertEquals(listOf("a1", "a2"), fleet.search("   ").map { it.sessionId })
    }

    @Test
    fun `the query matches a title, whatever its case`() {
        assertEquals(listOf("a1"), fleet.search("PARSER").map { it.sessionId })
    }

    @Test
    fun `the query matches the last message`() {
        assertEquals(listOf("a1"), fleet.search("is fixed").map { it.sessionId })
    }

    @Test
    fun `the query matches the agent type`() {
        assertEquals(listOf("a2"), fleet.search("OpenCode").map { it.sessionId })
    }

    @Test
    fun `an unknown query keeps nothing`() {
        assertEquals(emptyList<Agent>(), fleet.search("nothing here"))
    }

    private fun agent(id: String, title: String, agentType: String, lastMessage: String?) = Agent(
        sessionId = id,
        worktreeId = "w1",
        kind = AgentKind.CHAT,
        agentType = agentType,
        model = null,
        title = title,
        state = AgentState.DONE,
        updatedAt = 0L,
        lastMessage = lastMessage,
    )
}
