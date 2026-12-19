package io.lakio.dorsal.ui.welcome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The first-launch screen (docs/SPEC.md, screen 1): try the demo, or pair with Orca. Pairing waits
 * for the network client (R-1.5), so its button is there and disabled, with what it waits for.
 */
@Composable
fun WelcomeScreen(onTryDemo: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(text = "Dorsal", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "Supervise your Orca agents from your phone.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = onTryDemo) {
            Text(text = "Try the demo")
        }
        OutlinedButton(onClick = {}, enabled = false) {
            Text(text = "Pair with Orca")
        }
        Text(
            text = "Pairing with a live Orca host comes next.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
