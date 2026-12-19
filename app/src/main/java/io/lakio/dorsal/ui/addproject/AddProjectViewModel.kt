package io.lakio.dorsal.ui.addproject

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.Project
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The add-project's screen state (docs/SPEC.md, screen 10): the projects, hidden ones included,
 * because hiding is Orca's archive and the phone's way back. */
data class AddProjectsState(val projects: List<Project>)

/** The add-project's view model: the projects as they are, and the writes the screen asks for. */
class AddProjectViewModel(private val fleet: FleetRepository) : ViewModel() {

    val state: StateFlow<AddProjectsState> = fleet.snapshot
        .map { snapshot -> AddProjectsState(projects = snapshot.projects) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = AddProjectsState(projects = emptyList()),
        )

    fun clone(url: String) {
        viewModelScope.launch { fleet.cloneProject(url) }
    }

    fun addFolder(path: String) {
        viewModelScope.launch { fleet.addProjectFolder(path) }
    }

    fun rename(projectId: String, name: String) {
        viewModelScope.launch { fleet.renameProject(projectId, name) }
    }

    fun setHidden(projectId: String, hidden: Boolean) {
        viewModelScope.launch { fleet.setProjectHidden(projectId, hidden) }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(fleet: FleetRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return AddProjectViewModel(fleet) as T
            }
        }
    }
}
