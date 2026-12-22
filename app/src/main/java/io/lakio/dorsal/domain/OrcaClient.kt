package io.lakio.dorsal.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

// The one boundary to Orca (docs/ARCHITECTURE.md "Principles"): every screen talks to this interface,
// and its two implementations — DemoOrcaClient and RemoteOrcaClient — are swapped in the settings, so
// no screen knows which one it has. The domain imports neither Android nor the protocol (ADR-006).
//
// What the contract does not hold yet, and why: the connection state and the reconnection come with
// RemoteOrcaClient (R-1.5), the demo being always connected; the instance store and the snapshot cache
// come with it too (R-1.5), the demo holding its fleet in memory.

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

/** An agent the instance can launch, with the models it offers (docs/SPEC.md, screen 8). */
data class InstalledAgent(val type: String, val models: List<ModelOption>)

/** A model an installed agent offers: the id the launch sends as `sessionOptions.model`, the label the screens show. */
data class ModelOption(val id: String, val label: String)

/** The operations Dorsal needs of Orca, be it the demo or a paired host. */
interface OrcaClient {

    /** The whole fleet and every change to it: the view models derive their screen states from it. */
    val snapshot: Flow<FleetSnapshot>

    /** Where the client stands with its host: the demo is always connected (R-1.5). */
    val connection: StateFlow<Connection>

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

    /** Restarts a stopped agent: a chat continues its interrupted turn. A terminal agent does not
     * restart — its stopped terminal stays stopped (R-2.11: the launch on an existing worktree opens
     * a second agent rather than bringing the stopped one back); [launchInWorktree] opens a new one. */
    suspend fun restart(agentSessionId: String)

    /** Opens a new agent in a worktree that already exists — the relaunch of a terminal agent whose
     * terminal has ended (docs/SPEC.md, screen 6). The launch carries no prompt: it opens the agent. */
    suspend fun launchInWorktree(worktreeId: String, agentType: String, model: String?)

    /** The agents the instance has installed, with the models each offers (docs/SPEC.md, screen 8). */
    val installedAgents: Flow<List<InstalledAgent>>

    /** Discards the worktree's changes (Orca's `git.discard`). */
    suspend fun discardChanges(worktreeId: String)

    /** Commits and pushes the worktree's changes (Orca's `git.commit` and `git.push`). */
    suspend fun commitAndPush(worktreeId: String, message: String)

    /** Merges the worktree's linked pull request (Orca's `github.mergePR`). */
    suspend fun mergePullRequest(worktreeId: String)

    /** Clones a GitHub project on the host (Orca's `repo.clone`), answers with its id. */
    suspend fun cloneProject(url: String): String

    /** Opens a folder already on the host as a project (Orca's `repo.add`), answers with its id. */
    suspend fun addProjectFolder(path: String): String

    /** Renames a project (Orca's `repo.update`). */
    suspend fun renameProject(projectId: String, name: String)

    /** Hides a project, Orca's archive: removing a project is not open to mobile clients (docs/SPEC.md, screen 10). */
    suspend fun setProjectHidden(projectId: String, hidden: Boolean)

    /** Sets the project's default base branch (Orca's `repo.update`, docs/SPEC.md, screen 5). */
    suspend fun setProjectBaseBranch(projectId: String, branch: String)
}
