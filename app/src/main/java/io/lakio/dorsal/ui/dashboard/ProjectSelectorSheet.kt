package io.lakio.dorsal.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The project selector (docs/SPEC.md, screen 3): "All projects" first, then the pinned projects,
 * then the others, each with its counters — the sheet a top bar opens on every screen.
 */
@Composable
fun ProjectSelectorSheet(state: DashboardState, onSelectProject: (String?) -> Unit) {
    // The fleet's projects pass the sheet's height on a real device and clipped in the bare
    // column (R-2.6, the audit's item 9): the column scrolls.
    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(
            text = "Projects",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        SelectorRow(
            name = "All projects",
            colorHex = null,
            counters = state.counters,
            selected = state.filter.projectId == null,
            onClick = { onSelectProject(null) },
        )
        state.projectRows.forEach { row ->
            SelectorRow(
                name = row.project.name,
                colorHex = row.project.color,
                counters = row.counters,
                selected = state.filter.projectId == row.project.id,
                onClick = { onSelectProject(row.project.id) },
            )
        }
    }
}

@Composable
private fun SelectorRow(
    name: String,
    colorHex: String?,
    counters: io.lakio.dorsal.domain.FleetCounters,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (colorHex != null) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(projectColor(colorHex), CircleShape),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = name, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = "${counters.running} running • ${counters.needsYou} needs you",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) {
            Icon(imageVector = Icons.Filled.Check, contentDescription = "selected")
        }
    }
}
