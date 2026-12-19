package io.lakio.dorsal.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentFilter
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.FleetCounters
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.agentsMatching
import io.lakio.dorsal.domain.counters
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.components.fleetLoad
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** The dashboard's screen state (docs/SPEC.md, screen 2): the global counters, the sections, the
 * selector's rows, the filter the chips and the sheet drive, and the connection the indicator
 * shows (E.10). */
data class DashboardState(
    val counters: FleetCounters,
    val sections: List<ProjectSection>,
    val projectRows: List<ProjectRow>,
    val filter: AgentFilter,
    val connection: Connection = Connection(ConnectionState.CONNECTING),
    /** Where the screen stands with the fleet's first data (R-1.6, N.6). */
    val load: FleetLoad = FleetLoad(loading = false, error = null),
)

/** One project's section: the project and the agents of its worktrees the filter keeps. */
data class ProjectSection(val project: Project, val agents: List<Agent>)

/** One row of the project selector: the project and its own counters. */
data class ProjectRow(val project: Project, val counters: FleetCounters)

/** The dashboard's view model: the snapshot folded with the filter, nothing stored twice. */
class DashboardViewModel(private val fleet: FleetRepository) : ViewModel() {

    private val filter = MutableStateFlow(AgentFilter())

    val state: StateFlow<DashboardState> = combine(
        fleet.snapshot,
        fleet.connection,
        fleet.snapshotReceived,
        filter,
    ) { snapshot, connection, received, current ->
        DashboardState(
            counters = snapshot.counters(),
            sections = sectionsOf(snapshot, current),
            projectRows = rowsOf(snapshot),
            filter = current,
            connection = connection,
            load = fleetLoad(received, connection),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DashboardState(
            counters = FleetCounters(0, 0, 0, 0),
            sections = emptyList(),
            projectRows = emptyList(),
            filter = AgentFilter(),
            load = fleetLoad(fleet.snapshotReceived.value, fleet.connection.value),
        ),
    )

    /** The project selector's choice: null is "All projects". */
    fun setProject(projectId: String?) {
        filter.update { it.copy(projectId = projectId) }
    }

    /** A chip's group: on when every state of the group is in the filter, off otherwise. */
    fun toggleStateGroup(states: Set<AgentState>) {
        filter.update { current ->
            val kept = if (current.states.containsAll(states)) current.states - states else current.states + states
            current.copy(states = kept)
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(fleet: FleetRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return DashboardViewModel(fleet) as T
            }
        }
    }
}

/** The sections in the snapshot's project order; a state filter drops the projects it empties. */
internal fun sectionsOf(snapshot: FleetSnapshot, filter: AgentFilter): List<ProjectSection> {
    val sections = snapshot.projects
        .filterNot { it.hidden }
        .filter { filter.projectId == null || filter.projectId == it.id }
        .map { project ->
            ProjectSection(project, snapshot.agentsMatching(AgentFilter(projectId = project.id, states = filter.states)))
        }
    return if (filter.states.isEmpty()) sections else sections.filter { it.agents.isNotEmpty() }
}

/** The selector's rows: the pinned projects first, the others in the snapshot's order. */
internal fun rowsOf(snapshot: FleetSnapshot): List<ProjectRow> =
    snapshot.projects
        .filterNot { it.hidden }
        .sortedByDescending { it.pinned }
        .map { project -> ProjectRow(project, snapshot.counters(project.id)) }
