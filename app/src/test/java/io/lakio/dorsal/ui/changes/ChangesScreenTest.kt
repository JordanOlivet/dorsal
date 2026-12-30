package io.lakio.dorsal.ui.changes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.ui.components.FleetLoad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The changes screen: the diff it renders and the actions it sends back. */
@RunWith(RobolectricTestRunner::class)
class ChangesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val discarded = mutableListOf<String>()
    private val committed = mutableListOf<String>()

    @Test
    fun `the screen renders the diff and sends the actions`() {
        setScreen()

        composeRule.onNodeWithText("src/A.kt").assertIsDisplayed()
        composeRule.onNodeWithText("old").assertIsDisplayed()
        composeRule.onNodeWithText("new").assertIsDisplayed()

        composeRule.onNodeWithTag("commitMessage").performTextInput("The review's fixes")
        composeRule.onNodeWithText("Commit and push").performClick()

        assertEquals(listOf("The review's fixes"), committed)
    }

    @Test
    fun `Discard asks first and says it drops the whole worktree`() {
        setScreen()

        composeRule.onNodeWithText("Discard").performClick()

        composeRule.onNodeWithText("every uncommitted change of this worktree", substring = true).assertIsDisplayed()
        assertEquals(emptyList<String>(), discarded)

        composeRule.onNodeWithTag("discardConfirm").performClick()

        assertEquals(listOf("w1"), discarded)
        assertTrue(composeRule.onAllNodesWithTag("discardConfirm").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a cancelled Discard drops nothing and keeps the commit message`() {
        setScreen()

        composeRule.onNodeWithTag("commitMessage").performTextInput("The review's fixes")
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.onNodeWithTag("discardCancel").performClick()

        assertEquals(emptyList<String>(), discarded)
        assertTrue(composeRule.onAllNodesWithTag("discardConfirm").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("The review's fixes").assertIsDisplayed()
    }

    @Test
    fun `two identical deleted lines do not collide as keys`() {
        val change = FileChange(
            worktreeId = "w1",
            path = "src/A.kt",
            oldPath = null,
            status = ChangeStatus.MODIFIED,
            additions = 0,
            deletions = 2,
            patch = "@@ -1,2 +0,0 @@\n-dup\n-dup",
        )
        composeRule.setContent {
            ChangesScreen(
                state = ChangesState(files = listOf(change), selected = change),
                onSelect = {},
                onDiscard = {},
                onCommitAndPush = {},
                onMerge = {},
                onBack = {},
            )
        }

        assertEquals(2, composeRule.onAllNodesWithText("dup").fetchSemanticsNodes().size)
    }

    @Test
    fun `the diff's text column does not shift when the line numbers change digit count`() {
        val change = FileChange(
            worktreeId = "w1",
            path = "src/A.kt",
            oldPath = null,
            status = ChangeStatus.MODIFIED,
            additions = 4,
            deletions = 0,
            patch = "@@ -999,4 +999,4 @@\n nine\n ten\n eleven\n twelve",
        )
        composeRule.setContent {
            ChangesScreen(
                state = ChangesState(files = listOf(change), selected = change),
                onSelect = {},
                onDiscard = {},
                onCommitAndPush = {},
                onMerge = {},
                onBack = {},
            )
        }

        val threeDigits = composeRule.onNodeWithText("nine").fetchSemanticsNode().boundsInRoot
        val fourDigits = composeRule.onNodeWithText("ten").fetchSemanticsNode().boundsInRoot
        assertEquals(
            "the text column starts at the same x whether its line number has three digits or four",
            threeDigits.left,
            fourDigits.left,
        )
    }

    @Test
    fun `the loading state stands in before the fleet arrives`() {
        composeRule.setContent {
            ChangesScreen(
                state = ChangesState(files = emptyList(), selected = null, load = FleetLoad(loading = true)),
                onSelect = {},
                onDiscard = {},
                onCommitAndPush = {},
                onMerge = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
        assertTrue(
            "the empty text shows while the fleet is still loading",
            composeRule.onAllNodesWithText("No changes waiting on this worktree.").fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun setScreen() {
        val change = FileChange(
            worktreeId = "w1",
            path = "src/A.kt",
            oldPath = null,
            status = ChangeStatus.MODIFIED,
            additions = 1,
            deletions = 1,
            patch = "@@ -1,2 +1,2 @@\n-old\n+new",
        )
        composeRule.setContent {
            ChangesScreen(
                state = ChangesState(files = listOf(change), selected = change),
                onSelect = {},
                onDiscard = { discarded += "w1" },
                onCommitAndPush = { committed += it },
                onMerge = {},
                onBack = {},
            )
        }
    }
}
