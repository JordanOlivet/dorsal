package io.lakio.dorsal.ui.approvals

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Approval
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ApprovalKind
import io.lakio.dorsal.domain.ApprovalOption
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.ui.components.FleetLoad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The approvals screen (docs/SPEC.md, screen 7): answered in place, quick replies for a terminal. */
@RunWith(RobolectricTestRunner::class)
class ApprovalsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sent = mutableListOf<Pair<String, String>>()
    private val approvals = mutableListOf<Pair<String, ApprovalIntent>>()

    @Test
    fun `the approvals answer in place and the terminal agent its quick replies`() {
        setScreen()

        composeRule.onNodeWithText("one • Work on t1").assertIsDisplayed()
        composeRule.onNodeWithText("Yes").performClick()
        assertEquals(listOf("t1" to "Yes"), sent)

        composeRule.onNodeWithText("Allow once").performClick()
        assertEquals(listOf("ap1" to ApprovalIntent.ALLOW_ONCE), approvals)
    }

    @Test
    fun `an empty list says nothing needs you`() {
        composeRule.setContent {
            ApprovalsScreen(
                state = ApprovalsState(entries = emptyList()),
                onRespondApproval = { _, _, _ -> },
                onRespondQuestion = { _, _, _ -> },
                onSend = { _, _ -> },
                onOpenAgent = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Nothing needs you.").assertIsDisplayed()
    }

    @Test
    fun `the loading state stands in before the fleet arrives`() {
        composeRule.setContent {
            ApprovalsScreen(
                state = ApprovalsState(entries = emptyList(), load = FleetLoad(loading = true)),
                onRespondApproval = { _, _, _ -> },
                onRespondQuestion = { _, _, _ -> },
                onSend = { _, _ -> },
                onOpenAgent = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
        assertTrue(
            "the empty text shows while the fleet is still loading",
            composeRule.onAllNodesWithText("Nothing needs you.").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `a conversation that could not be read is said, and the agent still stands`() {
        composeRule.setContent {
            ApprovalsScreen(
                state = ApprovalsState(
                    entries = listOf(
                        ApprovalEntry(
                            agent = agent("t1", AgentKind.TERMINAL, AgentState.NEEDS_REPLY),
                            project = project(),
                            pending = emptyList(),
                        ),
                    ),
                    readError = "the conversation of t1 could not be read: the host never answered",
                ),
                onRespondApproval = { _, _, _ -> },
                onRespondQuestion = { _, _, _ -> },
                onSend = { _, _ -> },
                onOpenAgent = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithTag("approvalsReadError").assertIsDisplayed()
        composeRule.onNodeWithText("one • Work on t1").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp")
    fun `the approval options wrap instead of crushing the last one`() {
        // The audit's item 7: one Row of FilledTonalButton per approval or question, long or
        // several option labels crushing the same way as the chips did (R-2.6).
        composeRule.setContent {
            ApprovalsScreen(
                state = ApprovalsState(
                    entries = listOf(
                        ApprovalEntry(
                            agent = agent("c1", AgentKind.CHAT, AgentState.NEEDS_APPROVAL),
                            project = project(),
                            pending = listOf(
                                ApprovalItem(
                                    id = "ap1",
                                    at = 0L,
                                    approval = Approval(
                                        agentSessionId = "c1",
                                        kind = ApprovalKind.SHELL_COMMAND,
                                        title = "Run the suite",
                                        detail = "npm test",
                                        options = listOf(
                                            ApprovalOption("o1", "Allow once", ApprovalIntent.ALLOW_ONCE),
                                            ApprovalOption("o2", "Always allow in this worktree", ApprovalIntent.ALLOW_ALWAYS),
                                            ApprovalOption("o3", "Reject once", ApprovalIntent.REJECT_ONCE),
                                            ApprovalOption("o4", "Reject always and clean up the changes", ApprovalIntent.REJECT_ALWAYS),
                                        ),
                                    ),
                                    answeredWith = null,
                                ),
                            ),
                        ),
                    ),
                ),
                onRespondApproval = { _, _, _ -> },
                onRespondQuestion = { _, _, _ -> },
                onSend = { _, _ -> },
                onOpenAgent = {},
                onBack = {},
            )
        }

        val last = composeRule.onNodeWithText("Reject always and clean up the changes").fetchSemanticsNode().boundsInRoot
        assertTrue("the last option reads as one line, wider than tall", last.height < last.width)
    }

    private fun setScreen() {
        composeRule.setContent {
            ApprovalsScreen(
                state = ApprovalsState(
                    entries = listOf(
                        ApprovalEntry(
                            agent = agent("t1", AgentKind.TERMINAL, AgentState.NEEDS_REPLY),
                            project = project(),
                            pending = emptyList(),
                        ),
                        ApprovalEntry(
                            agent = agent("c1", AgentKind.CHAT, AgentState.NEEDS_APPROVAL),
                            project = project(),
                            pending = listOf(
                                ApprovalItem(
                                    id = "ap1",
                                    at = 0L,
                                    approval = Approval(
                                        agentSessionId = "c1",
                                        kind = ApprovalKind.SHELL_COMMAND,
                                        title = "Run the suite",
                                        detail = "npm test",
                                        options = listOf(ApprovalOption("o1", "Allow once", ApprovalIntent.ALLOW_ONCE)),
                                    ),
                                    answeredWith = null,
                                ),
                            ),
                        ),
                    ),
                ),
                onRespondApproval = { _, id, intent -> approvals += id to intent },
                onRespondQuestion = { _, _, _ -> },
                onSend = { agentId, text -> sent += agentId to text },
                onOpenAgent = {},
                onBack = {},
            )
        }
    }

    private fun project() = Project("p1", "one", null, "main", "#2E7D32", null, false, false)

    private fun agent(id: String, kind: AgentKind, state: AgentState) = Agent(
        sessionId = id,
        worktreeId = "w1",
        kind = kind,
        agentType = "claude",
        model = null,
        title = "Work on $id",
        state = state,
        updatedAt = 0L,
        lastMessage = null,
    )
}
