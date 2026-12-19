package io.lakio.dorsal.ui.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.Instance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The settings screen: the theme, the source, the instances and the ways it reaches the rest. */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val modes = mutableListOf<ThemeModeSetting>()
    private val sources = mutableListOf<String?>()
    private val renames = mutableListOf<Pair<String, String>>()
    private val removals = mutableListOf<String>()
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

    private fun setScreen(settings: AppSettings, instances: List<Instance>) {
        composeRule.setContent {
            SettingsScreen(
                state = SettingsScreenState(settings, instances),
                onSetThemeMode = { modes += it },
                onSetSource = { sources += it },
                onAddInstance = { addedInstances += 1 },
                onRenameInstance = { id, name -> renames += id to name },
                onRemoveInstance = { removals += it },
                onOpenAddProject = { addedProjects += 1 },
                onBack = {},
            )
        }
    }

    private fun instance(id: String) = Instance(
        id = id,
        name = "Orca at 100.64.0.5",
        endpoint = "ws://100.64.0.5:6768",
        hostKey = "key",
        deviceId = null,
        lastSeen = null,
    )
}
