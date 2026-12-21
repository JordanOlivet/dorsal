package io.lakio.dorsal.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState

/** Where a screen stands with the fleet's first data (R-1.6, N.6): a pure fold the view models run,
 * so the loading and the error are tested without a screen. */
data class FleetLoad(val loading: Boolean, val error: String? = null)

fun fleetLoad(received: Boolean, connection: Connection): FleetLoad = when {
    received -> FleetLoad(loading = false, error = null)
    connection.state == ConnectionState.FAILED ->
        FleetLoad(loading = false, error = connection.reason ?: "the host could not be reached")
    else -> FleetLoad(loading = true, error = null)
}

/** The loading state: the fleet's first snapshot has not arrived (docs/SPEC.md "Offline start"). */
@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = "Loading…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The empty state: the fleet holds nothing to show; the text names what is missing. The text
 * keeps a horizontal padding: centred with none, a long reason touches the screen edges
 * (R-2.6, the audit's item 15). */
@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

/** The error state: the host failed and nothing loaded; the reason says why (docs/SPEC.md
 * "Streaming": the screens show the connection state). The reason keeps the same padding. */
@Composable
fun ErrorState(reason: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}
