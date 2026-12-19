package io.lakio.dorsal.ui.changes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.components.fleetLoad
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The changes' screen state (docs/SPEC.md, screen 9): the worktree's files and the one read. */
data class ChangesState(
    val files: List<FileChange>,
    val selected: FileChange?,
    /** Where the screen stands with the fleet's first data (R-1.6, N.6). */
    val load: FleetLoad = FleetLoad(loading = false, error = null),
)

/** The changes' view model: the worktree's changes, the file under the reader's eye, and the
 * actions Orca offers on them (docs/PROTOCOL.md: git.discard, git.commit, git.push, github.mergePR). */
class ChangesViewModel(
    private val fleet: FleetRepository,
    private val worktreeId: String,
) : ViewModel() {

    private val selectedPath = MutableStateFlow<String?>(null)

    val state: StateFlow<ChangesState> = combine(
        fleet.changes(worktreeId),
        fleet.connection,
        fleet.snapshotReceived,
        selectedPath,
    ) { files, connection, received, selected ->
        ChangesState(
            files = files,
            selected = files.firstOrNull { it.path == selected } ?: files.firstOrNull(),
            load = fleetLoad(received, connection),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = ChangesState(
            files = emptyList(),
            selected = null,
            load = fleetLoad(fleet.snapshotReceived.value, fleet.connection.value),
        ),
    )

    fun select(path: String) {
        selectedPath.value = path
    }

    fun discard() {
        viewModelScope.launch { fleet.discardChanges(worktreeId) }
    }

    fun commitAndPush(message: String) {
        viewModelScope.launch { fleet.commitAndPush(worktreeId, message) }
    }

    fun mergePullRequest() {
        viewModelScope.launch { fleet.mergePullRequest(worktreeId) }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(fleet: FleetRepository, worktreeId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return ChangesViewModel(fleet, worktreeId) as T
                }
            }
    }
}
