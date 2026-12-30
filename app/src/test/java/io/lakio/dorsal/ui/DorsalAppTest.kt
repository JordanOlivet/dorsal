package io.lakio.dorsal.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.lakio.dorsal.AppContainer
import io.lakio.dorsal.NotificationTap
import io.lakio.dorsal.data.FakeCredentialVault
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The root composable on the Robolectric JVM: the welcome gate, the demo's start destination, and
 * the walks the graph owes — the dashboard's body, its sections and its top bar all lay out here,
 * so a test clicks its way to the screens beneath instead of trusting the wiring alone.
 */
@RunWith(RobolectricTestRunner::class)
class DorsalAppTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun container() = AppContainer(RuntimeEnvironment.getApplication().filesDir)

    /** A container whose pairing seals into memory: the Keystore is not on the JVM. */
    private fun pairableContainer() =
        AppContainer(RuntimeEnvironment.getApplication().filesDir, vault = FakeCredentialVault())

    @Test
    fun `the first launch shows the welcome and offers the pairing`() {
        composeRule.setContent { DorsalApp(container()) }

        composeRule.onNodeWithText("Dorsal").assertIsDisplayed()
        composeRule.onNodeWithText("Try the demo").assertIsEnabled().assertIsDisplayed()
        composeRule.onNodeWithText("Pair with Orca").assertIsEnabled()
    }

    @Test
    fun `the welcome opens the pairing sheet and a pasted link pairs`() {
        composeRule.setContent { DorsalApp(pairableContainer()) }

        composeRule.onNodeWithTag("pairWithOrca").performClick()
        composeRule.onNodeWithTag("pairingLink").performTextInput(pairingLink())
        composeRule.onNodeWithTag("pairingSubmit").performClick()

        // A dashboard-only node: the walk proves the link paired and the source switched to it.
        composeRule.onNodeWithText("Needs you").assertIsDisplayed()
    }

    @Test
    fun `a pairing link handed over by the system pairs nothing before the user confirms`() {
        val app = pairableContainer()
        openWithLink(app)

        composeRule.onNodeWithText("Orca at 127.0.0.1").assertIsDisplayed()
        composeRule.onNodeWithText("ws://127.0.0.1:1").assertIsDisplayed()
        val warning = composeRule.onNodeWithText("Pair only if you opened this link yourself", substring = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val host = composeRule.onNodeWithText("Orca at 127.0.0.1").fetchSemanticsNode().boundsInRoot
        assertTrue("the address stands above the warning and can push it away", warning.bottom <= host.top)
        assertNothingPaired(app)
    }

    @Test
    fun `a confirmed pairing link pairs and opens the dashboard`() {
        val app = pairableContainer()
        openWithLink(app)

        composeRule.onNodeWithTag("pairingLinkConfirm").performClick()

        composeRule.onNodeWithText("Needs you").assertIsDisplayed()
        assertEquals("dev-1", app.settings.settings.value.activeSource)
        assertNull("the paired link still stands", pendingLink)
    }

    @Test
    fun `a declined pairing link leaves the app as it was`() {
        val app = pairableContainer()
        openWithLink(app)

        composeRule.onNodeWithTag("pairingLinkCancel").performClick()

        composeRule.onNodeWithText("Try the demo").assertIsDisplayed()
        assertNothingPaired(app)
        assertNull("the declined link still stands", pendingLink)
    }

    @Test
    fun `a link the vault refuses to seal says why and pairs nothing`() {
        val app = AppContainer(
            RuntimeEnvironment.getApplication().filesDir,
            vault = FakeCredentialVault().apply { sealFails = true },
        )
        openWithLink(app)

        composeRule.onNodeWithTag("pairingLinkConfirm").performClick()

        composeRule.onNodeWithTag("pairingLinkError").assertIsDisplayed()
        assertNothingPaired(app)
    }

    @Test
    fun `a link that is no pairing offer is dropped without a question`() {
        val app = pairableContainer()
        openWithLink(app, Uri.parse("orca://pair?code=nothing"))

        composeRule.onNodeWithText("Try the demo").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("pairingLinkConfirm").fetchSemanticsNodes().isEmpty())
        assertNull("the unreadable link still stands", pendingLink)
    }

    @Test
    fun `a pairing link that would replace a saved instance names it`() {
        val app = pairableContainer()
        app.pairing.pair(pairingLink())
        app.instances.upsert(app.instances.instances.value.single().copy(name = "My desktop"))
        openWithLink(app)

        composeRule.onNodeWithText("replaces the saved instance \"My desktop\"", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a second pairing link asks afresh, without the first one's error`() {
        val vault = FakeCredentialVault().apply { sealFails = true }
        openWithLink(AppContainer(RuntimeEnvironment.getApplication().filesDir, vault = vault))
        composeRule.onNodeWithTag("pairingLinkConfirm").performClick()
        composeRule.onNodeWithTag("pairingLinkError").assertIsDisplayed()

        pendingLink = Uri.parse(pairingLink(token = "tok-2"))

        composeRule.onNodeWithTag("pairingLinkConfirm").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("pairingLinkError").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `accepting the demo opens the dashboard`() {
        composeRule.setContent { DorsalApp(container()) }

        composeRule.onNodeWithText("Try the demo").performClick()

        composeRule.onNodeWithText("Dorsal").assertIsDisplayed()
        assertTrue(
            "the welcome is still on screen",
            composeRule.onAllNodesWithText("Try the demo").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `an accepted demo starts on the dashboard`() {
        val app = container()
        app.settings.update { it.copy(demoAccepted = true) }

        composeRule.setContent { DorsalApp(app) }

        // A dashboard-only node: the welcome carries the same title, so the title proves nothing.
        composeRule.onNodeWithText("Needs you").assertIsDisplayed()
    }

    @Test
    fun `the top bar opens the settings`() {
        val app = container()
        app.settings.update { it.copy(demoAccepted = true) }

        composeRule.setContent { DorsalApp(app) }

        composeRule.onNodeWithContentDescription("Settings").performClick()

        // The settings hold it below their scroll: the scroll brings it up, the display proves the walk.
        composeRule.onNodeWithText("Add project").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the dashboard walks to a project and its agent conversation`() {
        val app = container()
        app.settings.update { it.copy(demoAccepted = true) }

        composeRule.setContent { DorsalApp(app) }

        // The drawer of the conversations composes off-screen and repeats the project names: only the
        // section header carries a click action.
        composeRule.onNode(hasText("northwind-api") and hasClickAction()).performClick()
        composeRule.onNodeWithText("Launch agents").assertIsDisplayed()

        composeRule.onNode(hasText("Refactor the booking service", substring = true) and hasClickAction()).performClick()

        composeRule.onNodeWithTag("conversationInput").assertIsDisplayed()
    }

    @Test
    fun `a notification tap on an agent opens its conversation`() {
        val app = container()
        app.settings.update { it.copy(demoAccepted = true) }

        composeRule.setContent {
            DorsalApp(app, notificationTap = NotificationTap.Session("nw-a1"), onNotificationTapHandled = {})
        }

        composeRule.onNodeWithTag("conversationInput").assertIsDisplayed()
    }

    @Test
    fun `a notification tap on a project opens the project`() {
        val app = container()
        app.settings.update { it.copy(demoAccepted = true) }

        composeRule.setContent {
            DorsalApp(app, notificationTap = NotificationTap.Project("northwind-api"), onNotificationTapHandled = {})
        }

        composeRule.onNodeWithText("Launch agents").assertIsDisplayed()
    }

    // The link the activity holds, cleared once the app has handled it.
    private var pendingLink by mutableStateOf<Uri?>(null)

    private fun openWithLink(app: AppContainer, link: Uri = Uri.parse(pairingLink())) {
        pendingLink = link
        composeRule.setContent {
            DorsalApp(app, deepLink = pendingLink, onDeepLinkHandled = { pendingLink = null })
        }
        composeRule.waitForIdle()
    }

    private fun assertNothingPaired(app: AppContainer) {
        assertEquals(emptyList<String>(), app.instances.instances.value.map { it.id })
        assertNull(app.settings.settings.value.activeSource)
        assertNull(app.credentials.token("dev-1"))
    }

    /** A pairing offer for a host that refuses at once: the walk never waits on its connection. */
    private fun pairingLink(token: String = "tok"): String {
        val hostKey = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val offer = """{"v":2,"endpoint":"ws://127.0.0.1:1","deviceToken":"$token","publicKeyB64":"$hostKey","pairedDeviceId":"dev-1"}"""
        return "orca://pair?code=${Base64.getUrlEncoder().encodeToString(offer.toByteArray(Charsets.UTF_8))}"
    }
}
