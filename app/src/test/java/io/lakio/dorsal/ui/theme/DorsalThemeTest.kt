package io.lakio.dorsal.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.lakio.dorsal.data.ThemeModeSetting
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The theme's mode reaches the scheme (docs/SPEC.md "Themes"): the screens read the scheme, so the
 * test reads the background's luminance — a dark scheme is dark whether static or dynamic, which is
 * what the platform hands out under Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
class DorsalThemeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the dark mode asks for a dark scheme`() {
        assertTrue("the dark mode did not darken", backgroundLuminance(ThemeModeSetting.DARK) < 0.5f)
    }

    @Test
    fun `the light mode asks for a light scheme`() {
        assertTrue("the light mode did not lighten", backgroundLuminance(ThemeModeSetting.LIGHT) > 0.5f)
    }

    @Test
    @Config(qualifiers = "night")
    fun `the system mode follows the system's night`() {
        assertTrue("the system's night did not darken", backgroundLuminance(ThemeModeSetting.SYSTEM) < 0.5f)
    }

    @Test
    fun `the system mode follows the system's day`() {
        assertTrue("the system's day did not lighten", backgroundLuminance(ThemeModeSetting.SYSTEM) > 0.5f)
    }

    private fun backgroundLuminance(mode: ThemeModeSetting): Float {
        var luminance = 1f
        composeRule.setContent {
            DorsalTheme(themeMode = mode) {
                luminance = MaterialTheme.colorScheme.background.luminance()
            }
        }
        return luminance
    }
}
