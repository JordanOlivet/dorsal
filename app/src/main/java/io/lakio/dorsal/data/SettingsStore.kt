package io.lakio.dorsal.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

// The app's own preferences (decision D.5, R-1.4): a JSON file in the private files, like the
// instance store docs/ARCHITECTURE.md describes, so the choices survive a relaunch.

/** The settings Dorsal keeps of its own: the demo gate, the theme, the active source and the
 * per-project preferences. */
@Serializable
data class AppSettings(
    /** The welcome passed with the demo; the paired source arrives with R-1.5. */
    val demoAccepted: Boolean = false,
    val themeMode: ThemeModeSetting = ThemeModeSetting.SYSTEM,
    /** The source the fleet comes from (E.9): null is the demo, an instance id a paired host. */
    val activeSource: String? = null,
    /** Whether Dorsal keeps the Orca connection alive in the background (docs/SPEC.md "Notifications", ADR-009). */
    val backgroundConnection: Boolean = false,
    /** The projects the selector pins first, Dorsal-side preferences (docs/ARCHITECTURE.md). */
    val pinnedProjectIds: Set<String> = emptySet(),
    /** The per-project defaults and switches, keyed by project id (docs/SPEC.md, screen 5). */
    val projectDefaults: Map<String, ProjectDefaults> = emptyMap(),
)

/** What a project defaults to when launching an agent, and whether it notifies (docs/SPEC.md, screen 5). */
@Serializable
data class ProjectDefaults(
    val agentType: String? = null,
    val model: String? = null,
    val notifications: Boolean = true,
)

enum class ThemeModeSetting { SYSTEM, LIGHT, DARK }

class SettingsStore(private val file: File, private val scope: CoroutineScope) {

    private val json = Json { ignoreUnknownKeys = true }

    private val mutable = MutableStateFlow(load())

    /** The settings as a state: the screens that read them follow their changes. */
    val settings: StateFlow<AppSettings> = mutable.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(mutable.value)
        mutable.value = updated
        // The write runs on the scope, off the caller thread (the R-1.4 review remark): a write that
        // fails is logged, not swallowed — the change stands in memory until the relaunch, and the
        // log says so instead of leaving the loss silent.
        scope.launch {
            runCatching { file.writeText(json.encodeToString(AppSettings.serializer(), updated)) }
                .onFailure { Log.w(TAG, "the settings could not be written; the change lives until the relaunch", it) }
        }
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
