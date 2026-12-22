package io.lakio.dorsal.data.demo

import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.parseDiff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The demo client (docs/ARCHITECTURE.md: `DemoOrcaClient`, the scripted fleet and its simulated
 * streaming). The tests run on virtual time: the demo's `delay` is skipped, so the streaming is
 * asserted piece by piece without waiting for it (decision D.2 of the journal).
 */
// The client streams a chunk every 24 ms, so 100 ms of virtual time leaves a scripted writing under
// way, a few chunks in: enough to interrupt it or to send over it.
private const val MID_STREAM_MS = 100L

@OptIn(ExperimentalCoroutinesApi::class)
class DemoOrcaClientTest {

    // A fixed instant, so the fleet's timestamps and the client's clock agree.
    private val now = 1_766_000_000_000L

    @Test
    fun `the snapshot is the scripted fleet`() = runTest {
        val snapshot = client(this).snapshot.first()

        assertEquals(4, snapshot.projects.size)
        assertEquals(16, snapshot.agents.size)
        val worktreeIds = snapshot.worktrees.mapTo(mutableSetOf()) { it.id }
        assertTrue(snapshot.agents.all { it.worktreeId in worktreeIds })
    }

    @Test
    fun `the agents carry the states the mapping gives`() = runTest {
        val byId = client(this).snapshot.first().agents.associateBy { it.sessionId }

        assertEquals(AgentState.RUNNING, byId.getValue("nw-a1").state)
        assertEquals(AgentState.NEEDS_APPROVAL, byId.getValue("nw-a2").state)
        assertEquals(AgentState.NEEDS_REPLY, byId.getValue("nw-a3").state)
        assertEquals(AgentState.DONE, byId.getValue("nw-a4").state)
        assertEquals(AgentState.ERROR, byId.getValue("aw-a3").state)
        assertEquals(AgentState.PENDING, byId.getValue("aw-a4").state)
        assertEquals(AgentState.STOPPED, byId.getValue("q-a3").state)
    }

    @Test
    fun `the conversation streams the message being written, piece by piece`() = runTest {
        val client = client(this)
        val script = demoFleet(now).agents.single { it.sessionId == "nw-a1" }

        val events = eventsWhile(client, "nw-a1")

        val opened = events.first() as ConversationEvent.Snapshot
        assertEquals(script.items.size, opened.items.size)
        val streamed = events.drop(1).map { event -> (event as ConversationEvent.Item).item as Message }
        assertTrue(streamed.size > 1)
        assertEquals(1, streamed.mapTo(mutableSetOf()) { it.id }.size)
        assertEquals(script.writing?.text, streamed.last().text)
        assertTrue(streamed.zipWithNext().all { (before, after) -> after.text.startsWith(before.text) })
    }

    @Test
    fun `interrupting stops the agent and the writing under way`() = runTest {
        val client = client(this)
        val writing = requireNotNull(demoFleet(now).agents.single { it.sessionId == "nw-a1" }.writing)
        val events = mutableListOf<ConversationEvent>()
        val job = launch { client.conversation("nw-a1").collect { events += it } }
        advanceTimeBy(MID_STREAM_MS)
        val midStream = events.size
        assertTrue(midStream > 1, "the writing never started")
        // The writing is under way, not finished: the interrupt has something to stop.
        assertTrue(streamedText(events).length < writing.text.length, "the writing finished before the interrupt")

        client.interrupt("nw-a1")
        advanceUntilIdle()
        job.cancel()

        assertEquals(AgentState.STOPPED, client.snapshot.first().agents.single { it.sessionId == "nw-a1" }.state)
        // The stream stopped with the interrupt: not one chunk arrived after it.
        assertEquals(midStream, events.size)
    }

    @Test
    fun `sending appends the message and streams a reply`() = runTest {
        val client = client(this)

        val events = eventsWhile(client, "q-a1") { client.send("q-a1", "line and column, please") }

        val messages = events.mapNotNull { event -> (event as? ConversationEvent.Item)?.item as? Message }
        assertEquals("line and column, please", messages.first { it.role == Role.USER }.text)
        val reply = messages.filter { it.role == Role.ASSISTANT }
        assertTrue(reply.size > 1)
        assertTrue(reply.last().text.startsWith(reply.first().text))
        val agent = client.snapshot.first().agents.single { it.sessionId == "q-a1" }
        assertEquals(AgentState.RUNNING, agent.state)
        // The agent answered: its last message is the reply it just wrote, not what the user sent.
        assertEquals(reply.last().text, agent.lastMessage)
        assertEquals(reply.last().text, (opened(client, "q-a1").last() as Message).text)
    }

    @Test
    fun `sending while the agent is writing streams the reply`() = runTest {
        val client = client(this)
        val writing = requireNotNull(demoFleet(now).agents.single { it.sessionId == "nw-a1" }.writing)
        val events = mutableListOf<ConversationEvent>()
        val job = launch { client.conversation("nw-a1").collect { events += it } }
        advanceTimeBy(MID_STREAM_MS)
        // A writing that had finished would swallow nothing: the send has to meet one under way.
        assertTrue(streamedText(events).length < writing.text.length, "the writing finished before the send")

        client.send("nw-a1", "keep going")
        advanceUntilIdle()
        job.cancel()

        // The reply is the message that is not the scripted writing: it must arrive, not be swallowed
        // by the writing that was under way.
        val replies = events.mapNotNull { event -> (event as? ConversationEvent.Item)?.item as? Message }
            .filter { it.role == Role.ASSISTANT && it.id != writing.itemId }
        assertTrue(replies.isNotEmpty(), "the reply never streamed")
    }

    @Test
    fun `a message sent while the launch reports is not cancelled mid-text`() = runTest {
        val client = client(this)

        val sessionId = client.launch(
            AgentLaunch("quarry-cli", "main", AgentKind.CHAT, "claude", "claude-sonnet-5-5", "Add a --version flag"),
        )
        // Sent inside the report's delay: the agent is already answering when the report comes.
        client.send(sessionId, "hello")
        advanceUntilIdle()

        val replies = opened(client, sessionId).filterIsInstance<Message>().filter { it.role == Role.ASSISTANT }
        // One reply, written to the end: the report does not cancel a message under way to stream over it.
        assertEquals(1, replies.mapTo(mutableSetOf()) { it.id }.size)
    }

    @Test
    fun `answering an approval resumes the agent`() = runTest {
        val client = client(this)

        client.respondToApproval("nw-a2", "nw-a2-ap1", ApprovalIntent.ALLOW_ONCE)
        advanceUntilIdle()

        assertEquals(AgentState.RUNNING, client.snapshot.first().agents.single { it.sessionId == "nw-a2" }.state)
        val approval = opened(client, "nw-a2").filterIsInstance<ApprovalItem>().single()
        assertEquals(ApprovalIntent.ALLOW_ONCE, approval.answeredWith)
    }

    @Test
    fun `answering an approval sets the agent writing again`() = runTest {
        val client = client(this)

        client.respondToApproval("nw-a2", "nw-a2-ap1", ApprovalIntent.ALLOW_ONCE)
        advanceUntilIdle()

        // An agent back to work writes something: the dashboard does not announce a silence.
        assertTrue(opened(client, "nw-a2").last() is Message, "the agent resumed without writing anything")
    }

    @Test
    fun `answering a question resumes the agent`() = runTest {
        val client = client(this)

        client.respondToQuestion("nw-a3", "nw-a3-q1", "Add tests only")
        advanceUntilIdle()

        assertEquals(AgentState.RUNNING, client.snapshot.first().agents.single { it.sessionId == "nw-a3" }.state)
        val question = opened(client, "nw-a3").filterIsInstance<QuestionItem>().single()
        assertEquals("Add tests only", question.answeredWith)
    }

    @Test
    fun `launching an agent gives it a worktree, pending then running`() = runTest {
        val client = client(this)

        val sessionId = client.launch(
            AgentLaunch("quarry-cli", "main", AgentKind.CHAT, "claude", "claude-sonnet-5-5", "Add a --version flag"),
        )

        val launched = client.snapshot.first()
        assertEquals(AgentState.PENDING, launched.agents.single { it.sessionId == sessionId }.state)
        assertTrue(launched.worktrees.any { it.projectId == "quarry-cli" && it.branch == "agent/$sessionId" })

        advanceUntilIdle()
        assertEquals(AgentState.RUNNING, client.snapshot.first().agents.single { it.sessionId == sessionId }.state)
        val items = opened(client, sessionId)
        assertTrue(items.any { it is Message && it.role == Role.USER && it.text == "Add a --version flag" })
    }

    @Test
    fun `interrupting a launched agent before it reports keeps it from writing`() = runTest {
        val client = client(this)

        val sessionId = client.launch(
            AgentLaunch("quarry-cli", "main", AgentKind.CHAT, "claude", "claude-sonnet-5-5", "Add a --version flag"),
        )
        client.interrupt(sessionId)
        advanceUntilIdle()

        assertEquals(AgentState.STOPPED, client.snapshot.first().agents.single { it.sessionId == sessionId }.state)
        // The report never came: the agent was interrupted before it answered Orca, so it writes nothing.
        assertEquals(1, opened(client, sessionId).size)
    }

    @Test
    fun `restarting a stopped agent puts it to work`() = runTest {
        val client = client(this)

        client.restart("q-a3")
        advanceUntilIdle()

        assertEquals(AgentState.RUNNING, client.snapshot.first().agents.single { it.sessionId == "q-a3" }.state)
        assertTrue((opened(client, "q-a3").last() as Message).text.isNotEmpty())
    }

    @Test
    fun `relaunching in a worktree opens a new terminal agent there`() = runTest {
        val client = client(this)

        client.launchInWorktree("q-main", "claude", "claude-sonnet-5-5")
        advanceUntilIdle()

        val snapshot = client.snapshot.first()
        // The demo opens a new agent in the worktree that already exists, as the host does (R-2.11):
        // it brings no stopped one back, and it creates no worktree of its own.
        assertEquals(9, snapshot.worktrees.size)
        val relaunch = snapshot.agents.single { it.sessionId == "demo-a1" }
        assertEquals("q-main", relaunch.worktreeId)
        assertEquals(AgentKind.TERMINAL, relaunch.kind)
        assertEquals("claude", relaunch.agentType)
        assertEquals(AgentState.RUNNING, relaunch.state)
    }

    @Test
    fun `relaunching in a worktree the demo does not hold is an error`() = runTest {
        val client = client(this)

        // A worktree the fleet does not hold is a caller's bug, as an unknown agent is: no silent agent.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.launchInWorktree("no-such-worktree", "claude", null) }
        }
    }

    @Test
    fun `the changes of a worktree are the diffs its agents produced`() = runTest {
        val client = client(this)

        val changes = client.changes("nw-main").first()

        assertEquals(listOf("README.md"), changes.map { it.path })
    }

    @Test
    fun `the README diff parses into a hunk`() = runTest {
        val client = client(this)

        val readme = client.changes("nw-main").first().single { it.path == "README.md" }

        assertTrue(parseDiff(readme.patch).isNotEmpty(), "the README patch parses to no hunk")
    }

    @Test
    fun `the changes of an unknown worktree are an error, not an empty list`() = runTest {
        val client = client(this)

        // A worktree the fleet does not hold is a caller's bug, as an unknown agent is: no silent empty.
        assertThrows(IllegalArgumentException::class.java) { client.changes("no-such-worktree") }
    }

    private fun client(scope: CoroutineScope): DemoOrcaClient = DemoOrcaClient(scope, clock = { now })

    /** The conversation as it stands: the first event a collection emits. */
    private suspend fun opened(client: DemoOrcaClient, agentSessionId: String): List<ConversationItem> =
        (client.conversation(agentSessionId).first() as ConversationEvent.Snapshot).items

    /** The text of the last event: the message under way, growing chunk by chunk. */
    private fun streamedText(events: List<ConversationEvent>): String =
        ((events.last() as ConversationEvent.Item).item as Message).text

    /** Collects the conversation while [actions] run, on virtual time, and returns the events seen. */
    private suspend fun TestScope.eventsWhile(
        client: DemoOrcaClient,
        agentSessionId: String,
        actions: suspend () -> Unit = {},
    ): List<ConversationEvent> {
        val events = mutableListOf<ConversationEvent>()
        val job = launch { client.conversation(agentSessionId).collect { events += it } }
        advanceUntilIdle()
        actions()
        advanceUntilIdle()
        job.cancel()
        return events
    }
}
