package io.lakio.dorsal.ui.drawer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentFilter
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.FleetCounters
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
import io.lakio.dorsal.ui.dashboard.DashboardScreen
import io.lakio.dorsal.ui.dashboard.DashboardState
import io.lakio.dorsal.ui.components.FleetLoad
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** The drawer panel on the Robolectric JVM: it opens on the conversations, grouped and dated. */
@RunWith(RobolectricTestRunner::class)
class DrawerScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the drawer opens on the conversations, grouped by project and day`() {
        val groups = groupsOf(sampleFleet(), sampleFleet().agents, emptyMap())
        setScreen(DrawerState(query = "", groups = groups))

        composeRule.onNodeWithContentDescription("Open the conversations").performClick()

        composeRule.onNodeWithText("one").assertIsDisplayed()
        composeRule.onNodeWithText("Fix the parser").assertIsDisplayed()
        composeRule.onNodeWithText(LocalDate.ofEpochDay(2).toString()).assertIsDisplayed()
        composeRule.onNodeWithText(LocalDate.ofEpochDay(1).toString()).assertIsDisplayed()
    }

    @Test
    fun `the drawer's search field does not take focus when the drawer opens`() {
        setScreen(DrawerState(query = "", groups = groupsOf(sampleFleet(), sampleFleet().agents, emptyMap())))

        composeRule.onNodeWithContentDescription("Open the conversations").performClick()

        // The audit found the field taking focus at open, the keyboard covering half the list
        // (R-2.6, the audit's item 4); the field takes focus on a tap, not on the drawer's opening.
        composeRule.onNodeWithText("Search agents").assertIsNotFocused()
    }

    @Test
    fun `the drawer's loading state stands in before the fleet arrives`() {
        setScreen(DrawerState(query = "", groups = emptyList(), load = FleetLoad(loading = true)))

        composeRule.onNodeWithContentDescription("Open the conversations").performClick()

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
    }

    @Test
    fun `the drawer says so when no conversation waits`() {
        setScreen(DrawerState(query = "", groups = emptyList()))

        composeRule.onNodeWithContentDescription("Open the conversations").performClick()

        composeRule.onNodeWithText("No conversations yet.").assertIsDisplayed()
    }

    private fun setScreen(drawer: DrawerState) {
        composeRule.setContent {
            DashboardScreen(
                state = DashboardState(
                    counters = FleetCounters(0, 0, 0, 0),
                    sections = emptyList(),
                    projectRows = emptyList(),
                    filter = AgentFilter(),
                ),
                drawer = drawer,
                onQueryChange = {},
                onToggleStateGroup = {},
                onSetProject = {},
                onOpenApprovals = {},
                onOpenProject = {},
                onOpenAgent = {},
                onOpenSettings = {},
            )
        }
    }

    private fun sampleFleet(): FleetSnapshot = FleetSnapshot(
        projects = listOf(Project("one", "one", null, "main", "#2E7D32", null, false, false)),
        worktrees = listOf(Worktree("w1", "one", "main", "/repos/one", null)),
        agents = listOf(
            agent("a1", "Fix the parser", 2 * DAY_MS),
            agent("a3", "Write the tests", DAY_MS),
        ),
    )

    private fun agent(id: String, title: String, at: Long) = Agent(
        sessionId = id,
        worktreeId = "w1",
        kind = AgentKind.CHAT,
        agentType = "claude",
        model = null,
        title = title,
        state = AgentState.DONE,
        updatedAt = at,
        lastMessage = null,
    )

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
