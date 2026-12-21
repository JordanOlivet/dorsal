package io.lakio.dorsal.ui.settings

import android.app.NotificationManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The settings screen: the theme, the source, the notifications, the instances and the ways it reaches the rest. */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val modes = mutableListOf<ThemeModeSetting>()
    private val sources = mutableListOf<String?>()
    private val renames = mutableListOf<Pair<String, String>>()
    private val endpointEdits = mutableListOf<Pair<String, String>>()
    private var endpointEditResult: String? = null
    private val removals = mutableListOf<String>()
    private val projectSwitches = mutableListOf<Pair<String, Boolean>>()
    private val backgroundSwitches = mutableListOf<Boolean>()
    private var grantedNotifications = 0
    private var addedProjects = 0
    private var addedInstances = 0

    @Test
    fun `the screen switches the theme and opens the add project`() {
        setScreen(AppSettings(), emptyList())

        composeRule.onNodeWithText("No paired instance yet.").performScrollTo()
        composeRule.onNodeWithText("Dark").performClick()
        composeRule.onNodeWithText("Add project").performScrollTo().performClick()

        assertEquals(listOf(ThemeModeSetting.DARK), modes)
        assertEquals(1, addedProjects)
    }

    @Test
    fun `the pair button opens the pairing sheet`() {
        setScreen(AppSettings(), emptyList())

        composeRule.onNodeWithTag("addInstance").performScrollTo().performClick()

        assertEquals(1, addedInstances)
    }

    @Test
    fun `the source chips pick the demo or a saved instance`() {
        setScreen(AppSettings(activeSource = null), listOf(instance("dev-1")))

        composeRule.onNodeWithTag("source-dev-1").performScrollTo().performClick()
        composeRule.onNodeWithTag("sourceDemo").performClick()

        assertEquals(listOf<String?>("dev-1", null), sources)
    }

    @Test
    fun `the instance row uses, renames and removes`() {
        setScreen(AppSettings(activeSource = null), listOf(instance("dev-1")))

        composeRule.onNodeWithTag("useInstance").performScrollTo().performClick()
        assertEquals(listOf<String?>("dev-1"), sources)

        composeRule.onNodeWithTag("renameInstance").performClick()
        // The field opens on the instance's name: the text is replaced, not typed after it. The row
        // grows past the viewport's edge, so the actions scroll into view before the click.
        composeRule.onNodeWithTag("renameField")
            .performSemanticsAction(SemanticsActions.SetText) {
                assertTrue(it(AnnotatedString("Home Orca")))
            }
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        assertEquals(listOf("dev-1" to "Home Orca"), renames)

        composeRule.onNodeWithTag("removeInstance").performScrollTo().performClick()
        assertEquals(listOf("dev-1"), removals)
    }

    @Test
    fun `the instance row edits its endpoint`() {
        setScreen(AppSettings(activeSource = null), listOf(instance("dev-1")))

        composeRule.onNodeWithTag("editEndpoint").performScrollTo().performClick()
        // The field opens on the instance's endpoint: saving without typing sends it as it stands.
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        assertEquals(listOf("dev-1" to "ws://100.64.0.5:6768"), endpointEdits)
        // The field closes on a saved edit: the action stands again.
        composeRule.onNodeWithTag("editEndpoint").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a refused endpoint shows its reason under the field`() {
        endpointEditResult = "the endpoint is not a ws:// or wss:// address with a host"
        setScreen(AppSettings(activeSource = null), listOf(instance("dev-1")))

        composeRule.onNodeWithTag("editEndpoint").performScrollTo().performClick()
        composeRule.onNodeWithTag("endpointField")
            .performSemanticsAction(SemanticsActions.SetText) {
                assertTrue(it(AnnotatedString("http://100.64.0.5:6768")))
            }
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        composeRule.onNodeWithTag("endpointError").performScrollTo().assertIsDisplayed()
        // The field stays open on a refusal: the edit is not lost.
        composeRule.onNodeWithTag("endpointField").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the endpoint edit of one instance leaves the other row its own address`() {
        setScreen(
            AppSettings(activeSource = null),
            listOf(instance("dev-1", "ws://100.64.0.5:6768"), instance("dev-2", "ws://100.64.0.9:6768")),
        )

        // A saved edit moves its instance to the end of the list, so the rows reorder under the
        // remembered state: the row that opens second must still open on its own address.
        composeRule.onAllNodesWithTag("editEndpoint")[0].performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.onAllNodesWithTag("editEndpoint")[0].performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        assertEquals(
            listOf("dev-1" to "ws://100.64.0.5:6768", "dev-2" to "ws://100.64.0.9:6768"),
            endpointEdits,
        )
    }

    @Test
    fun `the cancelled endpoint edit restores the stored address`() {
        setScreen(AppSettings(activeSource = null), listOf(instance("dev-1")))

        composeRule.onNodeWithTag("editEndpoint").performScrollTo().performClick()
        composeRule.onNodeWithTag("endpointField")
            .performSemanticsAction(SemanticsActions.SetText) {
                assertTrue(it(AnnotatedString("ws://100.64.0.9:6768")))
            }
        composeRule.onNodeWithText("Cancel").performScrollTo().performClick()

        composeRule.onNodeWithTag("editEndpoint").performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        assertEquals(listOf("dev-1" to "ws://100.64.0.5:6768"), endpointEdits)
    }

    @Test
    fun `the background and project switches send their intents`() {
        setScreen(AppSettings(), emptyList(), listOf(project("p1", "northwind-api")))

        composeRule.onNodeWithTag("backgroundConnection").performScrollTo().performClick()
        composeRule.onNodeWithTag("notifications-p1").performScrollTo().performClick()

        assertEquals(listOf(true), backgroundSwitches)
        assertEquals(listOf("p1" to false), projectSwitches)
    }

    @Test
    fun `the grant button shows when notifications are off and asks when clicked`() {
        notificationsEnabled(false)
        setScreen(AppSettings(), emptyList())

        composeRule.onNodeWithTag("grantNotifications").performScrollTo().assertIsDisplayed().performClick()

        assertEquals(1, grantedNotifications)
    }

    @Test
    fun `the grant button stays away when notifications are on`() {
        notificationsEnabled(true)
        setScreen(AppSettings(), emptyList())

        assertTrue(
            "the grant button shows while notifications are on",
            composeRule.onAllNodesWithTag("grantNotifications").fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun notificationsEnabled(enabled: Boolean) {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java))
            .setNotificationsEnabled(enabled)
    }

    private fun setScreen(settings: AppSettings, instances: List<Instance>, projects: List<Project> = emptyList()) {
        // The state is mutable so a callback can move the rows the way the store does: a saved edit
        // goes to the end of the list (InstanceStore.upsert), and the rows must keep their own state
        // through that reorder.
        var current by mutableStateOf(SettingsScreenState(settings, instances, projects))
        composeRule.setContent {
            SettingsScreen(
                state = current,
                onSetThemeMode = { modes += it },
                onSetSource = { sources += it },
                onSetProjectNotifications = { id, enabled -> projectSwitches += id to enabled },
                onSetBackgroundConnection = { backgroundSwitches += it },
                onRequestNotifications = { grantedNotifications += 1 },
                onAddInstance = { addedInstances += 1 },
                onRenameInstance = { id, name -> renames += id to name },
                onEditEndpoint = { id, endpoint ->
                    endpointEdits += id to endpoint
                    if (endpointEditResult == null) {
                        val edited = current.instances.single { it.id == id }.copy(endpoint = endpoint)
                        current = current.copy(instances = current.instances.filterNot { it.id == id } + edited)
                    }
                    endpointEditResult
                },
                onRemoveInstance = { removals += it },
                onOpenAddProject = { addedProjects += 1 },
                onBack = {},
            )
        }
    }

    private fun project(id: String, name: String) =
        Project(id, name, "owner/$name", "main", "#2E7D32", null, false, false)

    private fun instance(id: String, endpoint: String = "ws://100.64.0.5:6768") = Instance(
        id = id,
        name = "Orca at 100.64.0.5",
        endpoint = endpoint,
        hostKey = "key",
        deviceId = null,
        lastSeen = null,
    )
}
