package io.lakio.dorsal

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.util.Base64
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The activity's hold on a pairing link: one that was answered never comes back. */
@RunWith(RobolectricTestRunner::class)
class MainActivityTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun `an unanswered pairing link still asks after the activity is recreated`() {
        Robolectric.buildActivity(MainActivity::class.java, linkIntent()).use { controller ->
            controller.setup()
            composeRule.onNodeWithTag("pairingLinkCancel").assertIsDisplayed()

            controller.recreate()

            composeRule.onNodeWithTag("pairingLinkCancel").assertIsDisplayed()
        }
    }

    @Test
    fun `a declined pairing link does not come back when the activity is recreated`() {
        Robolectric.buildActivity(MainActivity::class.java, linkIntent()).use { controller ->
            controller.setup()
            composeRule.onNodeWithTag("pairingLinkCancel").performClick()
            composeRule.onNodeWithText("Try the demo").assertIsDisplayed()

            controller.recreate()

            composeRule.onNodeWithText("Try the demo").assertIsDisplayed()
            assertTrue(
                "the declined link asks again",
                composeRule.onAllNodesWithTag("pairingLinkCancel").fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun `a pairing link replayed from the recent apps does not ask again`() {
        val replayed = linkIntent().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        Robolectric.buildActivity(MainActivity::class.java, replayed).use { controller ->
            controller.setup()

            composeRule.onNodeWithText("Try the demo").assertIsDisplayed()
            assertTrue(composeRule.onAllNodesWithTag("pairingLinkCancel").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `an intent without a link leaves the unanswered one on screen`() {
        Robolectric.buildActivity(MainActivity::class.java, linkIntent()).use { controller ->
            controller.setup()

            controller.newIntent(Intent(Intent.ACTION_MAIN))

            composeRule.onNodeWithTag("pairingLinkCancel").assertIsDisplayed()
        }
    }

    private fun linkIntent(): Intent {
        val hostKey = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val offer = """{"v":2,"endpoint":"ws://127.0.0.1:1","deviceToken":"tok","publicKeyB64":"$hostKey","pairedDeviceId":"dev-1"}"""
        val link = "orca://pair?code=${Base64.getUrlEncoder().encodeToString(offer.toByteArray(Charsets.UTF_8))}"
        return Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse(link))
    }
}
