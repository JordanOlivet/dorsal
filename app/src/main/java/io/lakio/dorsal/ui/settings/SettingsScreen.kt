package io.lakio.dorsal.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.data.AppSettings
import io.lakio.dorsal.data.ThemeModeSetting

// The settings screen (docs/SPEC.md, screen 11): the instances, the source, the notifications and
// the theme. The paired instance and the background connection wait for the network client (R-1.5)
// and the notifications for R-1.6; what is here works against the demo today.

/** The settings screen; every intent goes back to the view model that holds the settings. */
@Composable
fun SettingsScreen(
    state: AppSettings,
    onSetThemeMode: (ThemeModeSetting) -> Unit,
    onOpenAddProject: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Settings") },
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Section(title = "Theme") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeModeSetting.entries.forEach { mode ->
                        FilterChip(
                            selected = state.themeMode == mode,
                            onClick = { onSetThemeMode(mode) },
                            label = { Text(text = mode.label()) },
                        )
                    }
                }
            }
            Section(title = "Source") {
                Text(text = "Demo mode", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "A paired Orca host comes with the network client; until then the demo fleet is the source.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section(title = "Instances") {
                Text(
                    text = "No paired instance yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Pairing arrives with the network client (R-1.5).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section(title = "Projects") {
                Button(onClick = onOpenAddProject) {
                    Text(text = "Add project")
                }
            }
            Section(title = "About") {
                Text(
                    text = "Dorsal supervises an Orca fleet from a phone: the agents, their conversations, their approvals and their changes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A settings section: its title, then its content. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

private fun ThemeModeSetting.label(): String = when (this) {
    ThemeModeSetting.SYSTEM -> "System"
    ThemeModeSetting.LIGHT -> "Light"
    ThemeModeSetting.DARK -> "Dark"
}
