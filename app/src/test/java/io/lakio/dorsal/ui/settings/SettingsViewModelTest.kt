package io.lakio.dorsal.ui.settings

import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The settings' view model: the theme it switches is written and read back. */
class SettingsViewModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    // An unconfined scope runs the persisted write inline, so the assertion sees it without waiting.
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun `the theme mode is written and read back`() {
        val file = File(folder.root, "settings.json")
        val vm = SettingsViewModel(SettingsStore(file, scope))

        vm.setThemeMode(ThemeModeSetting.DARK)

        assertEquals(ThemeModeSetting.DARK, vm.state.value.themeMode)
        assertEquals(ThemeModeSetting.DARK, SettingsStore(file, scope).settings.value.themeMode)
    }
}
