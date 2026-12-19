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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deepLink = intent?.data
        val container = (application as DorsalApplication).container
        setContent { DorsalApp(container, deepLink = deepLink, onDeepLinkHandled = { deepLink = null }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLink = intent.data
    }
}
