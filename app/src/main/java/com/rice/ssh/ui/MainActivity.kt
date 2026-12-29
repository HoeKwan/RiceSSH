package com.rice.ssh.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.rice.ssh.RiceApp
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.AppSettings
import com.rice.ssh.service.AppNotifications
import com.rice.ssh.ssh.ParsedConnectionUri
import com.rice.ssh.ssh.parseConnectionUri
import com.rice.ssh.ui.home.ConnectionEditScreen
import com.rice.ssh.ui.forwards.PortForwardEditScreen
import com.rice.ssh.ui.snippets.CommandEditScreen
import com.rice.ssh.ui.snippets.CommandListScreen
import com.rice.ssh.ui.forwards.PortForwardsScreen
import com.rice.ssh.ui.home.HomeScreen
import com.rice.ssh.ui.security.KnownHostsScreen
import com.rice.ssh.ui.security.IdentitiesScreen
import com.rice.ssh.ui.security.SshKeysScreen
import com.rice.ssh.ui.security.LockScreen
import com.rice.ssh.ui.settings.KeyBarSettingsScreen
import com.rice.ssh.ui.settings.SettingsScreen
import com.rice.ssh.ui.settings.WebDavSyncScreen
import com.rice.ssh.ui.terminal.TerminalAppearanceScreen
import com.rice.ssh.ui.terminal.TerminalScreen
import com.rice.ssh.ui.terminal.TerminalVolumeRouter
import com.rice.ssh.ui.common.RiceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Single-activity host for the RiceSSH Compose UI.
 *
 * Owns the app-level lock gate, notification and local-network permission requests, deep-link and
 * notification intent routing, background-lock timeout enforcement, and hardware volume routing
 * to the visible terminal. Startup optionally performs a background WebDAV sync when configured
 * and stale. Navigation destinations are created in [RiceNavHost].
 */
class MainActivity : FragmentActivity() {
    private val container: com.rice.ssh.AppContainer get() = (application as RiceApp).container

    private var pendingRoute by mutableStateOf<String?>(null)
    private var locked by mutableStateOf(false)
    private var lockInitialized by mutableStateOf(false)
    private var backgroundedAt = 0L

    /** Requests the POST_NOTIFICATIONS runtime permission on Android 13 and newer. */
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Requests the runtime permissions needed by notifications and local network access. */
    private val runtimePermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    /**
     * Initializes the activity, edge-to-edge UI, permissions, settings observers, and lock gate.
     *
     * Locks immediately when the security lock is enabled at first settings emission. On first
     * launch it requests missing permissions and triggers a background sync if enabled and older
     * than five minutes. Renders [LockScreen] while locked and [RiceNavHost] otherwise.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)

        setContent {
            val settings by container.prefs.settings.collectAsState(initial = null)
            val blockScreenshots = settings?.blockScreenshots ?: false
            LaunchedEffect(blockScreenshots) {
                if (blockScreenshots) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            LaunchedEffect(settings?.pinEnabled) {
                val s = settings ?: return@LaunchedEffect
                if (!lockInitialized) {
                    lockInitialized = true
                    locked = s.pinEnabled
                }
            }
            LaunchedEffect(Unit) {


                val wanted = mutableListOf<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
                if (Build.VERSION.SDK_INT >= 37) wanted.add(LOCAL_NETWORK_PERMISSION)
                val missing = wanted.filter {
                    ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isNotEmpty()) runtimePermissionsLauncher.launch(missing.toTypedArray())

                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val s = container.prefs.current()
                        val stale = System.currentTimeMillis() - s.syncLastTime > 5 * 60 * 1000L
                        if (s.syncEnabled && s.syncUrl.isNotBlank() && s.syncPassphrase.isNotBlank() && stale) {
                            val time = container.syncManager.sync()
                            container.prefs.setSyncTime(time)
                        }
                    } catch (_: Throwable) {
                    }
                }
            }

            val darkSetting = settings?.darkTheme ?: AppSettings.DARK_SYSTEM
            RiceTheme(darkThemeSetting = darkSetting) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val pinEnabled = settings?.pinEnabled == true
                    AnimatedContent(
                        targetState = pinEnabled && locked,
                        transitionSpec = {
                            if (targetState) {
                                (fadeIn(tween(220)) + scaleIn(initialScale = 0.94f, animationSpec = tween(220))) togetherWith
                                    (fadeOut(tween(180)) + scaleOut(targetScale = 1.04f, animationSpec = tween(180)))
                            } else {
                                (fadeIn(tween(260)) + scaleIn(initialScale = 0.96f, animationSpec = tween(260))) togetherWith
                                    (fadeOut(tween(220)) + scaleOut(targetScale = 1.06f, animationSpec = tween(220)))
                            }
                        },
                        label = "lockTransition",
                    ) { showLock ->
                        if (showLock) {
                            LockScreen(onBack = null, onUnlocked = { locked = false })
                        } else {
                            RiceNavHost(
                                container = container,
                                pendingRoute = pendingRoute,
                                onPendingRouteConsumed = { pendingRoute = null },
                            )
                        }
                    }
                }
            }
        }
    }

    /** Handles activity reuse for notification taps and incoming view intents. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * Routes notification open and URI view intents into pending navigation destinations.
     *
     * Session notifications navigate directly to a live session. `ssh-forward` URIs open the
     * terminal route for a saved forward; other saved UUID targets open their connection route;
     * ad-hoc URIs become quick-connect routes.
     */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action == AppNotifications.ACTION_OPEN_SESSION) {
            val key = intent.getStringExtra(AppNotifications.EXTRA_SESSION_KEY)
            if (!key.isNullOrBlank()) {
                pendingRoute = "terminal/${Uri.encode("session:$key")}"
                return
            }
        }
        if (action == Intent.ACTION_VIEW) {
            val data = intent.data ?: return
            try {
                val (parsed, _) = parseConnectionUri(this, data)
                val savedId = parsed.savedId
                val scheme = data.scheme?.lowercase()
                when {
                    scheme == "ssh-forward" && savedId != null -> {
                        pendingRoute = "terminal/${Uri.encode("forward:$savedId")}"
                    }
                    savedId != null && parsed.type != ConnectionType.SSH -> {

                        pendingRoute = "terminal/${Uri.encode("connection:$savedId")}"
                    }
                    savedId != null -> pendingRoute = "terminal/${Uri.encode("connection:$savedId")}"
                    else -> {
                        val uriString = parsedToUriString(parsed)
                        pendingRoute = "terminal/${Uri.encode("quick:$uriString")}"
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Re-locks the app when the configured background-lock timeout has elapsed. */
    override fun onStart() {
        super.onStart()
        val stoppedAt = backgroundedAt
        if (stoppedAt <= 0L) return
        backgroundedAt = 0L
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val s = container.prefs.current()
                val timeoutMs = s.lockTimeoutMinutes.coerceAtLeast(0) * 60_000L
                if (s.pinEnabled && lockInitialized && System.currentTimeMillis() - stoppedAt >= timeoutMs) {
                    runOnUiThread { locked = true }
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Records the time the activity left the foreground for timeout locking. */
    override fun onStop() {
        super.onStop()
        backgroundedAt = System.currentTimeMillis()
    }

    /** Delegates hardware keys to the active terminal volume handler when present. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val handler = TerminalVolumeRouter.handler
        if (handler != null && handler(keyCode)) return true
        return super.onKeyDown(keyCode, event)
    }

    /** Activity-level constants. */
    companion object {

        /** Android 17 local-network runtime permission required for LAN connections. */
        const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}

/** Reconstructs a compact connection URI from parsed fields for quick-connect navigation. */
private fun parsedToUriString(p: ParsedConnectionUri): String {
    val user = p.username?.let { URI_USER_ENCODE(it) + "@" } ?: ""
    return "${p.type.scheme}://$user${p.host}:${p.port}"
}

/** Encodes a username component for embedding in a URI string. */
private fun URI_USER_ENCODE(value: String): String = Uri.encode(value)

/**
 * Sets up the Compose navigation graph and horizontal slide transitions.
 *
 * Consumes [pendingRoute] navigation requests from deep links and notifications and maps all
 * screens: home, identities, keys, known hosts, port forwards, connection and group editors,
 * scripts, settings, appearance, key bar, WebDAV sync, and terminal sessions.
 */
@androidx.compose.runtime.Composable
private fun RiceNavHost(
    container: com.rice.ssh.AppContainer,
    pendingRoute: String?,
    onPendingRouteConsumed: () -> Unit,
) {
    val nav = rememberNavController()

    fun go(route: String) {
        try {
            nav.navigate(route)
        } catch (_: Throwable) {
        }
    }

    LaunchedEffect(pendingRoute) {
        val route = pendingRoute ?: return@LaunchedEffect
        onPendingRouteConsumed()
        nav.navigate(route) { launchSingleTop = true }
    }

    val pageEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val pageSpec = tween<androidx.compose.ui.unit.IntOffset>(320, easing = pageEasing)
    NavHost(
        navController = nav,
        startDestination = "home",
        enterTransition = { slideInHorizontally(pageSpec) { it } },
        exitTransition = { slideOutHorizontally(pageSpec) { -it / 3 } },
        popEnterTransition = { slideInHorizontally(pageSpec) { -it / 3 } },
        popExitTransition = { slideOutHorizontally(pageSpec) { it } },
    ) {
        composable("home") {
            HomeScreen(
                onOpenSettings = { go("settings") },
                onOpenIdentities = { go("identities") },
                onOpenSshKeys = { go("sshkeys") },
                onOpenKnownHosts = { go("knownhosts") },
                onOpenSnippets = { go("snippets") },
                onNewConnection = { go("connection/new") },
                onEditConnection = { id -> go("connection/edit/$id") },
                onSaveDiscoveredHost = { host ->
                    val encodedAddress = Uri.encode(host.address)
                    val encodedName = Uri.encode(host.displayName)
                    go("connection/new/discovered?address=$encodedAddress&port=${host.port}&name=$encodedName")
                },
                onOpenPortForwards = { id -> go("connection/forwards/$id") },
                onOpenTerminal = { id -> go("terminal/${Uri.encode("connection:$id")}") },
                onQuickConnect = { parsed -> go("terminal/${Uri.encode("quick:" + parsedToUriString(parsed))}") },
                onOpenSession = { key -> go("terminal/${Uri.encode("session:$key")}") },
                onReconnectSession = { key -> go("terminal/${Uri.encode("reconnect:$key")}") },
            )
        }
        composable("identities") {
            IdentitiesScreen(onBack = { nav.popBackStack() })
        }
        composable("sshkeys") {
            SshKeysScreen(onBack = { nav.popBackStack() })
        }
        composable("knownhosts") {
            KnownHostsScreen(onBack = { nav.popBackStack() })
        }
        composable(
            "connection/forwards/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            PortForwardsScreen(
                connectionId = id,
                onBack = { nav.popBackStack() },
                onNew = { connId -> go("forward/new/$connId") },
                onEdit = { forwardId -> go("forward/edit/$forwardId") },
            )
        }
        composable("connection/new") {
            ConnectionEditScreen(connectionId = null, onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() })
        }
        composable(
            "connection/new/discovered?address={address}&port={port}&name={name}",
            arguments = listOf(
                navArgument("address") { type = NavType.StringType; defaultValue = "" },
                navArgument("port") { type = NavType.StringType; defaultValue = "" },
                navArgument("name") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            ConnectionEditScreen(
                connectionId = null,
                onBack = { nav.popBackStack() },
                onSaved = { nav.popBackStack() },
                presetAddress = entry.arguments?.getString("address")?.takeIf { it.isNotBlank() },
                presetPort = entry.arguments?.getString("port")?.toIntOrNull(),
                presetNickname = entry.arguments?.getString("name")?.takeIf { it.isNotBlank() },
            )
        }
        composable("connection/edit/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("id")
            ConnectionEditScreen(connectionId = id, onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() })
        }
                composable(
            "forward/new/{connId}",
            arguments = listOf(navArgument("connId") { type = NavType.StringType }),
        ) { entry ->
            val connId = entry.arguments?.getString("connId").orEmpty()
            PortForwardEditScreen(
                forwardId = null,
                presetConnectionId = connId,
                onBack = { nav.popBackStack() },
                onSaved = { nav.popBackStack() },
            )
        }
        composable("forward/edit/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            PortForwardEditScreen(forwardId = entry.arguments?.getString("id"), onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() })
        }
        composable("snippets") {
            CommandListScreen(
                onBack = { nav.popBackStack() },
                onEdit = { id -> go("snippet/edit/$id") },
                onNew = { go("snippet/new") },
                onCopy = { id -> go("snippet/copy/$id") },
            )
        }
        composable("snippet/new") {
            CommandEditScreen(snippetId = null, onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() })
        }
        composable("snippet/edit/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            CommandEditScreen(snippetId = entry.arguments?.getString("id"), onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() })
        }
        composable("snippet/copy/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            CommandEditScreen(
                snippetId = null,
                onBack = { nav.popBackStack() },
                onSaved = { nav.popBackStack() },
                templateId = entry.arguments?.getString("id"),
            )
        }
        composable("settings") {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onOpenSync = { go("sync") },
                onOpenTerminalAppearance = { go("terminal-appearance") },
                onOpenKeyBarSettings = { go("keybar-settings") },
            )
        }
        composable("terminal-appearance") {
            TerminalAppearanceScreen(onBack = { nav.popBackStack() })
        }
        composable("keybar-settings") {
            KeyBarSettingsScreen(onBack = { nav.popBackStack() })
        }
        composable("sync") {
            WebDavSyncScreen(onBack = { nav.popBackStack() })
        }
        composable("terminal/{arg}", arguments = listOf(navArgument("arg") { type = NavType.StringType })) { entry ->
            val arg = Uri.decode(entry.arguments?.getString("arg") ?: "")
            TerminalScreen(arg = arg, onExit = { nav.popBackStack() })
        }
    }
}
