package com.rice.ssh.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.rice.ssh.AppContainer
import com.rice.ssh.R
import com.rice.ssh.RiceApp
import com.rice.ssh.data.Connection
import com.rice.ssh.ssh.ConnectPrompter
import com.rice.ssh.ssh.HostKeyAnswer
import com.rice.ssh.ssh.HostKeyPrompt
import com.rice.ssh.ssh.SecretKind
import com.rice.ssh.ssh.SecretPrompt
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ui.QuickTileHostActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Quick Settings control-center tile for one selected saved connection.
 *
 * Tapping the tile opens [QuickTileHostActivity] as an expanded control panel where the user can
 * connect or disconnect the selected host and switch to another saved host. Long-pressing the tile
 * opens the app through the preferences intent filter on the main activity.
 */
class RiceTileService : TileService() {

    /** Main-thread scope used while the tile is listening and for click handling. */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Active observation job bound to the current listening window. */
    private var listenJob: Job? = null

    /** Application dependency container hosting repositories and live sessions. */
    private val container get() = (application as RiceApp).container

    /** Starts observing the selected host and session states while the shade is visible. */
    override fun onStartListening() {
        super.onStartListening()
        listenJob?.cancel()
        val sessionStates = sessionStatesFlow(container)
        listenJob = serviceScope.launch {
            combine(
                container.prefs.quickTileConnectionId,
                container.connectionRepo.connections,
                sessionStates,
            ) { selectedId, connections, states ->
                TileSnapshot(
                    selectedId = selectedId,
                    connection = connections.firstOrNull { it.id == selectedId },
                    sessionStates = states,
                )
            }.collect { snapshot -> renderTile(snapshot) }
        }
    }

    /** Stops tile observations when the control center is no longer listening. */
    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    /** Releases coroutine resources when the tile service is destroyed. */
    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    /** Handles a tile tap by opening the expanded control panel. */
    override fun onClick() {
        super.onClick()
        serviceScope.launch {
            if (isLocked) {
                val selectedId = container.prefs.quickTileConnectionId.first()
                val connection = container.connectionRepo.get(selectedId)
                if (connection != null) toggleSession(this@RiceTileService, connection)
            } else {
                openControlPanel()
            }
        }
    }

    /** Renders the selected host name, active state, and status subtitle on the tile. */
    private fun renderTile(snapshot: TileSnapshot) {
        val tile = qsTile ?: return
        val target = snapshot.connection
        if (target == null) {
            tile.label = getString(R.string.tile_label)
            tile.state = Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(
                    if (snapshot.selectedId.isNullOrBlank()) R.string.tile_tap_to_choose else R.string.tile_no_host,
                )
            }
            tile.updateTile()
            return
        }
        val matchingStates = snapshot.sessionStates
            .filter { it.first == target.id }
            .map { it.second }
        val runningState = matchingStates.firstOrNull { it == SessionState.CONNECTED }
            ?: matchingStates.firstOrNull { it == SessionState.CONNECTING || it == SessionState.AUTHENTICATING }
        val displayState = runningState ?: matchingStates.lastOrNull()
        tile.label = target.displayName
        tile.state = if (runningState != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                when (displayState) {
                    SessionState.CONNECTED -> R.string.tile_connected
                    SessionState.CONNECTING, SessionState.AUTHENTICATING -> R.string.tile_connecting
                    SessionState.FAILED -> R.string.tile_connect_failed
                    SessionState.DISCONNECTED, null -> R.string.tile_disconnected
                },
            )
        }
        tile.updateTile()
    }

    /** Launches the control panel activity above the collapsed control center. */
    private fun openControlPanel() {
        val intent = Intent(this, QuickTileHostActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Throwable) {
            try {
                startActivity(intent)
            } catch (_: Throwable) {
            }
        }
    }

    /** Snapshot consumed by [renderTile] describing selection and current session states. */
    private data class TileSnapshot(
        val selectedId: String?,
        val connection: Connection?,
        val sessionStates: List<Pair<String, SessionState>>,
    )

    /**
     * Non-interactive prompter for background tile connections.
     *
     * Saved credentials are used silently. Unknown or changed host keys are rejected and missing
     * secrets cancel authentication because the control center cannot display prompts.
     */
    private class BackgroundPrompter : ConnectPrompter {
        override fun confirmHostKey(prompt: HostKeyPrompt): HostKeyAnswer = HostKeyAnswer.REJECT
        override fun requestSecret(prompt: SecretPrompt): String? = null
        override fun requestKeyboardInteractive(
            name: String,
            instruction: String,
            prompt: String,
            echo: Boolean,
        ): String? = null

        override fun onProgress(message: String) {}
    }

    /** Static helpers for refreshing the tile and controlling background sessions. */
    companion object {
        /** Requests a listening refresh for the RiceSSH tile. */
        fun requestUpdate(context: Context) {
            try {
                TileService.requestListeningState(context, ComponentName(context, RiceTileService::class.java))
            } catch (_: Throwable) {
            }
        }

        /** Observes every session's connection ID and state for tile and panel rendering. */
        @OptIn(ExperimentalCoroutinesApi::class)
        fun sessionStatesFlow(container: AppContainer): Flow<List<Pair<String, SessionState>>> =
            container.sessionManager.sessions.flatMapLatest { sessions ->
                if (sessions.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(sessions.map { it.state }) { states ->
                        sessions.mapIndexed { index, session ->
                            session.connection.id to states[index].first
                        }
                    }
                }
            }

        /**
         * Toggles background sessions for [connection].
         *
         * Running sessions are disconnected; otherwise stale finished sessions are removed and a
         * new headless SSH session is started using saved credentials.
         */
        suspend fun toggleSession(context: Context, connection: Connection) {
            val container = (context.applicationContext as RiceApp).container
            val sessions = container.sessionManager.sessions.value.filter { it.connection.id == connection.id }
            val running = sessions.filter { it.isRunning }
            if (running.isNotEmpty()) {
                running.forEach { container.sessionManager.disconnect(it.sessionKey) }
                return
            }
            sessions.filterNot { it.isRunning }.forEach { container.sessionManager.remove(it.sessionKey) }
            try {
                val session = container.sessionManager.start(connection, 80, 24, BackgroundPrompter())
                session.backgrounded = true
            } catch (e: Throwable) {
                Toast.makeText(
                    context,
                    e.message ?: context.getString(R.string.tile_connect_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
}
