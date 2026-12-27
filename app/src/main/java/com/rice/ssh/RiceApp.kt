package com.rice.ssh

import android.app.Application

/**
 * Process-level [Application] entry point.
 *
 * Initialises the manual dependency graph once before any activity, service, or ViewModel is
 * created. Keeping the container here allows [AppContainer] to survive configuration changes and
 * keeps repositories and session state consistent across the whole process.
 */
class RiceApp : Application() {
    /** Application-wide dependency container initialised in [onCreate]. */
    lateinit var container: AppContainer
        private set

    /** Creates the dependency container before any application component starts. */
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
