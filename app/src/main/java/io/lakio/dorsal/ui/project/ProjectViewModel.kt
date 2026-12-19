package io.lakio.dorsal.ui.project

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.ProjectDefaults
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.components.fleetLoad
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The project detail's screen state (docs/SPEC.md, screen 5): what the project holds, what waits
 * for review, its recent activity and its Dorsal-side settings. */
data class ProjectState(
    val project: Project?,
    val agents: List<Agent>,
    val worktrees: List<Worktree>,
    val changesWaiting: List<Worktree>,
    val activity: List<Agent>,
    val pinned: Boolean,
    val defaults: ProjectDefaults,
    val baseBranch: String?,
    val installed: List<InstalledAgent>,
    /** Where the screen stands with the fleet's first data (R-1.6, N.6). */
    val load: FleetLoad = FleetLoad(loading = false, error = null),
)

/** The project detail's view model: the snapshot narrowed to one project, the settings of that
 * project, and the worktree's changes collected while the screen is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProjectViewModel(
    private val fleet: FleetRepository,
    private val settings: SettingsStore,
    private val projectId: String,
) : ViewModel() {

    private val changesByWorktree: Flow<Map<String, List<FileChange>>> = fleet.snapshot
        .map { snapshot -> snapshot.worktrees.filter { it.projectId == projectId }.map { it.id } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyMap())
            } else {
                merge(*ids.map { id -> fleet.changes(id).map { id to it } }.toTypedArray())
                    .scan(emptyMap<String, List<FileChange>>()) { folded, entry -> folded + entry }
            }
        }

    // The connection and the first arrival fold into one input: combine tops out at five flows.
    private val load = combine(fleet.connection, fleet.snapshotReceived) { connection, received ->
        fleetLoad(received, connection)
    }

    val state: StateFlow<ProjectState> = combine(
        fleet.snapshot,
        settings.settings,
        changesByWorktree,
        fleet.installedAgents,
        load,
    ) { snapshot, current, changes, installed, load ->
        val project = snapshot.projects.singleOrNull { it.id == projectId }
        val worktrees = snapshot.worktrees.filter { it.projectId == projectId }
        val agents = snapshot.agents.filter { agent -> worktrees.any { it.id == agent.worktreeId } }
        ProjectState(
            project = project,
            agents = agents,
            worktrees = worktrees,
            changesWaiting = worktrees.filter { changes[it.id].orEmpty().isNotEmpty() },
            activity = agents.sortedByDescending { it.updatedAt }.take(ACTIVITY_SIZE),
            pinned = current.pinnedProjectIds.contains(projectId),
            defaults = current.projectDefaults[projectId] ?: ProjectDefaults(),
            baseBranch = project?.mainBranch,
            installed = installed,
            load = load,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = ProjectState(
            null, emptyList(), emptyList(), emptyList(), emptyList(), false, ProjectDefaults(), null, emptyList(),
            load = fleetLoad(fleet.snapshotReceived.value, fleet.connection.value),
        ),
    )

    fun togglePinned() {
        settings.update { current ->
            val pinned = if (current.pinnedProjectIds.contains(projectId)) {
                current.pinnedProjectIds - projectId
            } else {
                current.pinnedProjectIds + projectId
            }
            current.copy(pinnedProjectIds = pinned)
        }
    }

    fun toggleNotifications() {
        settings.update { current ->
            val defaults = current.projectDefaults[projectId] ?: ProjectDefaults()
            val updated = current.projectDefaults +
                (projectId to defaults.copy(notifications = !defaults.notifications))
            current.copy(projectDefaults = updated)
        }
    }

    fun setDefaults(agentType: String, model: String?) {
        settings.update { current ->
            val defaults = current.projectDefaults[projectId] ?: ProjectDefaults()
            val updated = current.projectDefaults +
                (projectId to defaults.copy(agentType = agentType, model = model))
            current.copy(projectDefaults = updated)
        }
    }

    fun setBaseBranch(branch: String) {
        viewModelScope.launch { fleet.setProjectBaseBranch(projectId, branch) }
    }

    /** Interrupts every running agent of the project, chat and terminal alike (docs/SPEC.md, screen 5). */
    fun interruptAllRunning() {
        viewModelScope.launch {
            val worktrees = fleet.snapshot.first().worktrees.filter { it.projectId == projectId }.mapTo(mutableSetOf()) { it.id }
            fleet.snapshot.first().agents
                .filter { it.state == AgentState.RUNNING && it.worktreeId in worktrees }
                .forEach { fleet.interrupt(it.sessionId) }
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val ACTIVITY_SIZE = 5

        fun factory(fleet: FleetRepository, settings: SettingsStore, projectId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return ProjectViewModel(fleet, settings, projectId) as T
                }
            }
    }
}
