package io.lakio.dorsal.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The first Robolectric + Compose test: the validation ADR-001 sets at the skeleton. */
@RunWith(RobolectricTestRunner::class)
class DorsalAppTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the root screen shows the app name`() {
        composeRule.setContent { DorsalApp() }

        composeRule.onNodeWithText("Dorsal").assertIsDisplayed()
    }
}
