package io.lakio.dorsal.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import io.lakio.dorsal.domain.FleetCounters
import io.lakio.dorsal.ui.components.EmptyState
import io.lakio.dorsal.ui.components.ErrorState
import io.lakio.dorsal.ui.components.LoadingState
import io.lakio.dorsal.ui.components.stateLabel
import io.lakio.dorsal.ui.components.themeTint
import io.lakio.dorsal.ui.drawer.DrawerPanel
import io.lakio.dorsal.ui.drawer.DrawerState
import kotlinx.coroutines.launch

// The dashboard (docs/SPEC.md, screen 2): the global counters on top, the filters, then every agent
// of every project in collapsible sections. A state is never told by colour alone: every badge
// carries its label. The drawer of the conversations (screen 4) rides the same screen.

private val RUNNING_GROUP = setOf(AgentState.RUNNING)
private val NEEDS_YOU_GROUP = setOf(AgentState.NEEDS_APPROVAL, AgentState.NEEDS_REPLY)
private val DONE_GROUP = setOf(AgentState.DONE)
private val ERROR_GROUP = setOf(AgentState.ERROR)

/** The dashboard screen; the project selector rides its own sheet and the conversations their
 * drawer, both opened from the top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: DashboardState,
    drawer: DrawerState,
    onQueryChange: (String) -> Unit,
    onToggleStateGroup: (Set<AgentState>) -> Unit,
    onSetProject: (String?) -> Unit,
    onOpenApprovals: () -> Unit,
    onOpenProject: (String) -> Unit,
    onOpenAgent: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var showSelector by remember { mutableStateOf(false) }
    val collapsed = remember { mutableStateOf(emptySet<String>()) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DrawerPanel(state = drawer, onQueryChange = onQueryChange, onOpenAgent = onOpenAgent)
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(text = "Dorsal") },
                    actions = {
                        ConnectionIndicator(state.connection)
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(imageVector = Icons.Filled.Search, contentDescription = "Open the conversations")
                        }
                        IconButton(onClick = onOpenApprovals) {
                            Icon(imageVector = Icons.Filled.Check, contentDescription = "Approvals")
                        }
                        IconButton(onClick = { showSelector = true }) {
                            Icon(imageVector = Icons.AutoMirrored.Filled.List, contentDescription = "Choose the project")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(imageVector = Icons.Filled.Settings, contentDescription = "Settings")
                        }
                    },
                )
            },
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                CounterRow(state.counters)
                FilterRow(state.filter.states, onToggleStateGroup)
                when {
                    state.load.error != null -> ErrorState(state.load.error)
                    state.load.loading -> LoadingState()
                    state.sections.isEmpty() -> {
                        // An empty fleet is not a filter's doing: the texts say which it is (N.6).
                        val filtered = state.filter.states.isNotEmpty() || state.filter.projectId != null
                        EmptyState(if (filtered) "No agents match the filter." else "No projects yet.")
                    }
                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        state.sections.forEach { section ->
                            val expanded = section.project.id !in collapsed.value
                            item(key = section.project.id) {
                                SectionHeader(
                                    project = section.project,
                                    expanded = expanded,
                                    onOpen = { onOpenProject(section.project.id) },
                                    onToggle = {
                                        collapsed.value = if (expanded) {
                                            collapsed.value + section.project.id
                                        } else {
                                            collapsed.value - section.project.id
                                        }
                                    },
                                )
                            }
                            if (expanded) {
                                items(section.agents, key = { it.sessionId }) { agent ->
                                    AgentRow(agent = agent, onClick = { onOpenAgent(agent.sessionId) })
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showSelector) {
            ModalBottomSheet(onDismissRequest = { showSelector = false }) {
                ProjectSelectorSheet(
                    state = state,
                    onSelectProject = { projectId ->
                        onSetProject(projectId)
                        showSelector = false
                    },
                )
            }
        }
    }
}

/** The four counters of the whole fleet, in the SPEC's order (docs/SPEC.md, screen 2). The row
 * wraps on a narrower phone than the audit's 411 dp (R-2.6, the audit's item 6). */
@Composable
private fun CounterRow(counters: FleetCounters) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = "${counters.running} running", style = MaterialTheme.typography.labelLarge)
        Text(text = "${counters.needsYou} needs you", style = MaterialTheme.typography.labelLarge)
        Text(text = "${counters.done} done", style = MaterialTheme.typography.labelLarge)
        Text(text = "${counters.error} error", style = MaterialTheme.typography.labelLarge)
    }
}

/** The state filters: one chip per counter, "needs you" carrying the two states that need a person.
 * The row wraps on a narrower phone than the audit's 411 dp (R-2.6, the audit's item 6). */
@Composable
private fun FilterRow(states: Set<AgentState>, onToggleStateGroup: (Set<AgentState>) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilterChip(
            selected = states.containsAll(RUNNING_GROUP),
            onClick = { onToggleStateGroup(RUNNING_GROUP) },
            label = { Text(text = "Running") },
        )
        FilterChip(
            selected = states.containsAll(NEEDS_YOU_GROUP),
            onClick = { onToggleStateGroup(NEEDS_YOU_GROUP) },
            label = { Text(text = "Needs you") },
        )
        FilterChip(
            selected = states.containsAll(DONE_GROUP),
            onClick = { onToggleStateGroup(DONE_GROUP) },
            label = { Text(text = "Done") },
        )
        FilterChip(
            selected = states.containsAll(ERROR_GROUP),
            onClick = { onToggleStateGroup(ERROR_GROUP) },
            label = { Text(text = "Error") },
        )
    }
}

/** A project's collapsible section: its colour, its name opening the detail, and the chevron folding it. */
@Composable
private fun SectionHeader(
    project: io.lakio.dorsal.domain.Project,
    expanded: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProjectDot(project.color)
        Text(text = project.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        // The fold control is the platform's IconButton: the audit's text glyph with 4 dp of
        // padding was a touch target under the 48 dp minimum (R-2.6, the audit's item 11).
        IconButton(onClick = onToggle) {
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse the section" else "Expand the section",
            )
        }
    }
}

/** One agent's row: its title and state, then its kind, branch and age, then its last message. */
@Composable
private fun AgentRow(agent: Agent, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = agent.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StateBadge(agent.state)
        }
        Text(
            text = "${agent.kind.name.lowercase()} • ${agent.agentType} • ${timeSince(agent.updatedAt)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        agent.lastMessage?.let { last ->
            Text(
                text = last,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The project's badge colour, the one Orca reports and the notifications will reuse (ADR-004). */
@Composable
private fun ProjectDot(colorHex: String) {
    Box(
        modifier = Modifier
            .size(12.dp)
            .background(projectColor(colorHex), CircleShape),
    )
}

/** The state badge: the label first, the colour only beside it (docs/SPEC.md "Accessibility"). */
@Composable
private fun StateBadge(state: AgentState) {
    val tint = stateTint(state)
    Text(
        text = stateLabel(state),
        style = MaterialTheme.typography.labelSmall,
        color = tint,
        modifier = Modifier
            .background(tint.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

// The state's colour beside its label: the mid tone on the light scheme, the brighter one on the
// dark (docs/SPEC.md "Accessibility", R-1.6 N.5 — a mid tone on a dark surface falls under the
// contrast the light surface gives the same colour).
@Composable
private fun stateTint(state: AgentState): Color = when (state) {
    AgentState.PENDING -> themeTint(Color(0xFF757575), Color(0xFFBDBDBD))
    AgentState.RUNNING -> themeTint(Color(0xFF1565C0), Color(0xFF64B5F6))
    AgentState.NEEDS_APPROVAL -> themeTint(Color(0xFFE65100), Color(0xFFFFB74D))
    AgentState.NEEDS_REPLY -> themeTint(Color(0xFF00838F), Color(0xFF4DD0E1))
    AgentState.DONE -> themeTint(Color(0xFF2E7D32), Color(0xFF81C784))
    AgentState.ERROR -> themeTint(Color(0xFFC62828), Color(0xFFE57373))
    AgentState.STOPPED -> themeTint(Color(0xFF616161), Color(0xFF9E9E9E))
}

/** The connection indicator (E.10): a coloured dot and the state's word in the top bar — a state
 * is never told by colour alone, as every badge of the screen. */
@Composable
private fun ConnectionIndicator(connection: Connection) {
    val tint = when (connection.state) {
        ConnectionState.CONNECTED -> MaterialTheme.colorScheme.primary
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> MaterialTheme.colorScheme.tertiary
        ConnectionState.FAILED -> MaterialTheme.colorScheme.error
    }
    val label = when (connection.state) {
        ConnectionState.CONNECTED -> "Connected"
        ConnectionState.CONNECTING -> "Connecting"
        ConnectionState.RECONNECTING -> "Reconnecting"
        ConnectionState.FAILED -> "Disconnected"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(end = 8.dp).testTag("connectionIndicator"),
    ) {
        Box(modifier = Modifier.size(8.dp).background(tint, CircleShape))
        Text(text = label, style = MaterialTheme.typography.labelSmall)
    }
}

/** The dashboard's "time since the last change", at the composition's clock. */
private fun timeSince(thenMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val minutes = ((nowMs - thenMs) / 60_000L).coerceAtLeast(0L)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes} m ago"
        minutes < 1_440 -> "${minutes / 60} h ago"
        else -> "${minutes / 1_440} d ago"
    }
}
