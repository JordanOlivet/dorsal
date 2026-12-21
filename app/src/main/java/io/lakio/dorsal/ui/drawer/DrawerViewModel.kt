package io.lakio.dorsal.ui.drawer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.search
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.components.fleetLoad
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId

/** The drawer's screen state (docs/SPEC.md, screen 4): the query and the conversations it keeps,
 * grouped by project, then by day, the newest day first. */
data class DrawerState(
    val query: String,
    val groups: List<ProjectGroup>,
    /** Where the screen stands with the fleet's first data (R-1.6, N.6). */
    val load: FleetLoad = FleetLoad(loading = false, error = null),
)

/** One project's conversations in the drawer. */
data class ProjectGroup(val project: Project, val days: List<DayGroup>)

/** One day's conversations: the epoch day, in the device zone, the agents' last activity falls on. */
data class DayGroup(val epochDay: Long, val agents: List<Agent>)

/** The drawer's view model: the snapshot searched and grouped, nothing stored twice. */
class DrawerViewModel(private val fleet: FleetRepository) : ViewModel() {

    private val query = MutableStateFlow("")

    val state: StateFlow<DrawerState> = combine(
        fleet.snapshot,
        fleet.connection,
        fleet.snapshotReceived,
        fleet.lastActivity,
        query,
    ) { snapshot, connection, received, activity, current ->
        DrawerState(
            query = current,
            groups = groupsOf(snapshot, snapshot.search(current), activity),
            load = fleetLoad(received, connection),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DrawerState(
            query = "",
            groups = emptyList(),
            load = fleetLoad(fleet.snapshotReceived.value, fleet.connection.value),
        ),
    )

    fun setQuery(value: String) {
        query.value = value
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(fleet: FleetRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return DrawerViewModel(fleet) as T
            }
        }
    }
}

/** The conversations grouped by project in the snapshot's order, then by day, the newest first.
 * The day is the conversation's last activity where the repository holds one — the hour an opened
 * conversation showed (R-2.9) — and the agent's own last change where it does not: a terminal
 * transcript carries no hour of its own, and an agent whose conversation never opened has none to
 * read. */
internal fun groupsOf(
    snapshot: FleetSnapshot,
    agents: List<Agent>,
    lastActivity: Map<String, Long>,
): List<ProjectGroup> {
    val projectOf = snapshot.worktrees.associate { it.id to it.projectId }
    return snapshot.projects
        .filterNot { it.hidden }
        .map { project ->
            val projectAgents = agents.filter { projectOf[it.worktreeId] == project.id }
            ProjectGroup(
                project = project,
                days = projectAgents
                    .groupBy { (lastActivity[it.sessionId] ?: it.updatedAt).epochDay() }
                    .toList()
                    .sortedByDescending { (day, _) -> day }
                    .map { (day, dayAgents) -> DayGroup(day, dayAgents) },
            )
        }
        .filter { it.days.isNotEmpty() }
}

// The day an instant falls on in the device zone, not in UTC: the panel labels the days against
// LocalDate.now(), and a group on the UTC day would mislabel "Today" east or west of Greenwich.
private fun Long.epochDay(): Long =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
