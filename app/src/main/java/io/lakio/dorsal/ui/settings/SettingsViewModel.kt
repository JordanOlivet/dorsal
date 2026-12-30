package io.lakio.dorsal.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.InstanceStore
import io.lakio.dorsal.data.ProjectDefaults
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.isValidEndpoint
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The settings' screen state (docs/SPEC.md, screen 11): the settings, the saved instances and the
 * fleet's projects, whose rows the per-project notification switches name. */
data class SettingsScreenState(
    val settings: AppSettings,
    val instances: List<Instance>,
    val projects: List<Project>,
)

/** The settings' view model: the settings themselves, the instances, the source the fleet
 * comes from (E.9, E.10) and the notifications' switches (R-1.6, N.4). Removing the active
 * instance switches the source back to the demo. The background watch reaches the service through
 * the control the container wires: the view model holds no Android (ADR-006). */
class SettingsViewModel(
    private val credentials: CredentialVault,
    private val settings: SettingsStore,
    private val instances: InstanceStore,
    fleet: FleetRepository,
    private val onBackgroundConnectionChanged: (Boolean) -> Unit,
) : ViewModel() {

    val state: StateFlow<SettingsScreenState> = combine(
        settings.settings,
        instances.instances,
        fleet.snapshot,
    ) { appSettings, saved, snapshot ->
        SettingsScreenState(appSettings, saved, snapshot.projects)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = SettingsScreenState(settings.settings.value, instances.instances.value, fleet.snapshot.value.projects),
    )

    fun setThemeMode(mode: ThemeModeSetting) {
        settings.update { it.copy(themeMode = mode) }
    }

    /** A project's notification switch (docs/SPEC.md, screen 5); the notifier honours it (N.2). */
    fun setProjectNotifications(projectId: String, enabled: Boolean) {
        settings.update { current ->
            val defaults = current.projectDefaults[projectId] ?: ProjectDefaults()
            val updated = current.projectDefaults + (projectId to defaults.copy(notifications = enabled))
            current.copy(projectDefaults = updated)
        }
    }

    /** The background watch (ADR-009): the setting records it, the control starts or stops the service. */
    fun setBackgroundConnection(enabled: Boolean) {
        settings.update { it.copy(backgroundConnection = enabled) }
        onBackgroundConnectionChanged(enabled)
    }

    /** The source the fleet comes from: null is the demo, an instance id a paired host. */
    fun setSource(sourceId: String?) {
        settings.update { it.copy(activeSource = sourceId) }
    }

    fun removeInstance(id: String) {
        instances.remove(id)
        // The sealed token and device key go with the instance: nothing lingers in the vault.
        credentials.remove(id)
        settings.update { if (it.activeSource == id) it.copy(activeSource = null) else it }
    }

    fun renameInstance(id: String, name: String) {
        val instance = instances.instances.value.singleOrNull { it.id == id } ?: return
        instances.upsert(instance.copy(name = name))
    }

    /**
     * The endpoint edit (R-2.10): the address must parse as a ws:// or wss:// URI with a host, or the
     * reason comes back and the store stands untouched. The pinned host key stands with it — the
     * address is a route to the same host, and one that reaches another machine fails the handshake
     * (docs/PROTOCOL.md); the device id stays on the instance and the vault's credential keys on it,
     * neither touched. The container rebuilds the connection on the new key `id@endpoint`
     * (AppContainer.remoteFor).
     */
    fun updateEndpoint(id: String, endpoint: String): String? {
        val instance = instances.instances.value.singleOrNull { it.id == id }
            ?: return "the instance is gone; pair with it again"
        val trimmed = endpoint.trim()
        if (!isValidEndpoint(trimmed)) {
            return "the endpoint must be a ws:// or wss:// address with a host: no user name, no accent, 300 characters at most"
        }
        instances.upsert(instance.copy(endpoint = trimmed))
        return null
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(
            settings: SettingsStore,
            instances: InstanceStore,
            credentials: CredentialVault,
            fleet: FleetRepository,
            onBackgroundConnectionChanged: (Boolean) -> Unit,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return SettingsViewModel(credentials, settings, instances, fleet, onBackgroundConnectionChanged) as T
                }
            }
    }
}
