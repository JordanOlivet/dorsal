package io.lakio.dorsal.ui.settings

import android.app.NotificationManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.Instance

// The settings screen (docs/SPEC.md, screen 11): the theme, the source the fleet comes from, the
// notifications, the saved instances and the projects. The pairing sheet opens from here and from
// the welcome (E.10).

/** The settings screen; every intent goes back to the view model that holds the settings. */
@Composable
fun SettingsScreen(
    state: SettingsScreenState,
    onSetThemeMode: (ThemeModeSetting) -> Unit,
    onSetSource: (String?) -> Unit,
    onSetProjectNotifications: (String, Boolean) -> Unit,
    onSetBackgroundConnection: (Boolean) -> Unit,
    onRequestNotifications: () -> Unit,
    onAddInstance: () -> Unit,
    onRenameInstance: (String, String) -> Unit,
    onEditEndpoint: (String, String) -> String?,
    onRemoveInstance: (String) -> Unit,
    onOpenAddProject: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    // Read live at composition: the notifier re-reads it per event, so a grant takes effect at once;
    // only this line lags, until the next recomposition.
    val notificationsEnabled = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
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
                            selected = state.settings.themeMode == mode,
                            onClick = { onSetThemeMode(mode) },
                            label = { Text(text = mode.label()) },
                        )
                    }
                }
            }
            Section(title = "Source") {
                // The chips wrap with a second or third instance: a plain Row overflows where the
                // instance names pass the width (R-2.6, the audit's item 8).
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = state.settings.activeSource == null,
                        onClick = { onSetSource(null) },
                        label = { Text(text = "Demo") },
                        modifier = Modifier.testTag("sourceDemo"),
                    )
                    state.instances.forEach { instance ->
                        FilterChip(
                            selected = state.settings.activeSource == instance.id,
                            onClick = { onSetSource(instance.id) },
                            label = { Text(text = instance.name) },
                            modifier = Modifier.testTag("source-${instance.id}"),
                        )
                    }
                }
            }
            Section(title = "Notifications") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(
                        checked = state.settings.backgroundConnection,
                        onCheckedChange = onSetBackgroundConnection,
                        modifier = Modifier.testTag("backgroundConnection"),
                    )
                    Column {
                        Text(text = "Keep the connection in background", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Dorsal watches the agents while the app is in the background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (!notificationsEnabled) {
                    Text(
                        text = "Notifications are off for Dorsal; agent changes will not reach the shade.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Button(
                            onClick = onRequestNotifications,
                            modifier = Modifier.testTag("grantNotifications"),
                        ) {
                            Text(text = "Grant")
                        }
                    }
                }
                state.projects.forEach { project ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = project.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = state.settings.projectDefaults[project.id]?.notifications ?: true,
                            onCheckedChange = { enabled -> onSetProjectNotifications(project.id, enabled) },
                            modifier = Modifier.testTag("notifications-${project.id}"),
                        )
                    }
                }
            }
            Section(title = "Instances") {
                Button(onClick = onAddInstance, modifier = Modifier.testTag("addInstance")) {
                    Text(text = "Pair with Orca")
                }
                if (state.instances.isEmpty()) {
                    Text(
                        text = "No paired instance yet.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                state.instances.forEach { instance ->
                    // The rows remember their field state: keyed on the instance id, a saved edit
                    // moving the instance in the list (InstanceStore.upsert) carries the state with
                    // it instead of leaving it on the slot the row moved out of.
                    key(instance.id) {
                        InstanceRow(
                            instance = instance,
                            active = state.settings.activeSource == instance.id,
                            onUse = { onSetSource(instance.id) },
                            onRename = { name -> onRenameInstance(instance.id, name) },
                            onEditEndpoint = { endpoint -> onEditEndpoint(instance.id, endpoint) },
                            onRemove = { onRemoveInstance(instance.id) },
                        )
                    }
                }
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

/** One saved instance: its name and endpoint, with the use, rename, endpoint edit and remove actions. */
@Composable
private fun InstanceRow(
    instance: Instance,
    active: Boolean,
    onUse: () -> Unit,
    onRename: (String) -> Unit,
    onEditEndpoint: (String) -> String?,
    onRemove: () -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(instance.name) }
    var editingEndpoint by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf(instance.endpoint) }
    var endpointError by remember { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("instance-${instance.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = instance.name + if (active) " (active)" else "",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = instance.endpoint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (renaming) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(text = "Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("renameField"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onRename(name); renaming = false }) {
                    Text(text = "Save")
                }
                TextButton(onClick = { renaming = false; name = instance.name }) {
                    Text(text = "Cancel")
                }
            }
        } else if (editingEndpoint) {
            // The pinned host key stands with the address (docs/PROTOCOL.md): the edit moves the
            // route, never the key, and a refusal under the field is the view model's reason.
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it; endpointError = null },
                label = { Text(text = "Endpoint") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("endpointField"),
            )
            endpointError?.let { reason ->
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("endpointError"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val reason = onEditEndpoint(endpoint)
                    if (reason == null) {
                        // The view model stores the trimmed address: the field shows what stands.
                        endpoint = endpoint.trim()
                        editingEndpoint = false
                    } else {
                        endpointError = reason
                    }
                }) {
                    Text(text = "Save")
                }
                TextButton(onClick = { editingEndpoint = false; endpoint = instance.endpoint; endpointError = null }) {
                    Text(text = "Cancel")
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!active) {
                    TextButton(onClick = onUse, modifier = Modifier.testTag("useInstance")) {
                        Text(text = "Use")
                    }
                }
                TextButton(onClick = { renaming = true }, modifier = Modifier.testTag("renameInstance")) {
                    Text(text = "Rename")
                }
                TextButton(onClick = { editingEndpoint = true }, modifier = Modifier.testTag("editEndpoint")) {
                    Text(text = "Edit endpoint")
                }
                TextButton(onClick = onRemove, modifier = Modifier.testTag("removeInstance")) {
                    Text(text = "Remove")
                }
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
