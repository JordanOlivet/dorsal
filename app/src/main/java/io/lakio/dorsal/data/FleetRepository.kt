package io.lakio.dorsal.data

import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.OrcaClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Folds the client's snapshot into a [StateFlow] so a screen arriving late sees the fleet at once
 * (docs/ARCHITECTURE.md "Data flow"). The reads and the writes pass through: the repository adds no
 * logic of its own, and the view models derive their screen states from [snapshot].
 */
class FleetRepository(
    private val client: OrcaClient,
    scope: CoroutineScope,
) {

    val snapshot: StateFlow<FleetSnapshot> = client.snapshot.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = FleetSnapshot(emptyList(), emptyList(), emptyList()),
    )

    val installedAgents: Flow<List<InstalledAgent>> = client.installedAgents

    val connection: StateFlow<Connection> = client.connection

    fun conversation(agentSessionId: String): Flow<ConversationEvent> = client.conversation(agentSessionId)

    fun changes(worktreeId: String): Flow<List<FileChange>> = client.changes(worktreeId)

    suspend fun send(agentSessionId: String, text: String) = client.send(agentSessionId, text)

    suspend fun respondToApproval(agentSessionId: String, approvalItemId: String, intent: ApprovalIntent) =
        client.respondToApproval(agentSessionId, approvalItemId, intent)

    suspend fun respondToQuestion(agentSessionId: String, questionItemId: String, answer: String) =
        client.respondToQuestion(agentSessionId, questionItemId, answer)

    suspend fun launch(spec: AgentLaunch): String = client.launch(spec)

    suspend fun interrupt(agentSessionId: String) = client.interrupt(agentSessionId)

    suspend fun restart(agentSessionId: String) = client.restart(agentSessionId)

    suspend fun setProjectBaseBranch(projectId: String, branch: String) = client.setProjectBaseBranch(projectId, branch)

    suspend fun discardChanges(worktreeId: String) = client.discardChanges(worktreeId)

    suspend fun commitAndPush(worktreeId: String, message: String) = client.commitAndPush(worktreeId, message)

    suspend fun mergePullRequest(worktreeId: String) = client.mergePullRequest(worktreeId)

    suspend fun cloneProject(url: String): String = client.cloneProject(url)

    suspend fun addProjectFolder(path: String): String = client.addProjectFolder(path)

    suspend fun renameProject(projectId: String, name: String) = client.renameProject(projectId, name)

    suspend fun setProjectHidden(projectId: String, hidden: Boolean) = client.setProjectHidden(projectId, hidden)
}
