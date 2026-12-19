package io.lakio.dorsal

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.lakio.dorsal.data.ThemeModeSetting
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
        // The launch window follows the theme the app actually runs, not the system's night alone:
        // a forced light theme on a dark phone would flash dark without this (R-1.6 review). The
        // theme's own night variant still stands for the starting window before the activity.
        val themeMode = (application as DorsalApplication).container.settings.settings.value.themeMode
        val systemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = when (themeMode) {
            ThemeModeSetting.LIGHT -> false
            ThemeModeSetting.DARK -> true
            ThemeModeSetting.SYSTEM -> systemDark
        }
        window.decorView.setBackgroundColor(
            getColor(if (dark) R.color.window_background_dark else R.color.window_background_light),
        )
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
