package io.lakio.dorsal.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import kotlinx.coroutines.flow.StateFlow

/** The settings' screen state (docs/SPEC.md, screen 11): the settings themselves, as a state. */
class SettingsViewModel(private val settings: SettingsStore) : ViewModel() {

    val state: StateFlow<AppSettings> = settings.settings

    fun setThemeMode(mode: ThemeModeSetting) {
        settings.update { it.copy(themeMode = mode) }
    }

    companion object {
        fun factory(settings: SettingsStore): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return SettingsViewModel(settings) as T
            }
        }
    }
}
