package io.lakio.dorsal.ui.conversation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

    private fun setScreen(
        state: ConversationState,
        onRespondApproval: (String, ApprovalIntent) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            ConversationScreen(
                state = state,
                onSend = { sent += it },
                onInterrupt = {},
                onRestart = {},
                onRespondApproval = onRespondApproval,
                onRespondQuestion = { _, _ -> },
                onOpenChanges = {},
                onBack = {},
            )
        }
    }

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
