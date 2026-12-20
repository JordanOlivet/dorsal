package io.lakio.dorsal.ui.launch

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.ModelOption
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.ui.components.FleetLoad
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The new agent screen: the choices it renders and the launch it sends back. */
@RunWith(RobolectricTestRunner::class)
class LaunchScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var launches = 0

    @Test
    fun `the screen types the prompt and sends the launch`() {
        setScreen(state())

        composeRule.onNodeWithText("one").assertIsDisplayed()
        composeRule.onNodeWithTag("launchPrompt").performTextInput("Fix the parser")
        composeRule.onNodeWithText("claude").performClick()
        composeRule.onNodeWithText("Opus").assertIsDisplayed()
        composeRule.onNodeWithText("Launch").assertIsEnabled()
        composeRule.onNodeWithText("Launch").performScrollTo().performClick()

        assertEquals(1, launches)
    }

    @Test
    fun `the loading state stands in before the fleet arrives`() {
        setScreen(state().copy(load = FleetLoad(loading = true)))

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
    }

    @Test
    fun `the screen says so when the instance reports no agent type`() {
        setScreen(state().copy(installed = emptyList()))

        composeRule.onNodeWithText("No agent types reported yet; the launch runs on the host's default.").assertIsDisplayed()
    }

    @Test
    fun `the screen says so when the host lists no model for the agent chosen`() {
        setScreen(
            state().copy(
                installed = listOf(InstalledAgent("claude", emptyList())),
                agentType = "claude",
            )
        )

        composeRule.onNodeWithText("The host lists no model for it; the launch runs on its default.").assertIsDisplayed()
    }

    /** The screen over a state the test holds, so its callbacks move that state like a view model. */
    private fun setScreen(initial: LaunchState) {
        composeRule.setContent {
            var state by remember { mutableStateOf(initial) }
            LaunchScreen(
                state = state,
                onToggleProject = {},
                onSetAgentType = { state = state.copy(agentType = it) },
                onSetModel = {},
                onSetKind = {},
                onSetPrompt = { state = state.copy(prompt = it) },
                onSetCount = {},
                onLaunch = { launches += 1 },
                onBack = {},
            )
        }
    }

    private fun state() = LaunchState(
        projects = listOf(
            Project("p1", "one", null, "main", "#2E7D32", null, false, false),
            Project("p2", "two", null, "main", "#1565C0", null, false, false),
        ),
        selectedProjectIds = setOf("p1"),
        installed = listOf(InstalledAgent("claude", listOf(ModelOption("opus", "Opus"), ModelOption("sonnet", "Sonnet")))),
        agentType = null,
        model = null,
        kind = AgentKind.CHAT,
        prompt = "",
        count = 1,
        baseBranch = "main",
    )
}
