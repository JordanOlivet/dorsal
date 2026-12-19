package io.lakio.dorsal

import android.app.Application

/** The process's entry point: builds the container the activity's screens read (ADR-004). */
class DorsalApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(filesDir)
        // The notifications' watcher (R-1.6, N.2): it posts the changes the fleet reports, grouped
        // per project. It rides the container's scope, so one failed post cannot take the app down.
        FleetNotifier(this, container.fleet, container.settings, container.scope).start()
        // The background watch stands across relaunches: the setting names it, the service honours it.
        if (container.settings.settings.value.backgroundConnection) {
            FleetWatchService.setEnabled(this, true)
        }
    }
}
