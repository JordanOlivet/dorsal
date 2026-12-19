package io.lakio.dorsal

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.lakio.dorsal.ui.DorsalApp

class MainActivity : ComponentActivity() {

    // The pairing link an orca://pair VIEW intent carries (E.10). The activity is singleTask, so a
    // link that arrives while the app runs comes through onNewIntent, which replaces the intent: a
    // rotation re-reads it, and the composable clears the link once it has paired it.
    private var deepLink by mutableStateOf<Uri?>(null)

    // Where a notification tap sends the app (R-1.6): the agent's conversation or its project. It
    // rides the same way as the deep link, the singleTask activity handing every tap to onNewIntent.
    private var tap by mutableStateOf<NotificationTap?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deepLink = intent?.data
        tap = tapFromIntent(intent)
        val container = (application as DorsalApplication).container
        setContent {
            DorsalApp(
                container,
                deepLink = deepLink,
                notificationTap = tap,
                onDeepLinkHandled = { deepLink = null },
                onNotificationTapHandled = { tap = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLink = intent.data
        tap = tapFromIntent(intent)
    }

    private fun tapFromIntent(intent: Intent?): NotificationTap? {
        intent?.getStringExtra(EXTRA_SESSION_ID)?.let { return NotificationTap.Session(it) }
        intent?.getStringExtra(EXTRA_PROJECT_ID)?.let { return NotificationTap.Project(it) }
        return null
    }

    companion object {
        /** The intent extras the notifications' taps carry (R-1.6, N.2). */
        const val EXTRA_SESSION_ID = "io.lakio.dorsal.EXTRA_SESSION_ID"
        const val EXTRA_PROJECT_ID = "io.lakio.dorsal.EXTRA_PROJECT_ID"
    }
}
