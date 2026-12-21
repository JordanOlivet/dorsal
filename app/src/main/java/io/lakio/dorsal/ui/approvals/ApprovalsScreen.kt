package io.lakio.dorsal.ui.approvals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.ui.components.EmptyState
import io.lakio.dorsal.ui.components.ErrorState
import io.lakio.dorsal.ui.components.LoadingState
import io.lakio.dorsal.ui.components.stateLabel

// The approvals screen (docs/SPEC.md, screen 7): every pending approval and every agent that needs
// input, across projects, newest first, each answerable in place; a terminal agent answers with its
// quick replies until its conversation is opened.

/** The quick replies a terminal agent in a needs-you state offers (docs/SPEC.md, screen 6). */
private val QUICK_REPLIES = listOf("Yes", "No", "Continue")

/** The approvals screen; the answers go back to the view model that folded the entries. */
@Composable
fun ApprovalsScreen(
    state: ApprovalsState,
    onRespondApproval: (String, String, ApprovalIntent) -> Unit,
    onRespondQuestion: (String, String, String) -> Unit,
    onSend: (String, String) -> Unit,
    onOpenAgent: (String) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Approvals") },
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
                state.entries.isEmpty() -> EmptyState("Nothing needs you.")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(16.dp),
                ) {
                    // A conversation that could not be read is said, not shown as an agent with
                    // nothing pending: the view model cannot log, so the screen carries it (E.6).
                    state.readError?.let { error ->
                        item(key = "readError") {
                            Text(
                                text = error,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("approvalsReadError"),
                            )
                        }
                    }
                    items(state.entries, key = { it.agent.sessionId }) { entry ->
                        EntryCard(
                            entry = entry,
                            onRespondApproval = onRespondApproval,
                            onRespondQuestion = onRespondQuestion,
                            onSend = onSend,
                            onOpenAgent = onOpenAgent,
                        )
                    }
                }
            }
        }
    }
}

/** One needing-you agent: its project and title, what waits, and the ways to answer it. */
@Composable
private fun EntryCard(
    entry: ApprovalEntry,
    onRespondApproval: (String, String, ApprovalIntent) -> Unit,
    onRespondQuestion: (String, String, String) -> Unit,
    onSend: (String, String) -> Unit,
    onOpenAgent: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "${entry.project?.name ?: "Unknown project"} • ${entry.agent.title}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth().clickable { onOpenAgent(entry.agent.sessionId) },
            )
            Text(
                text = stateLabel(entry.agent.state),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // The options wrap on a narrow screen: a plain Row crushes the last option to one
            // character per line where the labels pass the width (R-2.6, the audit's item 7).
            entry.pendingApprovals.forEach { item ->
                Text(text = item.approval.title, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.approval.options.forEach { option ->
                        FilledTonalButton(onClick = { onRespondApproval(entry.agent.sessionId, item.id, option.intent) }) {
                            Text(text = option.label)
                        }
                    }
                }
            }
            entry.pendingQuestions.forEach { item ->
                Text(text = item.question, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.options.forEach { option ->
                        FilledTonalButton(onClick = { onRespondQuestion(entry.agent.sessionId, item.id, option) }) {
                            Text(text = option)
                        }
                    }
                }
            }
            val terminalWaiting = entry.agent.kind == AgentKind.TERMINAL &&
                entry.pendingApprovals.isEmpty() && entry.pendingQuestions.isEmpty()
            if (terminalWaiting) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QUICK_REPLIES.forEach { reply ->
                        FilledTonalButton(onClick = { onSend(entry.agent.sessionId, reply) }) {
                            Text(text = reply)
                        }
                    }
                }
            }
        }
    }
}

