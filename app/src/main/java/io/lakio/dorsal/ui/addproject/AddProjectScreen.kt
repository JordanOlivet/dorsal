package io.lakio.dorsal.ui.addproject

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp

// The add-project screen (docs/SPEC.md, screen 10): a GitHub URL the host clones, or a folder the
// host opens; then rename and hide — Orca's archive — because removing a project is not open to
// mobile clients.

/** The add-project screen; every intent goes back to the view model that folds the state. */
@Composable
fun AddProjectScreen(
    state: AddProjectsState,
    onClone: (String) -> Unit,
    onAddFolder: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onSetHidden: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Add project") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(text = "GitHub URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("githubUrl"),
                )
                Button(onClick = { onClone(url) }, enabled = url.isNotBlank()) {
                    Text(text = "Clone on the host")
                }
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text(text = "Folder on the host") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("hostFolder"),
                )
                Button(onClick = { onAddFolder(folder) }, enabled = folder.isNotBlank()) {
                    Text(text = "Add the folder")
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                items(state.projects, key = { it.id }) { project ->
                    ProjectRow(project = project, onRename = onRename, onSetHidden = onSetHidden)
                }
            }
        }
    }
}

/** One project: its name in a field to rename it, and the hide switch, Orca's archive. */
@Composable
private fun ProjectRow(
    project: io.lakio.dorsal.domain.Project,
    onRename: (String, String) -> Unit,
    onSetHidden: (String, Boolean) -> Unit,
) {
    var name by remember(project.id) { mutableStateOf(project.name) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(text = "Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("renameField"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Button(onClick = { onRename(project.id, name) }, enabled = name.isNotBlank() && name != project.name) {
                Text(text = "Rename")
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = if (project.hidden) "Hidden" else "Shown", style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = !project.hidden,
                    onCheckedChange = { shown -> onSetHidden(project.id, !shown) },
                    modifier = Modifier.testTag("hideSwitch"),
                )
            }
        }
    }
}
