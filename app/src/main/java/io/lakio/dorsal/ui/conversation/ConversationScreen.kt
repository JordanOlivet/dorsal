package io.lakio.dorsal.ui.conversation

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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.DiffItem
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.ui.markdown.MarkdownText

// The conversation screen (docs/SPEC.md, screen 6): the messages as Markdown with highlighted code
// blocks, the tool calls in collapsible cards, the approvals and questions answerable in place, and
// the input bar — send, interrupt — under it. A terminal agent reads the same rendering, with its
// quick replies above the field. The restart is the chat's: a terminal agent whose terminal ended
// is relaunched from the ended line above the transcript (R-2.11).

/** The quick replies a terminal agent in a needs-you state offers (docs/SPEC.md, screen 6). */
private val QUICK_REPLIES = listOf("Yes", "No", "Continue")

/** The conversation screen; every intent goes back to the view model that folded the items. */
@Composable
fun ConversationScreen(
    state: ConversationState,
    onSend: (String) -> Unit,
    onInterrupt: () -> Unit,
    onRestart: () -> Unit,
    onRelaunch: () -> Unit,
    onRespondApproval: (String, io.lakio.dorsal.domain.ApprovalIntent) -> Unit,
    onRespondQuestion: (String, String) -> Unit,
    onOpenChanges: (String) -> Unit,
    onBack: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    Scaffold(
        topBar = {
            TopAppBar(
                // A long agent title reads on one line: without the cap it grew the bar
                // (R-2.6, the audit's item 13).
                title = {
                    Text(
                        text = state.agent?.title ?: "Conversation",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // The restart is the chat's (R-2.11): the launch on an existing worktree opens
                    // a second agent rather than bringing a stopped one back, so a terminal agent
                    // offers no restart — its ended terminal is relaunched from the line below.
                    val agent = state.agent
                    if (agent?.state == AgentState.STOPPED && agent.kind != AgentKind.TERMINAL) {
                        IconButton(onClick = onRestart) {
                            Icon(imageVector = Icons.Filled.Refresh, contentDescription = "Restart the agent")
                        }
                    }
                },
            )
        },
        bottomBar = {
            // The ended terminal's conversation has nothing to send to: the field would fail the
            // write, and the relaunch above is what the screen offers instead (R-2.11).
            if (state.endedTerminal == null) {
                InputBar(
                    agent = state.agent,
                    draft = draft,
                    onDraftChange = { draft = it },
                    onSend = {
                        onSend(draft)
                        draft = ""
                    },
                    onInterrupt = onInterrupt,
                )
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            state.loadError?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("conversationError"),
                )
            }
            state.endedTerminal?.let { ended ->
                // The terminal died on its own and the agent left the fleet: the transcript is
                // frozen, and the screen says so and offers the relaunch (R-2.11).
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        text = "The agent's terminal has ended. The transcript below is frozen.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("terminalEndedNote"),
                    )
                    Button(
                        onClick = onRelaunch,
                        enabled = !state.relaunch.running,
                        modifier = Modifier.padding(top = 8.dp).testTag("relaunchButton"),
                    ) {
                        Text(
                            text = if (state.relaunch.running) "Opening…" else "Open a new agent in this workspace",
                            modifier = Modifier.testTag("relaunchLabel"),
                        )
                    }
                    state.relaunch.error?.let { error ->
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp).testTag("relaunchError"),
                        )
                    }
                }
            }
            if (state.agent?.kind == AgentKind.TERMINAL && needsYou(state.agent)) {
                QuickReplies(onPick = onSend)
            }
            state.agent?.takeIf { it.kind == AgentKind.TERMINAL }?.let { agent ->
                // The transcript's missing clock, said once above the list (R-2.9): the entries
                // carry no hour of their own, and the agent's last change is the only one the host
                // has. The line stays fixed: what a transcript cannot date does not scroll away.
                Text(
                    text = "Read from the agent's files, which carry no timestamps. Last change ${timeSince(agent.updatedAt)}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("transcriptNote"),
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(16.dp),
            ) {
                items(state.items, key = { it.id }) { item ->
                    ItemCard(item = item, onRespondApproval = onRespondApproval, onRespondQuestion = onRespondQuestion, onOpenChanges = onOpenChanges)
                }
                if (state.agent?.state == AgentState.RUNNING) {
                    item("working") {
                        Text(text = "Working…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun needsYou(agent: Agent?): Boolean =
    agent?.state == AgentState.NEEDS_APPROVAL || agent?.state == AgentState.NEEDS_REPLY

/** The terminal's quick replies: one tap answers, the free field below still types. */
@Composable
private fun QuickReplies(onPick: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QUICK_REPLIES.forEach { reply ->
            FilledTonalButton(onClick = { onPick(reply) }) {
                Text(text = reply)
            }
        }
    }
}

/** One conversation item, in its own card: a message, a tool call, a diff, an approval, a question. */
@Composable
private fun ItemCard(
    item: ConversationItem,
    onRespondApproval: (String, io.lakio.dorsal.domain.ApprovalIntent) -> Unit,
    onRespondQuestion: (String, String) -> Unit,
    onOpenChanges: (String) -> Unit,
) {
    when (item) {
        is Message -> MessageCard(item)
        is ToolCall -> ToolCallCard(item)
        is DiffItem -> DiffCard(item, onOpenChanges = onOpenChanges)
        is ApprovalItem -> ApprovalCard(item, onRespondApproval = onRespondApproval)
        is QuestionItem -> QuestionCard(item, onRespondQuestion = onRespondQuestion)
    }
}

/** A message: the user's in plain text, the agent's as Markdown. */
@Composable
private fun MessageCard(message: Message) {
    if (message.role == Role.USER) {
        Text(
            text = message.text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().padding(end = 32.dp),
        )
    } else {
        MarkdownText(text = message.text, modifier = Modifier.fillMaxWidth())
    }
}

/** A tool call and its output, collapsed until the reader opens it. */
@Composable
private fun ToolCallCard(toolCall: ToolCall) {
    var expanded by remember(toolCall.id) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "${toolCall.name} • ${toolCall.status.name.lowercase()}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            )
            Text(
                text = toolCall.input,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            toolCall.output?.let { output ->
                if (expanded) {
                    // The whole output once the card stands open: the six-line cap left no way to
                    // read the rest (R-2.6, the audit's item 12).
                    Text(text = output, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** A diff the agent produced: its path and status, tapping opens the worktree's changes. */
@Composable
private fun DiffCard(diff: DiffItem, onOpenChanges: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable { onOpenChanges(diff.change.worktreeId) }) {
        Text(
            text = "${diff.change.path} • ${diff.change.status.name.lowercase()}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
    }
}

/** An approval: its ask, its options as buttons, or the answer once given. */
@Composable
private fun ApprovalCard(
    item: ApprovalItem,
    onRespondApproval: (String, io.lakio.dorsal.domain.ApprovalIntent) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = item.approval.title, style = MaterialTheme.typography.titleSmall)
            item.approval.detail?.let { detail ->
                Text(text = detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val answered = item.answeredWith
            if (answered == null) {
                // The options wrap on a narrow screen: a plain Row crushes the last option where
                // the labels pass the width (R-2.6, the audit's item 7).
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.approval.options.forEach { option ->
                        FilledTonalButton(onClick = { onRespondApproval(item.id, option.intent) }) {
                            Text(text = option.label)
                        }
                    }
                }
            } else {
                Text(text = "Answered: ${answered.name.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A question: its options as buttons, or the answer once given. */
@Composable
private fun QuestionCard(
    item: QuestionItem,
    onRespondQuestion: (String, String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = item.question, style = MaterialTheme.typography.titleSmall)
            val answered = item.answeredWith
            if (answered == null) {
                // The options wrap on a narrow screen: a plain Row crushes the last option where
                // the labels pass the width (R-2.6, the audit's item 7).
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.options.forEach { option ->
                        FilledTonalButton(onClick = { onRespondQuestion(item.id, option) }) {
                            Text(text = option)
                        }
                    }
                }
            } else {
                Text(text = "Answered: $answered", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The input bar: the field, send, and interrupt while the agent works. */
@Composable
private fun InputBar(
    agent: Agent?,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onInterrupt: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            label = { Text(text = "Message") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("conversationInput"),
        )
        IconButton(onClick = onSend) {
            Icon(imageVector = Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
        if (agent?.state == AgentState.RUNNING) {
            IconButton(onClick = onInterrupt) {
                Icon(imageVector = Icons.Filled.Close, contentDescription = "Interrupt the agent")
            }
        }
    }
}

/** "Time since the last change", at the composition's clock — the dashboard's wording, copied
 * rather than shared: the rule of three does not factor at the second occurrence (R-2.9). */
private fun timeSince(thenMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val minutes = ((nowMs - thenMs) / 60_000L).coerceAtLeast(0L)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes} m ago"
        minutes < 1_440 -> "${minutes / 60} h ago"
        else -> "${minutes / 1_440} d ago"
    }
}
