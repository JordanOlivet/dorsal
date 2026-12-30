package io.lakio.dorsal.ui.pairing

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import io.lakio.dorsal.domain.Instance

/**
 * The question a pairing link asks when it comes from outside the app. The user did not scan or
 * paste it here, and any web page can open one: pairing unasked would send the next messages to a
 * host of the page's choosing. [instance] is what the link would pair, and [replacedName] the saved
 * instance it would overwrite, if any: the link chooses its own identifier.
 */
@Composable
fun PairingLinkDialog(
    instance: Instance,
    replacedName: String?,
    onPair: () -> PairOutcome,
    onPaired: () -> Unit,
    onDismiss: () -> Unit,
) {
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Pair with this host?") },
        text = {
            // The warning stands above the address: the link chooses the address, and a long one
            // must not push the warning out of sight.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "A link opened Dorsal. If you pair, Dorsal switches to this host and your " +
                        "messages go to it. Pair only if you opened this link yourself, from your own Orca.",
                )
                Text(text = instance.name, style = MaterialTheme.typography.titleMedium)
                Text(text = instance.endpoint, style = MaterialTheme.typography.bodySmall)
                replacedName?.let { name ->
                    Text(text = "It replaces the saved instance \"$name\".")
                }
                error?.let { reason ->
                    Text(
                        text = reason,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("pairingLinkError"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (val outcome = onPair()) {
                        is PairOutcome.Paired -> {
                            Log.i(TAG, "the confirmed link paired")
                            onPaired()
                        }
                        is PairOutcome.NotPaired -> {
                            Log.w(TAG, "the confirmed link did not pair: ${outcome.reason}")
                            error = outcome.reason
                        }
                    }
                },
                modifier = Modifier.testTag("pairingLinkConfirm"),
            ) { Text(text = "Pair") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("pairingLinkCancel")) {
                Text(text = "Cancel")
            }
        },
    )
}

private const val TAG = "PairingLinkDialog"
