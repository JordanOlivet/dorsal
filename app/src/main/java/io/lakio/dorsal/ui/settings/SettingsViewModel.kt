package io.lakio.dorsal.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.data.InstanceStore
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.Instance
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The settings' screen state (docs/SPEC.md, screen 11): the settings and the saved instances. */
data class SettingsScreenState(
    val settings: AppSettings,
    val instances: List<Instance>,
)

/** The settings' view model: the settings themselves, the instances, and the source the fleet
 * comes from (E.9, E.10). Removing the active instance switches the source back to the demo. */
class SettingsViewModel(
    private val credentials: CredentialVault,
    private val settings: SettingsStore,
    private val instances: InstanceStore,
) : ViewModel() {

    val state: StateFlow<SettingsScreenState> = combine(settings.settings, instances.instances) { appSettings, saved ->
        SettingsScreenState(appSettings, saved)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = SettingsScreenState(settings.settings.value, instances.instances.value),
    )

    fun setThemeMode(mode: ThemeModeSetting) {
        settings.update { it.copy(themeMode = mode) }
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

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(
            settings: SettingsStore,
            instances: InstanceStore,
            credentials: CredentialVault,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return SettingsViewModel(credentials, settings, instances) as T
                }
            }
    }
}
