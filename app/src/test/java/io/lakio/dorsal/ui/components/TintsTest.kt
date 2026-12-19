package io.lakio.dorsal.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The tint a semantic colour takes per theme (docs/SPEC.md "Accessibility", R-1.6 N.5). */
@RunWith(RobolectricTestRunner::class)
class TintsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the dark scheme reads the brighter tint`() {
        var tint: Color? = null
        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { tint = themeTint(Color(0xFF2E7D32), Color(0xFF81C784)) }
        }
        assertEquals(Color(0xFF81C784), tint)
    }

    @Test
    fun `the light scheme reads the mid tint`() {
        var tint: Color? = null
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) { tint = themeTint(Color(0xFF2E7D32), Color(0xFF81C784)) }
        }
        assertEquals(Color(0xFF2E7D32), tint)
    }
}
