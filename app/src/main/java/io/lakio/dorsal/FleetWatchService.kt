package io.lakio.dorsal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * The opt-in foreground service of docs/SPEC.md "Notifications": it keeps the process — and so the
 * Orca connection — alive while the app is in the background. It holds no logic: the settings start
 * and stop it (R-1.6, N.4), the notifications are [FleetNotifier]'s, and this only goes foreground
 * with its ongoing notification. The type is specialUse (ADR-009): a supervision socket is not a
 * data sync, and specialUse is the type that asks for no periodic limit.
 */
class FleetWatchService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // The manifest names the type (specialUse), so the two-argument form carries it on every
        // API level; the platform reads it from there.
        startForeground(NOTIFICATION_ID, ongoingNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Background connection", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun ongoingNotification(): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Watching your agents while the app is in the background")
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openApp())
            .build()

    private fun openApp(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            OPEN_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val CHANNEL_ID = "dorsal-watch"

        // Stable ids, so the ongoing notification keeps its place across the restarts START_STICKY
        // asks for; the hex reads as the word it stands for.
        private const val NOTIFICATION_ID = 0x444F5253 // "DORS"
        private const val OPEN_REQUEST_CODE = 0x4F50454E // "OPEN"

        private const val TAG = "FleetWatchService"

        /** Starts or stops the watch; a failure is logged, the setting stands until the relaunch. */
        fun setEnabled(context: Context, enabled: Boolean) {
            val intent = Intent(context, FleetWatchService::class.java)
            runCatching {
                if (enabled) context.startForegroundService(intent) else context.stopService(intent)
            }.onFailure {
                Log.w(TAG, "the watch service could not be ${if (enabled) "started" else "stopped"}; the setting stands until the relaunch", it)
            }
        }
    }
}
