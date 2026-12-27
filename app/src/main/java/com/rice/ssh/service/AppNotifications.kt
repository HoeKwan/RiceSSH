package com.rice.ssh.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.rice.ssh.R
import com.rice.ssh.service.SessionActionReceiver
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ssh.TermSession
import com.rice.ssh.ui.MainActivity

/**
 * Creates notification channels and builds terminal-session and bell notifications.
 *
 * Session notifications are low-importance ongoing notifications while connected, with a
 * chronometer starting at [TermSession.connectedAt], a disconnect action, and a content intent
 * that routes back to [MainActivity]. The bell channel posts user-visible alert notifications.
 */
class AppNotifications(private val context: Context) {

    /** System notification manager used to register channels and post alerts. */
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        createChannels()
    }

    /** Registers the session and bell notification channels; repeated calls are idempotent. */
    private fun createChannels() {
        val sessionChannel = NotificationChannel(
            CHANNEL_SESSIONS,
            context.getString(R.string.notif_channel_sessions),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notif_channel_sessions_desc)
            setShowBadge(false)
        }
        val bellChannel = NotificationChannel(
            CHANNEL_BELL,
            context.getString(R.string.notif_channel_bell),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = context.getString(R.string.notif_channel_bell_desc) }
        manager.createNotificationChannel(sessionChannel)
        manager.createNotificationChannel(bellChannel)
    }

    /** Builds the brief ongoing notification required while starting foreground service. */
    fun placeholder(): Notification = NotificationCompat.Builder(context, CHANNEL_SESSIONS)
        .setSmallIcon(R.drawable.ic_stat_terminal)
        .setContentTitle("RiceSSH")
        .setContentText(context.getString(R.string.notif_starting_session))
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .build()

    /**
     * Builds the current notification for [session], including status and actions.
     *
     * Shows connection progress while connecting, a protocol-aware subtitle while connected,
     * a chronometer after connected, and a disconnect action (also used as delete intent) while
     * the session is running.
     */
    fun buildSessionNotification(session: TermSession): Notification {
        val (state, message) = session.state.value
        val connected = state == SessionState.CONNECTED
        val title = session.title.value
        val status = when (state) {
            SessionState.CONNECTING -> context.getString(R.string.notif_connecting)
            SessionState.AUTHENTICATING -> context.getString(R.string.notif_authenticating)
            SessionState.CONNECTED -> sessionSubtitle(session)
            SessionState.DISCONNECTED, SessionState.FAILED -> message ?: context.getString(R.string.notif_disconnected)
            else -> ""
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_SESSION
            data = Uri.parse("ricessh://session/${session.sessionKey}")
            putExtra(EXTRA_SESSION_KEY, session.sessionKey)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context, session.notificationId, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_SESSIONS)
            .setSmallIcon(R.drawable.ic_stat_terminal)
            .setColor(0xFF1B5E20.toInt())
            .setContentTitle(title)
            .setContentText(status)
            .setContentIntent(contentIntent)
            .setOngoing(connected)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setShowWhen(false)

        if (connected && session.connectedAt > 0) {
            builder.setWhen(session.connectedAt)
            builder.setUsesChronometer(true)
            builder.setShowWhen(true)
        }

        if (session.isRunning) {
            val disconnectIntent = Intent(context, SessionActionReceiver::class.java).apply {
                action = ACTION_DISCONNECT
                data = Uri.parse("ricessh://session/${session.sessionKey}")
                putExtra(EXTRA_SESSION_KEY, session.sessionKey)
            }
            val disconnectPending = PendingIntent.getBroadcast(
                context, session.notificationId, disconnectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(R.drawable.ic_stat_terminal, context.getString(R.string.notif_disconnect), disconnectPending)
            builder.setDeleteIntent(disconnectPending)
        }
        return builder.build()
    }

    /** Posts a dismissible bell alert that opens the app. */
    fun postBellNotification() {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context, 9999, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_BELL)
            .setSmallIcon(R.drawable.ic_stat_terminal)
            .setContentTitle(context.getString(R.string.notif_channel_bell))
            .setContentText(context.getString(R.string.notif_bell_text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(BELL_NOTIFICATION_ID, n)
    }

    /** Formats a compact protocol-aware endpoint subtitle for a connected session. */
    private fun sessionSubtitle(session: TermSession): String {
        val connection = session.connection
        return when (connection.type) {
            com.rice.ssh.data.ConnectionType.LOCAL -> context.getString(R.string.type_local_device)
            com.rice.ssh.data.ConnectionType.MOSH -> "${connection.address}:${connection.port} (Mosh)"
            com.rice.ssh.data.ConnectionType.TELNET -> "${connection.address}:${connection.port} (Telnet)"
            com.rice.ssh.data.ConnectionType.SSH -> "${connection.address}:${connection.port}"
        }
    }

    /** Notification channel, ID, and intent action constants. */
    companion object {
        /** Channel ID for ongoing terminal-session notifications. */
        const val CHANNEL_SESSIONS = "sessions"
        /** Channel ID for terminal bell alerts. */
        const val CHANNEL_BELL = "bell"
        /** Notification ID used by the foreground-service placeholder. */
        const val PLACEHOLDER_ID = 4199
        /** Fixed notification ID for bell alerts. */
        const val BELL_NOTIFICATION_ID = 4198
        /** Intent action requesting navigation to a specific session. */
        const val ACTION_OPEN_SESSION = "com.rice.ssh.OPEN_SESSION"
        /** Intent extra carrying a session key. */
        const val EXTRA_SESSION_KEY = "session_key"
        /** Broadcast action requesting disconnection of a session. */
        const val ACTION_DISCONNECT = "com.rice.ssh.ACTION_DISCONNECT"
    }
}
