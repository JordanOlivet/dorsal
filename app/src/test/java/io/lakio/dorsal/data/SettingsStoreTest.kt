package io.lakio.dorsal.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.File

/** The settings' JSON store (decision D.5, R-1.4): the default, the round-trip and the corrupt file. */
@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    // An unconfined scope runs the persisted write inline, so the assertions see it without waiting.
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun settingsFile(): File = File(folder.root, "settings.json")

    @Test
    fun `a missing file reads as the default settings`() {
        assertEquals(AppSettings(), SettingsStore(settingsFile(), scope).settings.value)
    }

    @Test
    fun `an update persists and reloads`() {
        val store = SettingsStore(settingsFile(), scope)
        store.update { it.copy(demoAccepted = true, themeMode = ThemeModeSetting.DARK) }

        val reloaded = SettingsStore(settingsFile(), scope)
        assertTrue(reloaded.settings.value.demoAccepted)
        assertEquals(ThemeModeSetting.DARK, reloaded.settings.value.themeMode)
    }

    @Test
    fun `a write that fails logs a warning and keeps the change`() {
        val store = SettingsStore(File(folder.root, "missing/settings.json"), scope)

        store.update { it.copy(demoAccepted = true) }

        assertTrue(store.settings.value.demoAccepted)
        assertTrue(
            "the failed write was not logged",
            ShadowLog.getLogs().any { it.type == Log.WARN },
        )
    }

    @Test
    fun `a corrupt file falls back to the default and logs a warning`() {
        settingsFile().writeText("{ not json")

        val store = SettingsStore(settingsFile(), scope)

        assertEquals(AppSettings(), store.settings.value)
        assertTrue(
            "the corrupt file was not logged",
            ShadowLog.getLogs().any { it.type == Log.WARN },
        )
    }
}
