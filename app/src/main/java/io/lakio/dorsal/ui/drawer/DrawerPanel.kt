package io.lakio.dorsal.ui.drawer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.ui.components.EmptyState
import io.lakio.dorsal.ui.components.ErrorState
import io.lakio.dorsal.ui.components.LoadingState
import io.lakio.dorsal.ui.dashboard.projectColor
import java.time.LocalDate

/**
 * The drawer's panel (docs/SPEC.md, screen 4): the agents' conversations grouped by project, then
 * by date, and a search across all projects.
 */
@Composable
fun DrawerPanel(state: DrawerState, onQueryChange: (String) -> Unit, onOpenAgent: (String) -> Unit) {
    // The panel carries the drawer's surface: a bare Column reads the dashboard through its rows
    // (R-2.6, the audit's item 4). It also takes the focus itself: the drawer's opening moves
    // focus into the panel, and without a focusable root the search field takes it and the
    // keyboard covers half the list (R-2.6, the audit's item 4) — the field takes focus on a tap.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .focusable()
            .padding(16.dp),
    ) {
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            label = { Text(text = "Search agents") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.load.error != null) {
            ErrorState(state.load.error)
            return@Column
        }
        if (state.load.loading) {
            LoadingState()
            return@Column
        }
        if (state.groups.isEmpty()) {
            EmptyState(if (state.query.isBlank()) "No conversations yet." else "Nothing matches the search.")
            return@Column
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            state.groups.forEach { group ->
                item(key = group.project.id) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(projectColor(group.project.color), CircleShape),
                        )
                        Text(text = group.project.name, style = MaterialTheme.typography.titleSmall)
                    }
                }
                group.days.forEach { day ->
                    item(key = "${group.project.id}-${day.epochDay}") {
                        Text(
                            text = dayLabel(day.epochDay),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    day.agents.forEach { agent ->
                        item(key = agent.sessionId) {
                            Text(
                                text = agent.title,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenAgent(agent.sessionId) }
                                    .padding(vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The day's label: "Today", "Yesterday", then the ISO date — a phone reading a log. */
private fun dayLabel(epochDay: Long): String {
    val date = LocalDate.ofEpochDay(epochDay)
    val today = LocalDate.now()
    return when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.toString()
    }
}
