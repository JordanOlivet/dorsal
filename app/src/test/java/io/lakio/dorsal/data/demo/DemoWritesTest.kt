package io.lakio.dorsal.data.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The writes the screens of docs/SPEC.md 8 to 10 ask of Orca, and the demo's answers to them. */
class DemoWritesTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    private fun client() = DemoOrcaClient(scope)

    @Test
    fun `discarding a worktree's changes empties what the screen shows`() = runTest {
        val client = client()
        val worktreeId = worktreeWithChanges(client)
        assertTrue(client.changes(worktreeId).first().isNotEmpty())

        client.discardChanges(worktreeId)

        assertEquals(emptyList<io.lakio.dorsal.domain.FileChange>(), client.changes(worktreeId).first())
    }

    @Test
    fun `committing and pushing a worktree's changes empties them too`() = runTest {
        val client = client()
        val worktreeId = worktreeWithChanges(client)

        client.commitAndPush(worktreeId, "The review's fixes")

        assertEquals(emptyList<io.lakio.dorsal.domain.FileChange>(), client.changes(worktreeId).first())
    }

    @Test
    fun `cloning a GitHub project adds it to the fleet`() = runTest {
        val client = client()

        val id = client.cloneProject("https://github.com/harborline/another-repo.git")

        val project = client.snapshot.first().projects.single { it.id == id }
        assertEquals("another-repo", project.name)
        assertEquals("harborline/another-repo", project.ownerRepo)
    }

    @Test
    fun `opening a folder on the host adds it without an owner repo`() = runTest {
        val client = client()

        val id = client.addProjectFolder("/repos/local-notes")

        val project = client.snapshot.first().projects.single { it.id == id }
        assertEquals("local-notes", project.name)
        assertEquals(null, project.ownerRepo)
    }

    @Test
    fun `renaming and hiding a project reach the snapshot`() = runTest {
        val client = client()

        client.renameProject("atlas-web", "atlas-web-renamed")
        client.setProjectHidden("quarry-cli", true)

        val projects = client.snapshot.first().projects
        assertEquals("atlas-web-renamed", projects.single { it.id == "atlas-web" }.name)
        assertTrue(projects.single { it.id == "quarry-cli" }.hidden)
    }

    @Test
    fun `the default base branch follows the project`() = runTest {
        val client = client()

        client.setProjectBaseBranch("atlas-web", "develop")

        assertEquals("develop", client.snapshot.first().projects.single { it.id == "atlas-web" }.mainBranch)
    }

    @Test
    fun `the installed agents come with their models`() = runTest {
        val installed = client().installedAgents.first()

        assertEquals(listOf("claude", "opencode", "codex"), installed.map { it.type })
        assertTrue(installed.first().models.isNotEmpty())
    }

    /** A worktree whose conversation carries a diff: the demo's changes read from those. */
    private suspend fun worktreeWithChanges(client: DemoOrcaClient): String =
        client.snapshot.first().worktrees.first { client.changes(it.id).first().isNotEmpty() }.id
}
