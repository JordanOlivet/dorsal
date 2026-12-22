package io.lakio.dorsal.data.demo

import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.AgentStates
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.DiffItem
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.ModelOption
import io.lakio.dorsal.domain.OrcaAgentState
import io.lakio.dorsal.domain.OrcaClient
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.Worktree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// The demo implementation of OrcaClient (docs/ARCHITECTURE.md): the scripted fleet of DemoFleet, its
// states mapped by AgentStates exactly as the remote client's will be, and a simulated streaming — the
// message an agent is writing arrives a few characters at a time.
//
// There is no Orca behind it: the agents' work is scripted, and the streaming runs on the caller's
// clock, so a test on virtual time sees the whole exchange without waiting (decision D.2). What the
// demo does not simulate, and why: the connection state and the reconnection (R-1.5); the agents
// working while nobody watches their conversation — they write when it opens, the demo having no clock
// of its own; and anything an agent does beyond the script, a diff it produces or a test it runs.

private const val CHUNK_CHARS = 4
private const val STREAM_TICK_MS = 24L
private const val LAUNCH_REPORT_MS = 300L
private const val TITLE_CHARS = 48
private const val EVENT_BUFFER = 64

/** The reply the demo's agents give to a message or a launch: a demo has no model to answer with. */
private const val REPLY = "On it. I will carry on and report when the work is done."

class DemoOrcaClient(
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : OrcaClient {

    private val script = demoFleet(clock())
    private val projects: MutableList<Project> = script.projects.toMutableList()
    private val worktrees = script.worktrees.toMutableList()
    private var clones = 0

    // A LinkedHashMap: the dashboard lists the agents in the script's order, the launched ones after.
    private val agents = LinkedHashMap<String, DemoAgent>().also { built ->
        script.agents.forEach { agent -> built[agent.sessionId] = DemoAgent(agent, clock) }
    }
    private val fleet = MutableStateFlow(snapshotOf())
    private var launches = 0

    // The changes a worktree shows, re-emitted when the user discards or commits them: the demo
    // holds no git, so the diff sets are the ones the conversations carry, minus what is gone.
    private val changeVersions = MutableStateFlow(0)
    private val discarded = mutableSetOf<String>()
    private val committed = mutableSetOf<String>()

    override val snapshot: Flow<FleetSnapshot> = fleet

    // The demo has no host to lose: it is connected for the whole life of the client (R-1.5).
    override val connection: StateFlow<Connection> = MutableStateFlow(Connection(ConnectionState.CONNECTED))

    override fun conversation(agentSessionId: String): Flow<ConversationEvent> = flow {
        val agent = agent(agentSessionId)
        emit(ConversationEvent.Snapshot(agent.items.toList()))
        // The writing starts here rather than at construction: an agent writes when its conversation is
        // opened, so the pieces are seen streaming instead of already being there.
        startWriting(agent)
        agent.events.collect { emit(it) }
    }

    override fun changes(worktreeId: String): Flow<List<FileChange>> {
        requireWorktree(worktreeId)
        return changeVersions.map { changesOf(worktreeId) }
    }

    override suspend fun send(agentSessionId: String, text: String) {
        val agent = agent(agentSessionId)
        val message = Message(agent.nextItemId(), clock(), Role.USER, text)
        agent.items += message
        agent.events.emit(ConversationEvent.Item(message))
        agent.reported = OrcaAgentState.WORKING
        agent.interrupted = false
        agent.endedInError = false
        agent.lastMessage = text
        agent.updatedAt = clock()
        refresh()
        writeNow(agent, Writing(agent.nextItemId(), REPLY))
    }

    override suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) {
        val agent = agent(agentSessionId)
        val index = agent.items.indexOfFirst { it.id == approvalItemId }
        require(index >= 0) { "the conversation of $agentSessionId has no approval $approvalItemId" }
        val answered = (agent.items[index] as ApprovalItem).copy(answeredWith = intent)
        agent.items[index] = answered
        agent.events.emit(ConversationEvent.Item(answered))
        resume(agent)
    }

    override suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) {
        val agent = agent(agentSessionId)
        val index = agent.items.indexOfFirst { it.id == questionItemId }
        require(index >= 0) { "the conversation of $agentSessionId has no question $questionItemId" }
        val answered = (agent.items[index] as QuestionItem).copy(answeredWith = answer)
        agent.items[index] = answered
        agent.events.emit(ConversationEvent.Item(answered))
        resume(agent)
    }

    override suspend fun launch(spec: AgentLaunch): String {
        val project = projects.single { it.id == spec.projectId }
        launches += 1
        val sessionId = "demo-a$launches"
        // Orca gives every launched agent its own worktree; the demo does the same, on the project's
        // repository, so the project detail shows where the agent works.
        val worktree = Worktree("$sessionId-wt", spec.projectId, "agent/$sessionId", "/repos/${project.name}-$sessionId", null)
        worktrees += worktree
        val agent = DemoAgent(
            AgentScript(
                sessionId = sessionId,
                worktreeId = worktree.id,
                kind = spec.kind,
                agentType = spec.agentType,
                model = spec.model,
                title = spec.prompt.take(TITLE_CHARS),
                // Pending until its first report: a launched agent has not answered Orca yet.
                reported = null,
                minutesAgo = 0,
                lastMessage = null,
                items = listOf(Message("${sessionId}-prompt", clock(), Role.USER, spec.prompt)),
            ),
            clock,
        )
        agents[sessionId] = agent
        refresh()
        scope.launch {
            delay(LAUNCH_REPORT_MS)
            // The user may have interrupted it before it reported: a stopped agent does not start work.
            if (agent.interrupted) return@launch
            agent.reported = OrcaAgentState.WORKING
            // Nor may the report cancel a message under way: an agent answering the user keeps writing it.
            if (agent.writer == null) {
                agent.lastMessage = "Starting in its worktree."
                writeNow(agent, Writing(agent.nextItemId(), REPLY))
            }
            refresh()
        }
        return sessionId
    }

    override suspend fun interrupt(agentSessionId: String) {
        val agent = agent(agentSessionId)
        agent.interrupted = true
        agent.writing = null
        agent.writer?.cancel()
        agent.writer = null
        agent.lastMessage = "Interrupted by the user."
        agent.updatedAt = clock()
        refresh()
    }

    override suspend fun restart(agentSessionId: String) {
        val agent = agent(agentSessionId)
        agent.interrupted = false
        agent.endedInError = false
        agent.reported = OrcaAgentState.WORKING
        agent.lastMessage = "Restarted."
        agent.updatedAt = clock()
        refresh()
        writeNow(agent, Writing(agent.nextItemId(), REPLY))
    }

    // The relaunch of a terminal agent whose terminal has ended (R-2.11): the demo opens a new agent
    // in the worktree that already exists, as the host does — it does not bring a stopped one back.
    override suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?) {
        requireWorktree(worktreeId)
        launches += 1
        val sessionId = "demo-a$launches"
        val agent = DemoAgent(
            AgentScript(
                sessionId = sessionId,
                worktreeId = worktreeId,
                kind = AgentKind.TERMINAL,
                agentType = agentType,
                model = model,
                title = "Relaunch $launches",
                reported = null,
                minutesAgo = 0,
                lastMessage = null,
                items = emptyList(),
            ),
            clock,
        )
        agents[sessionId] = agent
        refresh()
        scope.launch {
            delay(LAUNCH_REPORT_MS)
            if (agent.interrupted) return@launch
            agent.reported = OrcaAgentState.WORKING
            // As in launch: the report may not cancel a message under way.
            if (agent.writer == null) {
                agent.lastMessage = "Starting in its worktree."
                writeNow(agent, Writing(agent.nextItemId(), REPLY))
            }
            refresh()
        }
        // The demo answers no session id: the screens reach the new agent through the fleet.
    }

    override val installedAgents: Flow<List<InstalledAgent>> = flowOf(
        listOf(
            InstalledAgent(
                "claude",
                listOf(ModelOption("opus", "Opus"), ModelOption("sonnet", "Sonnet"), ModelOption("haiku", "Haiku")),
            ),
            InstalledAgent("opencode", listOf(ModelOption("gpt-5", "GPT-5"), ModelOption("claude-sonnet", "Claude Sonnet"))),
            InstalledAgent("codex", listOf(ModelOption("gpt-5-codex", "GPT-5 Codex"))),
        ),
    )

    override suspend fun discardChanges(worktreeId: String) {
        requireWorktree(worktreeId)
        discarded += worktreeId
        changeVersions.value += 1
    }

    override suspend fun commitAndPush(worktreeId: String, message: String) {
        requireWorktree(worktreeId)
        committed += worktreeId
        changeVersions.value += 1
    }

    override suspend fun mergePullRequest(worktreeId: String) {
        // The demo models no merged pull request: Orca's answer carries that state, R-1.5 parses it.
        requireWorktree(worktreeId)
    }

    override suspend fun cloneProject(url: String): String = newProject(
        id = "cloned-${clones + 1}",
        name = url.substringAfterLast('/').removeSuffix(".git"),
        ownerRepo = url.substringAfter("github.com/").removeSuffix(".git"),
    )

    override suspend fun addProjectFolder(path: String): String = newProject(
        id = "folder-${clones + 1}",
        name = path.substringAfterLast('/'),
        ownerRepo = null,
    )

    override suspend fun renameProject(projectId: String, name: String) {
        updateProject(projectId) { it.copy(name = name) }
    }

    override suspend fun setProjectHidden(projectId: String, hidden: Boolean) {
        updateProject(projectId) { it.copy(hidden = hidden) }
    }

    override suspend fun setProjectBaseBranch(projectId: String, branch: String) {
        updateProject(projectId) { it.copy(mainBranch = branch) }
    }

    private fun newProject(id: String, name: String, ownerRepo: String?): String {
        clones += 1
        projects += Project(id, name, ownerRepo, "main", "#455A64", null, false, false)
        refresh()
        return id
    }

    private fun updateProject(projectId: String, transform: (Project) -> Project) {
        val index = projects.indexOfFirst { it.id == projectId }
        require(index >= 0) { "the demo fleet has no project $projectId" }
        projects[index] = transform(projects[index])
        refresh()
    }

    private fun requireWorktree(worktreeId: String) {
        require(worktrees.any { it.id == worktreeId }) { "the demo fleet has no worktree $worktreeId" }
    }

    private fun agent(agentSessionId: String): DemoAgent =
        agents[agentSessionId] ?: throw IllegalArgumentException("the demo fleet has no agent $agentSessionId")

    /** An answer puts the agent back to work: it writes again, so the dashboard shows work being done. */
    private fun resume(agent: DemoAgent) {
        agent.pendingApproval = false
        agent.reported = OrcaAgentState.WORKING
        agent.updatedAt = clock()
        refresh()
        writeNow(agent, Writing(agent.nextItemId(), REPLY))
    }

    /**
     * Starts a new message, cancelling whatever the agent was writing: an agent writes one message at
     * a time, and a reply sent over a writing under way must not be swallowed by it.
     */
    private fun writeNow(agent: DemoAgent, writing: Writing) {
        agent.writer?.cancel()
        agent.writer = null
        agent.writing = writing
        startWriting(agent)
    }

    /** Streams the message the agent is writing, a few characters at a time, into its conversation. */
    private fun startWriting(agent: DemoAgent) {
        val writing = agent.writing ?: return
        if (agent.writer != null) return
        agent.writer = scope.launch {
            delay(STREAM_TICK_MS)
            for (prefix in growingChunks(writing.text)) {
                val message = Message(writing.itemId, clock(), Role.ASSISTANT, prefix)
                upsert(agent, message)
                agent.events.emit(ConversationEvent.Item(message))
                agent.lastMessage = prefix
                agent.updatedAt = clock()
                refresh()
                delay(STREAM_TICK_MS)
            }
            agent.writing = null
            agent.writer = null
        }
    }

    /**
     * The files the agents of a worktree changed, taken from the diffs their conversations carry. A
     * worktree the fleet does not hold is a caller's bug, as an unknown agent is: it throws, rather
     * than answer an empty list that would read as "no changes waiting".
     */
    private fun changesOf(worktreeId: String): List<FileChange> {
        require(worktrees.any { it.id == worktreeId }) { "the demo fleet has no worktree $worktreeId" }
        if (worktreeId in discarded || worktreeId in committed) return emptyList()
        return agents.values
            .filter { it.script.worktreeId == worktreeId }
            .flatMap { agent -> agent.items.filterIsInstance<DiffItem>().map { it.change } }
    }

    private fun refresh() {
        fleet.value = snapshotOf()
    }

    private fun snapshotOf(): FleetSnapshot = FleetSnapshot(
        projects = projects.toList(),
        worktrees = worktrees.toList(),
        agents = agents.values.map { it.toAgent() },
    )

    private fun DemoAgent.toAgent(): Agent = Agent(
        sessionId = script.sessionId,
        worktreeId = script.worktreeId,
        kind = script.kind,
        agentType = script.agentType,
        model = script.model,
        title = script.title,
        state = AgentStates.dorsalState(reported, pendingApproval, endedInError, interrupted),
        updatedAt = updatedAt,
        lastMessage = lastMessage,
    )

    private fun upsert(agent: DemoAgent, item: ConversationItem) {
        val index = agent.items.indexOfFirst { it.id == item.id }
        if (index >= 0) agent.items[index] = item else agent.items += item
    }

    private fun DemoAgent.nextItemId(): String {
        counter += 1
        return "${script.sessionId}-n$counter"
    }

}

/**
 * The prefixes the demo streams, four characters at a time: the text grows the way a model writing
 * does, which is what docs/SPEC.md's "token-by-token simulated streaming" asks for.
 */
private fun growingChunks(text: String): List<String> {
    val prefixes = mutableListOf<String>()
    var end = CHUNK_CHARS
    while (end < text.length) {
        prefixes += text.take(end)
        end += CHUNK_CHARS
    }
    prefixes += text
    return prefixes
}

/**
 * One agent of the demo: what the script says it is, and what the app has changed since. The Dorsal
 * state is never stored — [io.lakio.dorsal.domain.AgentStates] maps the signals at read time, as it
 * does for the remote client.
 */
private class DemoAgent(val script: AgentScript, clock: () -> Long) {
    val items: MutableList<ConversationItem> = script.items.toMutableList()
    val events = MutableSharedFlow<ConversationEvent>(extraBufferCapacity = EVENT_BUFFER)
    var updatedAt: Long = clock() - script.minutesAgo * MINUTE_MS

    var reported: OrcaAgentState? = script.reported
    var pendingApproval: Boolean = script.pendingApproval
    var endedInError: Boolean = script.endedInError
    var interrupted: Boolean = script.interrupted
    var lastMessage: String? = script.lastMessage
    var writing: Writing? = script.writing

    /** The coroutine streaming [writing], null when nothing is being written. */
    var writer: Job? = null

    /** Gives the next item an id of its own, whatever the conversation holds by then. */
    var counter = 0
}
