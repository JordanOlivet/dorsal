package io.lakio.dorsal.ui.welcome

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The first-launch screen: the two ways past it, the demo and the pairing (E.10). */
@RunWith(RobolectricTestRunner::class)
class WelcomeScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var demos = 0
    private var pairs = 0

    @Test
    fun `the welcome offers the demo and the pairing`() {
        composeRule.setContent {
            WelcomeScreen(onTryDemo = { demos += 1 }, onPair = { pairs += 1 })
        }

        composeRule.onNodeWithText("Dorsal").assertIsDisplayed()
        composeRule.onNodeWithText("Try the demo").performClick()
        composeRule.onNodeWithTag("pairWithOrca").performClick()

        assertEquals(1, demos)
        assertEquals(1, pairs)
    }
}
