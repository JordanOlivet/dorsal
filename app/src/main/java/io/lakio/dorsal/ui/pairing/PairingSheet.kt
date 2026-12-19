package io.lakio.dorsal.ui.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.data.PairOutcome

/**
 * The pairing sheet (docs/SPEC.md, screens 1 and 11): scan the QR code Orca shows, or paste its
 * link. [onPair] runs the flow — the sheet shows the outcome's reason when the link will not
 * parse — and [onPaired] closes it once the instance stands saved.
 */
@Composable
fun PairingSheet(
    onPair: (String) -> PairOutcome,
    onPaired: () -> Unit,
    onDismiss: () -> Unit,
) {
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            // The device run (R-1.6): an empty field read as "not a pairing offer", which says
            // nothing about what to do; the scan above is the other half of the sheet.
            error = "the link is empty; scan the QR above or paste the pairing link"
            return
        }
        val outcome = onPair(trimmed)
        when (outcome) {
            is PairOutcome.Paired -> onPaired()
            is PairOutcome.NotPaired -> error = outcome.reason
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Pair with Orca") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QrScan(onCode = ::submit, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it; error = null },
                    label = { Text(text = "Pairing link") },
                    placeholder = { Text(text = "orca://pair?code=…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("pairingLink"),
                )
                error?.let { reason ->
                    Text(
                        text = reason,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("pairingError"),
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { submit(link) }, modifier = Modifier.testTag("pairingSubmit")) {
                Text(text = "Pair")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = "Cancel") }
        },
    )
}
