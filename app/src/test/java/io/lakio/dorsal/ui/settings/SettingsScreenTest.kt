package io.lakio.dorsal.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.ThemeModeSetting
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The settings screen: the theme it switches and the ways it reaches the rest. */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val modes = mutableListOf<ThemeModeSetting>()
    private var addedProjects = 0

    @Test
    fun `the screen switches the theme and opens the add project`() {
        setScreen(AppSettings())

        composeRule.onNodeWithText("No paired instance yet.").assertIsDisplayed()
        composeRule.onNodeWithText("Dark").performClick()
        composeRule.onNodeWithText("Add project").performScrollTo().performClick()

        assertEquals(listOf(ThemeModeSetting.DARK), modes)
        assertEquals(1, addedProjects)
    }

    private fun setScreen(state: AppSettings) {
        composeRule.setContent {
            SettingsScreen(
                state = state,
                onSetThemeMode = { modes += it },
                onOpenAddProject = { addedProjects += 1 },
                onBack = {},
            )
        }
    }
}
