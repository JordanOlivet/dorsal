package io.lakio.dorsal.ui.pairing

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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

    fun submit(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            // The device run (R-1.6): an empty field read as "not a pairing offer", which says
            // nothing about what to do; the scan above is the other half of the sheet.
            error = "the link is empty; scan the QR above or paste the pairing link"
            return false
        }
        val outcome = onPair(trimmed)
        return when (outcome) {
            is PairOutcome.Paired -> {
                Log.i(TAG, "the link paired; the sheet closes")
                onPaired()
                true
            }
            is PairOutcome.NotPaired -> {
                Log.i(TAG, "the link did not pair: ${outcome.reason}")
                error = outcome.reason
                false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Pair with Orca") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The camera view takes what the dialog leaves beside the field and the error:
                // an unbounded one ate the whole column (R-1.6 device run), and a fixed height
                // left no room for the rest — the title clipped and the field overlapped
                // (R-2.6, the audit's item 3). The weight lets the preview absorb the slack, so
                // the field, the error and the buttons keep their space whatever the screen gives;
                // the device run of 2026-12-21 settled it against a fill = false cap, which left
                // the preview surface overlapping the title and the field.
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    QrScan(onCode = ::submit, modifier = Modifier.fillMaxSize())
                }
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

private const val TAG = "PairingSheet"
