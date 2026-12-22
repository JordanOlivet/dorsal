package io.lakio.dorsal.ui.conversation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Approval
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ApprovalOption
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The conversation screen: the Markdown renders, the cards answer in place, the input bar sends. */
@RunWith(RobolectricTestRunner::class)
class ConversationScreenTest {

    private companion object {
        const val MARKDOWN_TIMEOUT_MS = 5_000L
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val sent = mutableListOf<String>()
    private val approvals = mutableListOf<Pair<String, ApprovalIntent>>()

    @Test
    fun `the markdown renders and the approval answers in place`() {
        val answered = mutableListOf<Pair<String, ApprovalIntent>>()
        setScreen(chatState(), onRespondApproval = { id, intent -> answered += id to intent })

        composeRule.waitUntil(MARKDOWN_TIMEOUT_MS) {
            composeRule.onAllNodesWithText("The plan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("The plan").assertIsDisplayed()
        composeRule.onNodeWithText("first step").assertIsDisplayed()
        composeRule.onNodeWithText("Allow once").performClick()

        assertEquals(listOf("ap1" to ApprovalIntent.ALLOW_ONCE), answered)
    }

    @Test
    fun `the input bar sends what is typed`() {
        setScreen(chatState())

        composeRule.onNodeWithTag("conversationInput").performTextInput("go")
        composeRule.onNodeWithContentDescription("Send").performClick()

        assertEquals(listOf("go"), sent)
    }

    @Test
    fun `the terminal agent offers its quick replies`() {
        setScreen(terminalState())

        composeRule.onNodeWithText("Yes").assertIsDisplayed()
        composeRule.onNodeWithText("Yes").performClick()

        assertEquals(listOf("Yes"), sent)
    }

    @Test
    fun `a failed read shows its error instead of an empty conversation`() {
        setScreen(
            ConversationState(
                items = emptyList(),
                agent = agent(AgentKind.TERMINAL, AgentState.DONE),
                loadError = "the host never answered agent.read",
            )
        )

        composeRule.onNodeWithTag("conversationError").assertIsDisplayed()
    }

    @Test
    fun `the terminal transcript says its missing clock once above the list`() {
        setScreen(
            ConversationState(
                items = listOf(Message("m1", 0L, Role.ASSISTANT, "Run the tests?")),
                agent = agent(AgentKind.TERMINAL, AgentState.DONE, updatedAt = System.currentTimeMillis()),
            )
        )

        composeRule.onNodeWithTag("transcriptNote").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Read from the agent's files, which carry no timestamps. Last change just now."
        ).assertIsDisplayed()
    }

    @Test
    fun `the chat conversation shows no clock line`() {
        setScreen(chatState())

        assertTrue(
            "the clock line belongs to a terminal transcript only",
            composeRule.onAllNodesWithTag("transcriptNote").fetchSemanticsNodes().isEmpty(),
        )
    }

    // The restart is the chat's (R-2.11): a stopped terminal agent offers none, and the conversation
    // whose terminal ended says so and offers the relaunch instead.

    @Test
    fun `a stopped terminal agent offers no restart`() {
        setScreen(ConversationState(items = emptyList(), agent = agent(AgentKind.TERMINAL, AgentState.STOPPED)))

        assertTrue(
            "the restart would open a second agent, not bring the stopped one back",
            composeRule.onAllNodesWithContentDescription("Restart the agent").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `a stopped chat agent still offers its restart`() {
        setScreen(ConversationState(items = emptyList(), agent = agent(AgentKind.CHAT, AgentState.STOPPED)))

        composeRule.onNodeWithContentDescription("Restart the agent").assertIsDisplayed()
    }

    @Test
    fun `the ended terminal says the transcript is frozen and offers the relaunch`() {
        setScreen(endedState())

        composeRule.onNodeWithTag("terminalEndedNote").assertIsDisplayed()
        composeRule.onNodeWithText("The agent's terminal has ended. The transcript below is frozen.").assertIsDisplayed()
        composeRule.onNodeWithText("Open a new agent in this workspace").assertIsDisplayed()
    }

    @Test
    fun `the relaunch button opens a new agent in the workspace`() {
        val relaunched = mutableListOf<Int>()
        setScreen(endedState(), onRelaunch = { relaunched += 1 })

        composeRule.onNodeWithTag("relaunchButton").performClick()

        assertEquals(listOf(1), relaunched)
    }

    @Test
    fun `the ended terminal's conversation offers no input`() {
        setScreen(endedState())

        assertTrue(
            "the field would send to a terminal that ended",
            composeRule.onAllNodesWithTag("conversationInput").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `the relaunch failure shows in the host's words`() {
        setScreen(
            endedState().copy(relaunch = Relaunch(error = "the host refused the launch"))
        )

        composeRule.onNodeWithTag("relaunchError").assertIsDisplayed()
        composeRule.onNodeWithText("the host refused the launch").assertIsDisplayed()
    }

    @Test
    fun `the relaunch button stands disabled while the call runs`() {
        setScreen(endedState().copy(relaunch = Relaunch(running = true)))

        composeRule.onNodeWithTag("relaunchButton").assertIsNotEnabled()
        composeRule.onNodeWithText("Opening…").assertIsDisplayed()
    }

    private fun setScreen(
        state: ConversationState,
        onRespondApproval: (String, ApprovalIntent) -> Unit = { _, _ -> },
        onRelaunch: () -> Unit = {},
    ) {
        composeRule.setContent {
            ConversationScreen(
                state = state,
                onSend = { sent += it },
                onInterrupt = {},
                onRestart = {},
                onRelaunch = onRelaunch,
                onRespondApproval = onRespondApproval,
                onRespondQuestion = { _, _ -> },
                onOpenChanges = {},
                onBack = {},
            )
        }
    }

    /** The conversation of a terminal agent whose terminal ended and left the fleet (R-2.11). */
    private fun endedState() = ConversationState(
        items = listOf(Message("m1", 0L, Role.ASSISTANT, "Run the tests?")),
        agent = null,
        endedTerminal = EndedTerminal("w7", "claude", "opus"),
    )

    private fun chatState() = ConversationState(
        items = listOf(
            Message("m1", 0L, Role.ASSISTANT, "# The plan\n- first step"),
            ApprovalItem(
                id = "ap1",
                at = 0L,
                approval = Approval(
                    agentSessionId = "a1",
                    kind = io.lakio.dorsal.domain.ApprovalKind.SHELL_COMMAND,
                    title = "Run the suite",
                    detail = "npm test",
                    options = listOf(ApprovalOption("o1", "Allow once", ApprovalIntent.ALLOW_ONCE)),
                ),
                answeredWith = null,
            ),
        ),
        agent = agent(AgentKind.CHAT, AgentState.RUNNING),
    )

    private fun terminalState() = ConversationState(
        items = listOf(Message("m1", 0L, Role.ASSISTANT, "Run the tests?")),
        agent = agent(AgentKind.TERMINAL, AgentState.NEEDS_REPLY),
    )

    private fun agent(kind: AgentKind, state: AgentState, updatedAt: Long = 0L) = Agent(
        sessionId = "a1",
        worktreeId = "w1",
        kind = kind,
        agentType = "claude",
        model = null,
        title = "The work",
        state = state,
        updatedAt = updatedAt,
        lastMessage = null,
    )
}
