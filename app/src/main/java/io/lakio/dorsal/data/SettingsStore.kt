package io.lakio.dorsal.data

import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

// The app's own preferences (decision D.5, R-1.4): a JSON file in the private files, like the
// instance store docs/ARCHITECTURE.md describes, so the choices survive a relaunch.

/** The settings Dorsal keeps of its own: the demo gate, the theme and the pinned projects. */
@Serializable
data class AppSettings(
    /** The welcome passed with the demo; the paired source arrives with R-1.5. */
    val demoAccepted: Boolean = false,
    val themeMode: ThemeModeSetting = ThemeModeSetting.SYSTEM,
    /** The projects the selector pins first, Dorsal-side preferences (docs/ARCHITECTURE.md). */
    val pinnedProjectIds: Set<String> = emptySet(),
)

enum class ThemeModeSetting { SYSTEM, LIGHT, DARK }

class SettingsStore(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true }

    var settings: AppSettings = AppSettings()
        private set

    init {
        settings = load()
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(settings)
        file.writeText(json.encodeToString(AppSettings.serializer(), updated))
        settings = updated
    }

    /** A missing file is the first launch, not a failure; a file that will not parse is, and is logged. */
    private fun load(): AppSettings {
        if (!file.exists()) return AppSettings()
        return runCatching { json.decodeFromString(AppSettings.serializer(), file.readText()) }
            .getOrElse {
                Log.w(TAG, "the settings file could not be read; the default settings stand", it)
                AppSettings()
            }
    }

    private companion object {
        const val TAG = "SettingsStore"
    }
}
