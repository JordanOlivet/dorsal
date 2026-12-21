package io.lakio.dorsal.ui.project

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.lakio.dorsal.data.ProjectDefaults
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.InstalledAgent
import io.lakio.dorsal.domain.ModelOption
import io.lakio.dorsal.domain.LinkedPullRequest
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
import io.lakio.dorsal.ui.components.FleetLoad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The project detail screen: what it shows, and the group actions and settings it sends back. */
@RunWith(RobolectricTestRunner::class)
class ProjectScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val openedChanges = mutableListOf<String>()
    private val openedAgents = mutableListOf<String>()
    private val savedBranches = mutableListOf<String>()
    private var launches = 0

    @Test
    fun `the detail shows the project and opens the changes, the launch and the branch`() {
        setScreen()

        composeRule.onNodeWithText("one").assertIsDisplayed()
        composeRule.onNodeWithText("feat/x • #5 The dashboard layout").assertIsDisplayed()
        composeRule.onNodeWithText("Review changes").performClick()
        composeRule.onNodeWithText("Launch agents").performClick()
        composeRule.onNodeWithTag("projectList").performScrollToNode(hasText("Save"))
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("w1"), openedChanges)
        assertEquals(1, launches)
        assertEquals(listOf("main"), savedBranches)
    }

    @Test
    fun `an agent row opens its conversation`() {
        setScreen()

        composeRule.onNodeWithText("The running work", substring = true).performClick()

        assertEquals(listOf("a1"), openedAgents)
    }

    @Test
    fun `the loading state stands in before the fleet arrives`() {
        setScreen(sampleState().copy(load = FleetLoad(loading = true)))

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
    }

    @Test
    fun `a project gone from the fleet says so`() {
        setScreen(sampleState().copy(project = null))

        composeRule.onNodeWithText("This project is no longer in the fleet.").assertIsDisplayed()
    }

    // The layout audit (2026-12-20) found the plain rows crushing their last chip to one character
    // per line where the content passes the screen width. A crushed label stands taller than wide, a
    // wrapped one wider than tall. The chip row reproduces the crush under Robolectric at a narrow
    // phone width; the button rows do not — Robolectric's text metrics run narrower than the device's
    // and the Material buttons carry a 48 dp minimum — so the device run verifies those, per the plan.

    @Test
    @Config(qualifiers = "w320dp-h700dp")
    fun `the model chips wrap instead of crushing the last one`() {
        val many = (1..12).map { ModelOption("m$it", "Model option $it") }
        setScreen(
            sampleState().copy(
                installed = listOf(InstalledAgent("claude", many)),
                defaults = ProjectDefaults(agentType = "claude"),
            ),
        )

        composeRule.onNodeWithTag("projectList").performScrollToNode(hasText("Model option 12"))
        val last = composeRule.onNodeWithText("Model option 12").fetchSemanticsNode().boundsInRoot
        assertTrue("the last model chip reads as one line, wider than tall", last.height < last.width)
    }

    private fun setScreen(state: ProjectState = sampleState()) {
        composeRule.setContent {
            ProjectScreen(
                state = state,
                onTogglePinned = {},
                onToggleNotifications = {},
                onSetDefaults = { _, _ -> },
                onSetBaseBranch = { savedBranches += it },
                onInterruptAll = {},
                onLaunch = { launches += 1 },
                onOpenApprovals = {},
                onOpenAgent = { openedAgents += it },
                onOpenChanges = { openedChanges += it },
                onBack = {},
            )
        }
    }

    private fun sampleState() = ProjectState(
        project = Project("p1", "one", null, "main", "#2E7D32", null, false, false),
        agents = listOf(
            Agent("a1", "w1", AgentKind.CHAT, "claude", null, "The running work", AgentState.RUNNING, 5L, null),
        ),
        worktrees = listOf(
            Worktree(
                "w1",
                "p1",
                "feat/x",
                "/repos/one",
                LinkedPullRequest(5, "https://github.com/o/r/pull/5", "The dashboard layout"),
            ),
        ),
        changesWaiting = listOf(
            Worktree("w1", "p1", "feat/x", "/repos/one", null),
        ),
        activity = listOf(
            Agent("a1", "w1", AgentKind.CHAT, "claude", null, "The running work", AgentState.RUNNING, 5L, null),
        ),
        pinned = false,
        defaults = ProjectDefaults(),
        baseBranch = "main",
        installed = listOf(InstalledAgent("claude", listOf(ModelOption("opus", "Opus"), ModelOption("sonnet", "Sonnet")))),
    )
}
