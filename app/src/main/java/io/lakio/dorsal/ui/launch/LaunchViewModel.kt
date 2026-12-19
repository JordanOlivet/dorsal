package io.lakio.dorsal.ui.launch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentLaunch
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.components.fleetLoad
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The new agent's screen state (docs/SPEC.md, screen 8): the choices and what the instance offers. */
data class LaunchState(
    val projects: List<Project>,
    val selectedProjectIds: Set<String>,
    val installed: List<InstalledAgent>,
    val agentType: String?,
    val model: String?,
    val kind: AgentKind,
    val prompt: String,
    val count: Int,
    val baseBranch: String?,
    /** Where the screen stands with the fleet's first data (R-1.6, N.6). */
    val load: FleetLoad = FleetLoad(loading = false, error = null),
)

/** The choices the screen holds, folded into one state so the view model stays readable. */
private data class LaunchForm(
    val selectedProjectIds: Set<String>,
    val agentType: String?,
    val model: String?,
    val kind: AgentKind,
    val prompt: String,
    val count: Int,
)

/** The new agent's view model: the choices folded into a state, and the launches it sends. */
class LaunchViewModel(
    private val fleet: FleetRepository,
    private val settings: SettingsStore,
    preselectedProjectId: String?,
) : ViewModel() {

    private val form = MutableStateFlow(
        LaunchForm(
            selectedProjectIds = setOfNotNull(preselectedProjectId),
            agentType = null,
            model = null,
            kind = AgentKind.CHAT,
            prompt = "",
            count = 1,
        ),
    )

    // The connection and the first arrival fold into one input: combine tops out at five flows.
    private val load = combine(fleet.connection, fleet.snapshotReceived) { connection, received ->
        fleetLoad(received, connection)
    }

    val state: StateFlow<LaunchState> = combine(
        fleet.snapshot,
        fleet.installedAgents,
        load,
        settings.settings,
        form,
    ) { snapshot, installed, load, current, choices ->
        val defaults = current.projectDefaults[choices.selectedProjectIds.firstOrNull()]
        val project = snapshot.projects.singleOrNull { it.id == choices.selectedProjectIds.firstOrNull() }
        LaunchState(
            projects = snapshot.projects.filterNot { it.hidden },
            selectedProjectIds = choices.selectedProjectIds,
            installed = installed,
            agentType = choices.agentType ?: defaults?.agentType,
            model = choices.model ?: defaults?.model,
            kind = choices.kind,
            prompt = choices.prompt,
            count = choices.count,
            baseBranch = project?.mainBranch,
            load = load,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = LaunchState(
            emptyList(), emptySet(), emptyList(), null, null, AgentKind.CHAT, "", 1, null,
            load = fleetLoad(fleet.snapshotReceived.value, fleet.connection.value),
        ),
    )

    fun toggleProject(projectId: String) {
        form.update { current ->
            val selected = if (projectId in current.selectedProjectIds) {
                current.selectedProjectIds - projectId
            } else {
                current.selectedProjectIds + projectId
            }
            current.copy(selectedProjectIds = selected)
        }
    }

    /** Choosing an agent clears its model: the models belong to the agent chosen. */
    fun setAgentType(type: String) {
        form.update { it.copy(agentType = type, model = null) }
    }

    fun setModel(model: String?) {
        form.update { it.copy(model = model) }
    }

    fun setKind(kind: AgentKind) {
        form.update { it.copy(kind = kind) }
    }

    fun setPrompt(prompt: String) {
        form.update { it.copy(prompt = prompt) }
    }

    fun setCount(count: Int) {
        form.update { it.copy(count = count.coerceIn(1, MAX_COUNT)) }
    }

    /** Launches the prompt on every selected project, [LaunchState.count] agents each (screen 8). */
    fun launch(onLaunched: () -> Unit) {
        val current = state.value
        viewModelScope.launch {
            current.selectedProjectIds.forEach { projectId ->
                repeat(current.count) {
                    fleet.launch(
                        AgentLaunch(
                            projectId = projectId,
                            baseBranch = current.baseBranch.orEmpty(),
                            kind = current.kind,
                            agentType = current.agentType.orEmpty(),
                            model = current.model,
                            prompt = current.prompt,
                        ),
                    )
                }
            }
            onLaunched()
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val MAX_COUNT = 4

        fun factory(fleet: FleetRepository, settings: SettingsStore, preselectedProjectId: String?): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return LaunchViewModel(fleet, settings, preselectedProjectId) as T
                }
            }
    }
}
