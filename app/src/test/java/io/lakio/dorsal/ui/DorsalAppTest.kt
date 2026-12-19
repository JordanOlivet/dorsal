package io.lakio.dorsal.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.lakio.dorsal.AppContainer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The root composable on the Robolectric JVM: the welcome gate and the demo's start destination. */
@RunWith(RobolectricTestRunner::class)
class DorsalAppTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun container() = AppContainer(RuntimeEnvironment.getApplication())

    @Test
    fun `the first launch shows the welcome, pairing disabled`() {
        composeRule.setContent { DorsalApp(container()) }

        composeRule.onNodeWithText("Dorsal").assertIsDisplayed()
        composeRule.onNodeWithText("Try the demo").assertIsEnabled().assertIsDisplayed()
        composeRule.onNodeWithText("Pair with Orca").assertIsNotEnabled()
    }

    @Test
    fun `accepting the demo opens the dashboard`() {
        composeRule.setContent { DorsalApp(container()) }

        composeRule.onNodeWithText("Try the demo").performClick()

        composeRule.onNodeWithText("northwind-api").assertIsDisplayed()
    }

    @Test
    fun `an accepted demo starts on the dashboard`() {
        val app = container()
        app.settings.update { it.copy(demoAccepted = true) }

        composeRule.setContent { DorsalApp(app) }

        composeRule.onNodeWithText("northwind-api").assertIsDisplayed()
    }
}
