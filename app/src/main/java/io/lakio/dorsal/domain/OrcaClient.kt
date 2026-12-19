package io.lakio.dorsal.domain

import kotlinx.coroutines.flow.Flow

// The one boundary to Orca (docs/ARCHITECTURE.md "Principles"): every screen talks to this interface,
// and its two implementations — DemoOrcaClient and RemoteOrcaClient — are swapped in the settings, so
// no screen knows which one it has. The domain imports neither Android nor the protocol (ADR-006).
//
// What the contract does not hold yet, and why: the connection state and the reconnection come with
// RemoteOrcaClient (R-1.5), the demo being always connected; the instance store and the snapshot cache
// belong to the data layer (R-1.4).

/** What an agent launch asks for (docs/SPEC.md, screen 8). */
data class AgentLaunch(
    val projectId: String,
    val baseBranch: String,
    val kind: AgentKind,
    /** The agent CLI to run: "claude", "opencode", "codex". */
    val agentType: String,
    val model: String?,
    val prompt: String,
)

/** The operations Dorsal needs of Orca, be it the demo or a paired host. */
interface OrcaClient {

    /** The whole fleet and every change to it: the view models derive their screen states from it. */
    val snapshot: Flow<FleetSnapshot>

    /** An agent's conversation: its items at opening, then the streamed ones (docs/SPEC.md, screen 6). */
    fun conversation(agentSessionId: String): Flow<ConversationEvent>

    /** The files a worktree changed, with their diffs (docs/SPEC.md, screen 9). */
    fun changes(worktreeId: String): Flow<List<FileChange>>

    /** Sends text to an agent: a chat message, or a line to a terminal agent's stdin. */
    suspend fun send(agentSessionId: String, text: String)

    /** Answers a pending approval, by the intent Orca's `respondToApproval` takes. */
    suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent)

    /** Answers a question the agent asked. */
    suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String)

    /** Launches an agent and answers with its session id, so the caller can open its conversation. */
    suspend fun launch(spec: AgentLaunch): String

    /** Interrupts a running agent: a chat's cancel, or a terminal's interrupt signal. */
    suspend fun interrupt(agentSessionId: String)

    /** Restarts a stopped agent: a chat continues interrupted, a terminal launches again in its worktree. */
    suspend fun restart(agentSessionId: String)
}
