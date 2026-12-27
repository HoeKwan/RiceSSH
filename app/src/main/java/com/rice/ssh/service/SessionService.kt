package com.rice.ssh.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.rice.ssh.RiceApp
import com.rice.ssh.service.AppNotifications
import com.rice.ssh.ssh.TermSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground service keeping live terminal sessions and session notifications alive.
 *
 * Observes [SessionManager.sessions] and each session state, promotes one running session to
 * the foreground notification, posts or updates notifications for the rest, removes stale
 * notifications, holds a partial wake lock while any connected session exists, and stops
 * itself when no running sessions remain.
 */
class SessionService : Service() {

    /** Main-thread coroutine scope cancelled when the service is destroyed. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Notification helper shared with the application container. */
    private lateinit var notifications: AppNotifications
    /** Notification ID currently used by the foreground notification. */
    private var foregroundId = AppNotifications.PLACEHOLDER_ID
    /** Notification IDs posted by this service that may need cancellation. */
    private val postedIds = ConcurrentHashMap.newKeySet<Int>()
    /** Partial wake lock held while at least one session is connected. */
    private var wakeLock: PowerManager.WakeLock? = null

    /** Resolves the notification helper from the application container. */
    override fun onCreate() {
        super.onCreate()
        notifications = (application as RiceApp).container.notifications
    }

    /**
     * Promotes the service to foreground and starts observing session state.
     *
     * Returns [START_STICKY] so the system can recreate the service while sessions are expected
     * to keep running. Collector restarts whenever the session list changes.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(AppNotifications.PLACEHOLDER_ID, notifications.placeholder())
            foregroundId = AppNotifications.PLACEHOLDER_ID
        } catch (_: Throwable) {
        }
        val container = (application as RiceApp).container
        scope.launch {
            container.sessionManager.sessions.collectLatest { sessions ->
                sync(sessions)

                kotlinx.coroutines.coroutineScope {
                    sessions.forEach { session ->
                        launch {
                            session.state.collect { sync(sessions) }
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    /**
     * Synchronizes wake-lock state, foreground notification, and posted notifications.
     *
     * Stops the service when no sessions are running. Otherwise keeps the current foreground
     * session ID when still running, or promotes the first running session, and cancels
     * notifications for sessions that are no longer running.
     */
    private fun sync(sessions: List<TermSession>) {
        val running = sessions.filter { it.isRunning }
        updateWakeLock(running.any { it.isConnected })
        if (running.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            postedIds.forEach { nm.cancel(it) }
            postedIds.clear()
            foregroundId = AppNotifications.PLACEHOLDER_ID
            stopSelf()
            return
        }
        val primary = running.firstOrNull { it.notificationId == foregroundId } ?: running.first()
        if (primary.notificationId != foregroundId) {
            startForeground(primary.notificationId, notifications.buildSessionNotification(primary))
            foregroundId = primary.notificationId
        } else {
            startForeground(primary.notificationId, notifications.buildSessionNotification(primary))
        }
        postedIds.add(primary.notificationId)

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        for (session in running) {
            if (session.notificationId == primary.notificationId) continue
            nm.notify(session.notificationId, notifications.buildSessionNotification(session))
            postedIds.add(session.notificationId)
        }

        val runningIds = running.map { it.notificationId }.toSet()
        val stale = postedIds.filter { it !in runningIds }
        for (id in stale) {
            nm.cancel(id)
            postedIds.remove(id)
        }
    }

    /** Acquires or releases the partial wake lock according to [need]. */
    private fun updateWakeLock(need: Boolean) {
        try {
            if (need) {
                if (wakeLock == null) {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RiceSSH:active-sessions").apply { setReferenceCounted(false) }
                }
                if (wakeLock?.isHeld == false) wakeLock?.acquire(6 * 60 * 60 * 1000L)
            } else {
                if (wakeLock?.isHeld == true) wakeLock?.release()
            }
        } catch (_: Throwable) {
        }
    }

    /** Releases the wake lock and cancels observation when the service is destroyed. */
    override fun onDestroy() {
        updateWakeLock(false)
        scope.cancel()
        super.onDestroy()
    }

    /** Returns null because the service is started, not bound. */
    override fun onBind(intent: Intent?): IBinder? = null

    /** Static service helpers. */
    companion object {
        /** Starts the foreground service, ignoring background-start restrictions. */
        fun ensureStarted(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}

/** Handles notification disconnect actions by delegating to [SessionManager.disconnect]. */
class SessionActionReceiver : BroadcastReceiver() {
    /** Dispatches supported session broadcast actions. */
    override fun onReceive(context: Context, intent: Intent?) {
        val container = (context.applicationContext as RiceApp).container
        val key = intent?.getStringExtra(AppNotifications.EXTRA_SESSION_KEY)
        when (intent?.action) {
            AppNotifications.ACTION_DISCONNECT -> {
                if (key != null) container.sessionManager.disconnect(key)
            }
        }
    }
}
