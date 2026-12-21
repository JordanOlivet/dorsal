package io.lakio.dorsal.ui.project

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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.ui.components.EmptyState
import io.lakio.dorsal.ui.components.ErrorState
import io.lakio.dorsal.ui.components.LoadingState
import io.lakio.dorsal.ui.components.stateLabel

// The project detail (docs/SPEC.md, screen 5): its agents, its worktrees and branches, the changes
// waiting for review, the recent activity, the group actions and the project's settings.

/** The project detail screen; every intent goes back to the view model that folded the state. */
@Composable
fun ProjectScreen(
    state: ProjectState,
    onTogglePinned: () -> Unit,
    onToggleNotifications: () -> Unit,
    onSetDefaults: (String, String?) -> Unit,
    onSetBaseBranch: (String) -> Unit,
    onInterruptAll: () -> Unit,
    onLaunch: () -> Unit,
    onOpenApprovals: () -> Unit,
    onOpenAgent: (String) -> Unit,
    onOpenChanges: (String) -> Unit,
    onBack: () -> Unit,
) {
    var branchDraft by remember(state.baseBranch) { mutableStateOf(state.baseBranch.orEmpty()) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = state.project?.name ?: "Project") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.load.error != null) {
                ErrorState(state.load.error)
                return@Column
            }
            if (state.load.loading) {
                LoadingState()
                return@Column
            }
            if (state.project == null) {
                // The fleet arrived without this project: it is gone or hidden, not loading.
                EmptyState("This project is no longer in the fleet.")
                return@Column
            }
            // The group actions wrap on a narrow screen: a plain Row crushes the last button to one
            // character per line where the content passes the width (R-2.6, the audit's item 1).
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(onClick = onLaunch) { Text(text = "Launch agents") }
                OutlinedButton(onClick = onInterruptAll, enabled = state.agents.any { it.state == AgentState.RUNNING }) {
                    Text(text = "Interrupt all running")
                }
                OutlinedButton(onClick = onOpenApprovals) { Text(text = "Approvals") }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("projectList"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(16.dp),
            ) {
                item("agents-title") { SectionTitle("Agents") }
                items(state.agents, key = { it.sessionId }) { agent ->
                    Text(
                        text = "${agent.title} • ${agent.kind.name.lowercase()} • ${stateLabel(agent.state)}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenAgent(agent.sessionId) }
                            .padding(vertical = 6.dp),
                    )
                }
                item("worktrees-title") { SectionTitle("Worktrees") }
                items(state.worktrees, key = { it.id }) { worktree ->
                    val pullRequest = worktree.linkedPullRequest
                    Text(
                        text = buildString {
                            append(worktree.branch)
                            if (pullRequest != null) append(" • #${pullRequest.number} ${pullRequest.title}")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (state.changesWaiting.isNotEmpty()) {
                    item("changes-title") { SectionTitle("Changes waiting for review") }
                    items(state.changesWaiting, key = { "changes-${it.id}" }) { worktree ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The branch takes the weight and one line: a long name wraps against the
                            // button and crushes it in a plain Row (R-2.6, the audit's item 10).
                            Text(
                                text = worktree.branch,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Button(onClick = { onOpenChanges(worktree.id) }) { Text(text = "Review changes") }
                        }
                    }
                }
                item("activity-title") { SectionTitle("Recent activity") }
                items(state.activity, key = { "activity-${it.sessionId}" }) { agent ->
                    Text(
                        text = "${agent.title} • ${stateLabel(agent.state)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item("settings-title") { SectionTitle("Settings") }
                item("pinned") {
                    SettingRow(label = "Pinned", control = { Switch(checked = state.pinned, onCheckedChange = { onTogglePinned() }) })
                }
                item("notifications") {
                    SettingRow(
                        label = "Notifications",
                        control = { Switch(checked = state.defaults.notifications, onCheckedChange = { onToggleNotifications() }) },
                    )
                }
                item("default-agent") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(text = "Default agent", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.installed.forEach { installed ->
                                FilterChip(
                                    selected = state.defaults.agentType == installed.type,
                                    onClick = { onSetDefaults(installed.type, null) },
                                    label = { Text(text = installed.type) },
                                )
                            }
                        }
                    }
                }
                item("default-model") {
                    val models = state.installed.firstOrNull { it.type == state.defaults.agentType }?.models.orEmpty()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(text = "Default model", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            models.forEach { model ->
                                FilterChip(
                                    selected = state.defaults.model == model.id,
                                    onClick = { onSetDefaults(state.defaults.agentType.orEmpty(), model.id) },
                                    label = { Text(text = model.label) },
                                )
                            }
                        }
                    }
                }
                item("base-branch") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = branchDraft,
                            onValueChange = { branchDraft = it },
                            label = { Text(text = "Base branch") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { onSetBaseBranch(branchDraft) }) { Text(text = "Save") }
                    }
                }
            }
        }
    }
}

/** A section's title, the way the dashboard's sections read. */
@Composable
private fun SectionTitle(title: String) {
    Text(text = title, style = MaterialTheme.typography.titleMedium)
}

/** A setting: its label on the left, its control on the right. */
@Composable
private fun SettingRow(label: String, control: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        control()
    }
}
