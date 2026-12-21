package io.lakio.dorsal.ui.dashboard

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentFilter
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
import io.lakio.dorsal.domain.counters
import io.lakio.dorsal.ui.components.FleetLoad
import io.lakio.dorsal.ui.drawer.DrawerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The dashboard screen on a fleet of its own: what it renders, and the intents it sends back. */
@RunWith(RobolectricTestRunner::class)
class DashboardScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val toggled = mutableListOf<Set<AgentState>>()
    private val chosen = mutableListOf<String?>()
    private val openedAgents = mutableListOf<String>()
    private val openedProjects = mutableListOf<String>()

    @Test
    fun `the dashboard lists the projects, the counters and the agents`() {
        setScreen(stateOf(sampleFleet()))

        composeRule.onNodeWithText("one").assertIsDisplayed()
        composeRule.onNodeWithText("two").assertIsDisplayed()
        composeRule.onNodeWithText("1 running").assertIsDisplayed()
        composeRule.onNodeWithText("Work on a1").assertIsDisplayed()
        composeRule.onNodeWithText("Needs reply").assertIsDisplayed()
    }

    @Test
    fun `an agent row opens its conversation`() {
        setScreen(stateOf(sampleFleet()))

        composeRule.onNodeWithText("Work on a3").performClick()

        assertEquals(listOf("a3"), openedAgents)
    }

    @Test
    fun `a state chip sends its group and an empty result says so`() {
        setScreen(stateOf(sampleFleet(), AgentFilter(states = setOf(AgentState.ERROR))))

        composeRule.onNodeWithText("No agents match the filter.").assertIsDisplayed()
        composeRule.onNodeWithText("one").assertIsNotDisplayed()

        composeRule.onNodeWithText("Running").performClick()

        assertEquals(listOf(setOf(AgentState.RUNNING)), toggled)
    }

    @Test
    fun `the selector sheet answers the project choice`() {
        setScreen(stateOf(sampleFleet()))

        composeRule.onNodeWithContentDescription("Choose the project").performClick()
        composeRule.onNodeWithText("All projects").assertIsDisplayed()
        composeRule.onNodeWithText("0 running • 1 needs you").performClick()

        assertEquals(listOf("two"), chosen)
        composeRule.onNodeWithText("All projects").assertIsNotDisplayed()
    }

    @Test
    fun `the project header opens the project and its chevron collapses the section`() {
        setScreen(stateOf(sampleFleet()))

        composeRule.onNodeWithText("one").performClick()
        assertEquals(listOf("one"), openedProjects)

        // Two sections are expanded, in the snapshot's order: the second chevron folds the second one.
        composeRule.onAllNodes(hasContentDescription("Collapse the section"))[1].performClick()

        assertTrue(
            "the section did not collapse",
            composeRule.onAllNodesWithText("Work on a1").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `the selector sheet scrolls to its last project`() {
        // The audit's fleet of seventeen projects passed the sheet's height and clipped (R-2.6,
        // the audit's item 9); a fleet of twenty stands in for it.
        val fleet = FleetSnapshot(
            projects = (1..20).map { Project("p$it", "project $it", null, "main", "#2E7D32", null, pinned = false, hidden = false) },
            worktrees = emptyList(),
            agents = emptyList(),
        )
        setScreen(stateOf(fleet))

        composeRule.onNodeWithContentDescription("Choose the project").performClick()
        composeRule.onNodeWithText("project 20").performScrollTo()
        composeRule.onNodeWithText("project 20").assertIsDisplayed()
    }

    @Test
    fun `the fold control meets the platform's touch target`() {
        // The audit's chevron was a text glyph with 4 dp of padding, a touch target under the
        // 48 dp minimum (R-2.6, the audit's item 11); it now reads against the top bar's IconButton.
        setScreen(stateOf(sampleFleet()))

        val fold = composeRule.onAllNodes(hasContentDescription("Collapse the section"))[0].fetchSemanticsNode().boundsInRoot
        val platformTarget = composeRule.onNodeWithContentDescription("Open the conversations").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "the fold control is at least the size the platform's IconButtons give",
            fold.width >= platformTarget.width && fold.height >= platformTarget.height,
        )
    }

    @Test
    fun `the top bar tells the connection state in words and colour`() {
        setScreen(stateOf(sampleFleet()).copy(connection = Connection(ConnectionState.CONNECTED)))

        composeRule.onNodeWithTag("connectionIndicator").assertIsDisplayed()
        composeRule.onNodeWithText("Connected").assertIsDisplayed()
    }

    @Test
    fun `a failed connection reads as disconnected`() {
        setScreen(stateOf(sampleFleet()).copy(connection = Connection(ConnectionState.FAILED, "the host refused")))

        composeRule.onNodeWithTag("connectionIndicator").assertIsDisplayed()
        composeRule.onNodeWithText("Disconnected").assertIsDisplayed()
    }

    @Test
    fun `the loading state stands in before the fleet arrives`() {
        setScreen(stateOf(FleetSnapshot(emptyList(), emptyList(), emptyList())).copy(load = FleetLoad(loading = true)))

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
        assertTrue(
            "the filter's empty text shows while the fleet is still loading",
            composeRule.onAllNodesWithText("No agents match the filter.").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `an empty fleet says no projects, not the filter`() {
        setScreen(stateOf(FleetSnapshot(emptyList(), emptyList(), emptyList())))

        composeRule.onNodeWithText("No projects yet.").assertIsDisplayed()
    }

    @Test
    fun `a failed host without data is the error`() {
        setScreen(
            stateOf(FleetSnapshot(emptyList(), emptyList(), emptyList()))
                .copy(load = FleetLoad(loading = false, error = "the host could not be reached")),
        )

        composeRule.onNodeWithText("the host could not be reached").assertIsDisplayed()
    }

    private fun setScreen(state: DashboardState) {
        composeRule.setContent {
            DashboardScreen(
                state = state,
                drawer = DrawerState(query = "", groups = emptyList()),
                onQueryChange = {},
                onToggleStateGroup = { toggled += it },
                onSetProject = { chosen += it },
                onOpenApprovals = {},
                onOpenProject = { openedProjects += it },
                onOpenAgent = { openedAgents += it },
                onOpenSettings = {},
            )
        }
    }

    private fun stateOf(snapshot: FleetSnapshot, filter: AgentFilter = AgentFilter()) = DashboardState(
        counters = snapshot.counters(),
        sections = sectionsOf(snapshot, filter),
        projectRows = rowsOf(snapshot),
        filter = filter,
    )

    private fun sampleFleet(): FleetSnapshot = FleetSnapshot(
        projects = listOf(
            Project("two", "two", null, "main", "#1565C0", null, pinned = false, hidden = false),
            Project("one", "one", null, "main", "#2E7D32", null, pinned = true, hidden = false),
        ),
        worktrees = listOf(
            Worktree("w1", "one", "main", "/repos/one", null),
            Worktree("w2", "two", "main", "/repos/two", null),
        ),
        agents = listOf(
            agent("a1", "w1", AgentState.RUNNING),
            agent("a2", "w1", AgentState.DONE),
            agent("a3", "w2", AgentState.NEEDS_REPLY),
        ),
    )

    private fun agent(id: String, worktreeId: String, state: AgentState) = Agent(
        sessionId = id,
        worktreeId = worktreeId,
        kind = AgentKind.CHAT,
        agentType = "claude",
        model = null,
        title = "Work on $id",
        state = state,
        updatedAt = 0L,
        lastMessage = null,
    )
}
