package io.lakio.dorsal

import android.app.Application

/** The process's entry point: builds the container the activity's screens read (ADR-004). */
class DorsalApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(filesDir)
    }
}
