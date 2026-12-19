package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.AgentState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The listings parsers of docs/PROTOCOL.md section 7: the fields Orca answers with, the boundaries
// Dorsal validates (the colour and the repository URL) and the joins the model relies on.
class OrcaParsersTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun array(text: String) = json.parseToJsonElement(text).jsonArray

    @Test
    fun `a git repo yields its project with the owner repo and the icon`() {
        val repos = array(
            """[{"id":"r1","displayName":"setup","kind":"git","badgeColor":"#1A2B3C",
                "gitRemoteIdentity":{"canonicalKey":"github.com/JordanOlivet/claude-setup"},
                "repoIcon":{"type":"image","src":"https://example.test/icon.png"}}]"""
        )
        val project = parseProjects(repos, mapOf("r1" to "main")) { }.single()
        assertEquals("r1", project.id)
        assertEquals("setup", project.name)
        assertEquals("JordanOlivet/claude-setup", project.ownerRepo)
        assertEquals("main", project.mainBranch)
        assertEquals("#1A2B3C", project.color)
        assertEquals("https://example.test/icon.png", project.icon?.src)
    }

    @Test
    fun `a folder repo has no owner repo and an invalid colour logs and falls back`() {
        val logs = mutableListOf<String>()
        val repos = array("""[{"id":"r2","displayName":"home","kind":"folder","badgeColor":"nope"}]""")
        val project = parseProjects(repos, emptyMap(), logs::add).single()
        assertNull(project.ownerRepo)
        assertEquals("#737373", project.color)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("r2"))
    }

    @Test
    fun `the main branch comes from the main worktree, refs stripped`() {
        val worktrees = array(
            """[{"id":"w1","repoId":"r1","branch":"refs/heads/main","isMainWorktree":true},
                {"id":"w2","repoId":"r1","branch":"refs/heads/other","isMainWorktree":false}]"""
        )
        assertEquals(mapOf("r1" to "main"), mainBranchesOf(worktrees))
    }

    @Test
    fun `a worktree joins its project by the repo id and carries its pull request`() {
        val worktrees = array(
            """[{"id":"w1","repoId":"r1","branch":"refs/heads/x","path":"/tmp/w1",
                "linkedPR":{"number":7,"url":"https://example.test/pr/7","title":"the title"}}]"""
        )
        val worktree = parseWorktrees(worktrees).single()
        assertEquals("r1", worktree.projectId)
        assertEquals("x", worktree.branch)
        assertEquals(7, worktree.linkedPullRequest?.number)
        assertEquals("the title", worktree.linkedPullRequest?.title)
    }

    @Test
    fun `an agent maps its state and an unknown state logs and stays pending`() {
        val logs = mutableListOf<String>()
        val agents = array(
            """[{"orcaSessionId":"s1","kind":"terminal","agent":"claude","state":"working",
                "worktreeId":"w1","title":"t","updatedAt":42,"lastAssistantMessage":"m"},
               {"orcaSessionId":"s2","kind":"chat","agent":"codex","state":"strange","worktreeId":"w1"}]"""
        )
        val parsed = parseAgents(agents, logs::add)
        assertEquals("s1", parsed[0].sessionId)
        assertEquals("claude", parsed[0].agentType)
        assertEquals(AgentState.RUNNING, parsed[0].state)
        assertEquals(42L, parsed[0].updatedAt)
        assertEquals("m", parsed[0].lastMessage)
        assertEquals(AgentState.PENDING, parsed[1].state)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("s2"))
    }
}
