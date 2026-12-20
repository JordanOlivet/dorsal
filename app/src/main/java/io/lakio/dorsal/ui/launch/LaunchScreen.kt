package io.lakio.dorsal.ui.launch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.ui.components.ErrorState
import io.lakio.dorsal.ui.components.LoadingState

// The new agent screen (docs/SPEC.md, screen 8): the project — preselected from where the launch was
// asked for —, the base branch, the agent and its model, the surface, the prompt; one agent, the
// same prompt on N agents in one project, or one agent per selected project.

/** The counts the launch can fan out to, as chips: no stepper to misread on a phone. */
private val COUNTS = listOf(1, 2, 3, 4)

/** The new agent screen; every choice goes back to the view model that folds it. */
@Composable
fun LaunchScreen(
    state: LaunchState,
    onToggleProject: (String) -> Unit,
    onSetAgentType: (String) -> Unit,
    onSetModel: (String?) -> Unit,
    onSetKind: (AgentKind) -> Unit,
    onSetPrompt: (String) -> Unit,
    onSetCount: (Int) -> Unit,
    onLaunch: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "New agent") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.load.error != null) {
                ErrorState(state.load.error)
                return@Column
            }
            if (state.load.loading) {
                LoadingState()
                return@Column
            }
            Text(text = "Projects", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.projects.forEach { project ->
                    FilterChip(
                        selected = project.id in state.selectedProjectIds,
                        onClick = { onToggleProject(project.id) },
                        label = { Text(text = project.name) },
                    )
                }
            }
            Text(
                text = "Base branch: ${state.baseBranch ?: "—"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = "Agent", style = MaterialTheme.typography.titleMedium)
            if (state.installed.isEmpty()) {
                // The instance reports no agent type yet — loading or none: the launch runs on the
                // host's default either way (R-1.5, E.7d).
                Text(
                    text = "No agent types reported yet; the launch runs on the host's default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.installed.forEach { installed ->
                        FilterChip(
                            selected = state.agentType == installed.type,
                            onClick = { onSetAgentType(installed.type) },
                            label = { Text(text = installed.type) },
                        )
                    }
                }
            }
            val models = state.installed.firstOrNull { it.type == state.agentType }?.models.orEmpty()
            if (state.agentType != null && models.isEmpty()) {
                // The host lists no model for the agent chosen: the launch runs on its default.
                // Dorsal offers no free entry (the user's word, R-2.3).
                Text(
                    text = "The host lists no model for it; the launch runs on its default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                models.forEach { model ->
                    FilterChip(
                        selected = state.model == model.id,
                        onClick = { onSetModel(model.id) },
                        label = { Text(text = model.label) },
                    )
                }
            }
            Text(text = "Surface", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.kind == AgentKind.CHAT,
                    onClick = { onSetKind(AgentKind.CHAT) },
                    label = { Text(text = "Chat") },
                )
                FilterChip(
                    selected = state.kind == AgentKind.TERMINAL,
                    onClick = { onSetKind(AgentKind.TERMINAL) },
                    label = { Text(text = "Terminal") },
                )
            }
            Text(text = "Agents", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                COUNTS.forEach { count ->
                    FilterChip(
                        selected = state.count == count,
                        onClick = { onSetCount(count) },
                        label = { Text(text = count.toString()) },
                    )
                }
            }
            OutlinedTextField(
                value = state.prompt,
                onValueChange = onSetPrompt,
                label = { Text(text = "Prompt") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("launchPrompt"),
            )
            Button(
                onClick = onLaunch,
                enabled = state.prompt.isNotBlank() && state.agentType != null && state.selectedProjectIds.isNotEmpty(),
            ) {
                Text(text = "Launch")
            }
        }
    }
}
