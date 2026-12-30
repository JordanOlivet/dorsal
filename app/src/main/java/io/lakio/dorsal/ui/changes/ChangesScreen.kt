package io.lakio.dorsal.ui.changes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.domain.DiffLine
import io.lakio.dorsal.domain.parseDiff
import io.lakio.dorsal.ui.components.EmptyState
import io.lakio.dorsal.ui.components.ErrorState
import io.lakio.dorsal.ui.components.LoadingState
import io.lakio.dorsal.ui.components.themeTint

// The changes screen (docs/SPEC.md, screen 9): the worktree's changed files, the unified diff of
// the one read — additions and deletions coloured, line numbers on the new side — and the actions
// Orca offers: discard, commit and push, merge the linked pull request.

// The diff's line colours: the mid tone on the light scheme, the brighter one on the dark, so the
// line text keeps its contrast in both (R-1.6, N.5).
private val ADDED_LIGHT = Color(0xFF2E7D32)
private val ADDED_DARK = Color(0xFF81C784)
private val DELETED_LIGHT = Color(0xFFC62828)
private val DELETED_DARK = Color(0xFFE57373)

/** The changes screen; every intent goes back to the view model that folded the state. */
@Composable
fun ChangesScreen(
    state: ChangesState,
    onSelect: (String) -> Unit,
    onDiscard: () -> Unit,
    onCommitAndPush: (String) -> Unit,
    onMerge: () -> Unit,
    onBack: () -> Unit,
) {
    var message by remember { mutableStateOf("") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Changes") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.load.error != null -> ErrorState(state.load.error)
                state.load.loading -> LoadingState()
                state.files.isEmpty() -> EmptyState("No changes waiting on this worktree.")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(16.dp),
                ) {
                    // No key: a file staged and unstaged carries two entries of the same path
                    // (git.status answers one row per staging area), and a reused key crashes the
                    // list. The rows hold no state of their own, so positions carry them (R-2.5).
                    items(state.files) { change ->
                        Text(
                            text = "${change.path} • ${change.status.name.lowercase()} • +${change.additions} -${change.deletions}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(change.path) },
                        )
                    }
                    state.selected?.let { selected ->
                        item("actions") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                // The actions wrap on a narrow screen: a plain Row wraps the labels
                                // inside the buttons, "Merge pull request" to three lines (R-2.6, the audit's item 5).
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    DiscardButton(
                                        onDiscard = {
                                            onDiscard()
                                            message = ""
                                        },
                                    )
                                    Button(
                                        onClick = { onCommitAndPush(message) },
                                        enabled = message.isNotBlank(),
                                    ) { Text(text = "Commit and push") }
                                    Button(onClick = onMerge) { Text(text = "Merge pull request") }
                                }
                                OutlinedTextField(
                                    value = message,
                                    onValueChange = { message = it },
                                    label = { Text(text = "Commit message") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("commitMessage"),
                                )
                            }
                        }
                        item("diff-header") {
                            Text(text = selected.path, style = MaterialTheme.typography.titleSmall)
                        }
                        // The keys are positions, not content: two identical deleted lines carry the
                        // same null number and the same text, and a reused key crashes the list.
                        val hunks = parseDiff(selected.patch)
                        // The number gutter takes the patch's widest number: a column that grows with
                        // the digit count shifts the text column under it (R-2.6, the audit's item 14).
                        val gutterDigits = hunks.flatMap { hunk -> hunk.lines }
                            .mapNotNull { it.newNumber }
                            .maxOfOrNull { it.toString().length } ?: 1
                        hunks.forEachIndexed { hunkIndex, hunk ->
                            item("hunk-$hunkIndex-${hunk.header}") {
                                Text(
                                    text = hunk.header,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            itemsIndexed(hunk.lines, key = { index, _ -> "hunk-$hunkIndex-$index" }) { _, line ->
                                DiffRow(line, gutterDigits)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The discard and the question it asks first: the button sits over one file's diff, and what it
 * drops is the whole worktree's uncommitted work, with no way back. */
@Composable
private fun DiscardButton(onDiscard: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Button(onClick = { asking = true }) { Text(text = "Discard") }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(text = "Discard all changes?") },
            text = {
                Text(
                    text = "This drops every uncommitted change of this worktree, not only the file " +
                        "on screen. It cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        asking = false
                        onDiscard()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("discardConfirm"),
                ) { Text(text = "Discard all") }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }, modifier = Modifier.testTag("discardCancel")) {
                    Text(text = "Cancel")
                }
            },
        )
    }
}

/** One diff line: its new-side number in a fixed gutter, then its text on a tint of its kind.
 * Both read monospaced, so the diff's columns line up (R-2.6, the audit's item 14). */
@Composable
private fun DiffRow(line: DiffLine, gutterDigits: Int) {
    val fontScale = LocalConfiguration.current.fontScale
    val tint = when (line.kind) {
        DiffLine.Kind.ADDED -> themeTint(ADDED_LIGHT, ADDED_DARK)
        DiffLine.Kind.DELETED -> themeTint(DELETED_LIGHT, DELETED_DARK)
        DiffLine.Kind.CONTEXT -> MaterialTheme.colorScheme.onSurface
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = line.newNumber?.toString() ?: "",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            // Eight dp per digit at font scale one clear the monospaced advance with room to
            // spare; the scale keeps the room when a larger system font widens the advance
            // (the review's finding).
            modifier = Modifier
                .width(((gutterDigits * 8 * fontScale) + 8).dp)
                .padding(end = 8.dp),
        )
        Text(
            text = line.text,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = tint,
            modifier = Modifier
                .fillMaxWidth()
                .background(tint.copy(alpha = 0.10f)),
        )
    }
}
