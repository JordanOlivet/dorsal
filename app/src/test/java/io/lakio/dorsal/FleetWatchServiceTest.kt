package io.lakio.dorsal

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The opt-in foreground service of docs/SPEC.md "Notifications" (ADR-009): it goes foreground with
 * its ongoing notification, asks to be restarted when the system kills it, and holds a low channel
 * so it never interrupts. The setting that starts and stops it is the settings screen's (N.4).
 */
@RunWith(RobolectricTestRunner::class)
class FleetWatchServiceTest {

    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the service goes foreground with its ongoing notification`() {
        val service = Robolectric.buildService(FleetWatchService::class.java).create().get()

        val notification = shadowOf(service).lastForegroundNotification
        assertNotNull("the service did not go foreground", notification)
        assertEquals(
            "Watching your agents while the app is in the background",
            notification!!.extras.getString(Notification.EXTRA_TEXT),
        )
    }

    @Test
    fun `the service asks to be restarted when the system kills it`() {
        val service = Robolectric.buildService(FleetWatchService::class.java).create().get()

        assertEquals(Service.START_STICKY, service.onStartCommand(Intent(), 0, 1))
    }

    @Test
    fun `the service creates its low-importance channel`() {
        Robolectric.buildService(FleetWatchService::class.java).create()

        val channels = shadowOf(app.getSystemService(NotificationManager::class.java)).notificationChannels
        val channel = channels.singleOrNull { it.id == "dorsal-watch" }
        assertNotNull("the watch channel is missing", channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel!!.importance)
    }
}
