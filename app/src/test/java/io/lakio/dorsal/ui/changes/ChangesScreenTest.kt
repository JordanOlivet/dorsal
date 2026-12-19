package io.lakio.dorsal.ui.changes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.FileChange
import org.junit.Assert.assertEquals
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
        composeRule.onNodeWithText("Discard").performClick()

        assertEquals(listOf("The review's fixes"), committed)
        assertEquals(listOf("w1"), discarded)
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
