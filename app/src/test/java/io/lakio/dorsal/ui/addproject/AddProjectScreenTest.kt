package io.lakio.dorsal.ui.addproject

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.lakio.dorsal.domain.Project
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The add-project screen: the two ways in, and the rename and hide the list offers. */
@RunWith(RobolectricTestRunner::class)
class AddProjectScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val cloned = mutableListOf<String>()
    private val added = mutableListOf<String>()
    private val renamed = mutableListOf<Pair<String, String>>()
    private val hidden = mutableListOf<Pair<String, Boolean>>()

    @Test
    fun `the screen clones, adds, renames and hides`() {
        setScreen()

        composeRule.onNodeWithTag("githubUrl").performTextInput("https://github.com/o/r.git")
        composeRule.onNodeWithText("Clone on the host").performClick()
        composeRule.onNodeWithTag("hostFolder").performTextInput("/repos/notes")
        composeRule.onNodeWithText("Add the folder").performClick()
        composeRule.onNodeWithTag("renameField").performTextInput("-x")
        composeRule.onNodeWithText("Rename").performClick()
        composeRule.onNodeWithTag("hideSwitch").performClick()

        assertEquals(listOf("https://github.com/o/r.git"), cloned)
        assertEquals(listOf("/repos/notes"), added)
        assertEquals(listOf("p1" to "-x"), renamed)
        assertEquals(listOf("p1" to true), hidden)
    }

    private fun setScreen() {
        composeRule.setContent {
            AddProjectScreen(
                state = AddProjectsState(
                    projects = listOf(Project("p1", "", null, "main", "#2E7D32", null, false, false)),
                ),
                onClone = { cloned += it },
                onAddFolder = { added += it },
                onRename = { id, name -> renamed += id to name },
                onSetHidden = { id, value -> hidden += id to value },
                onBack = {},
            )
        }
    }
}
