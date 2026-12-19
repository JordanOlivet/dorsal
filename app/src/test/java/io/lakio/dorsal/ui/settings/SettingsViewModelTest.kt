package io.lakio.dorsal.ui.settings

import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The settings' view model: the theme it switches is written and read back. */
class SettingsViewModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the theme mode is written and read back`() {
        val file = File(folder.root, "settings.json")
        val vm = SettingsViewModel(SettingsStore(file))

        vm.setThemeMode(ThemeModeSetting.DARK)

        assertEquals(ThemeModeSetting.DARK, vm.state.value.themeMode)
        assertEquals(ThemeModeSetting.DARK, SettingsStore(file).settings.value.themeMode)
    }
}
