package com.rice.ssh.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import java.util.Base64
import com.rice.ssh.R
import com.rice.ssh.RiceApp
import com.rice.ssh.data.CommandCatalog
import com.rice.ssh.data.CommandCategory
import com.rice.ssh.data.CommandEntry
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.ForwardMode
import com.rice.ssh.data.UNCATEGORIZED_COMMAND_CATEGORY_ID
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.SecretEdit
import com.rice.ssh.data.sync.WebDavException
import com.rice.ssh.ssh.ConnectPrompter
import com.rice.ssh.ssh.HostKeyAnswer
import com.rice.ssh.ssh.HostKeyPrompt
import com.rice.ssh.ssh.IdentityCredentials
import com.rice.ssh.ssh.PortForwarder
import com.rice.ssh.ssh.SecretKind
import com.rice.ssh.ssh.SecretPrompt
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ssh.TermSession
import com.rice.ssh.ssh.parseConnectionUri
import com.rice.ssh.ssh.toTransientConnection
import com.rice.ssh.terminal.KeyBarKey
import com.rice.ssh.terminal.KeyBarKeyType
import com.rice.ssh.terminal.KeyBarKeys
import com.rice.ssh.terminal.SpecialKey
import com.rice.ssh.terminal.TerminalCursorStyle
import com.rice.ssh.terminal.TerminalKeys
import com.rice.ssh.terminal.TerminalTheme
import com.rice.ssh.ui.common.isAppInDarkTheme
import com.rice.ssh.terminal.TerminalView
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.FieldLabel
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Process-wide hook that lets the visible terminal intercept hardware volume keys for font sizing. */
object TerminalVolumeRouter {
    /** Active key handler returning true when the key was consumed. */
    @Volatile var handler: ((Int) -> Boolean)? = null
}

/** Blocking authentication prompts delivered to the terminal screen UI. */
sealed interface PromptRequest {
    /** Requests trust, one-time acceptance, or rejection of a server host key. */
    data class HostKey(val prompt: HostKeyPrompt, val deferred: CompletableDeferred<HostKeyAnswer>) : PromptRequest
    /** Requests a password, passphrase, or keyboard-interactive response. */
    data class Secret(val prompt: SecretPrompt, val deferred: CompletableDeferred<String?>) : PromptRequest
    /** One keyboard-interactive challenge with optional echoed input. */
    data class KeyboardInteractive(
        val name: String,
        val instruction: String,
        val prompt: String,
        val echo: Boolean,
        val deferred: CompletableDeferred<String?>,
    ) : PromptRequest
}

/**
 * State and lifecycle controller for one terminal screen.
 *
 * Resolves route arguments for live sessions, saved connections, quick URIs, saved port
 * forwards, and local shells; starts sessions through [SessionManager]; bridges blocking
 * transport prompts to Compose dialogs; mirrors session state, title, progress logs, and
 * failure text; and provides disconnect, reconnect, script execution, and script creation
 * actions.
 */
class TerminalViewModel(private val container: AppContainer, private val arg: String) : ViewModel() {

    private val appContext get() = container.context

    /** Attached live session, or null before start or after cancellation. */
    var session by mutableStateOf<TermSession?>(null)
        private set
    /** Current connection state mirrored from the session. */
    var state by mutableStateOf(SessionState.CONNECTING)
        private set
    /** Optional detail text supplied with state transitions. */
    var stateMessage by mutableStateOf<String?>(null)
        private set
    /** Latest human-readable progress message. */
    var progress by mutableStateOf(appContext.getString(R.string.term_connecting))
        private set
    /** Formatted endpoint label for status screens. */
    var hostLabel by mutableStateOf("")
        private set
    /** Transport type label for status screens. */
    var connectionTypeLabel by mutableStateOf("SSH")
        private set
    /** Rolling log of connection and authentication status lines. */
    var connectionLogs by mutableStateOf<List<String>>(emptyList())
        private set
    /** Terminal title updated by OSC sequences and connection name. */
    var title by mutableStateOf(appContext.getString(R.string.common_terminal))
        private set
    /** Terminal failure reason when session start fails. */
    var failure by mutableStateOf<String?>(null)
        private set
    /** Active authentication prompt awaiting user input. */
    var prompt by mutableStateOf<PromptRequest?>(null)
    /** Enabled command and script entries available from the terminal menu. */
    var commandEntries by mutableStateOf<List<CommandEntry>>(emptyList())
    /** Assigned and enabled categories shown at the top level of the command menu. */
    var commandCategories by mutableStateOf<List<CommandCategory>>(emptyList())
    /** All user-created categories used to resolve localized category names. */
    var customCategories by mutableStateOf<List<CommandCategory>>(emptyList())

    /** Main-thread handler used to marshal blocking prompter callbacks. */
    private val mainHandler = Handler(Looper.getMainLooper())
    /** Guards one-time route resolution. */
    private var started = false
    /** Credentials from the previous attempt retained for reconnect. */
    private var lastCredentials: IdentityCredentials? = null


    /** Resolves the route argument once and starts or attaches the requested session. */
    fun ensureStarted() {
        if (started) return
        started = true
        when {
            arg.startsWith("session:") -> {
                val s = container.sessionManager.find(arg.removePrefix("session:"))
                if (s == null) {
                    failure = appContext.getString(R.string.term_session_missing)
                    state = SessionState.DISCONNECTED
                } else {
                    attach(s)
                }
            }
            arg.startsWith("reconnect:") -> {
                val s = container.sessionManager.find(arg.removePrefix("reconnect:"))
                if (s == null) {
                    failure = appContext.getString(R.string.term_session_missing)
                    state = SessionState.DISCONNECTED
                } else {
                    attach(s)
                    if (!s.isRunning) reconnect()
                }
            }
            arg.startsWith("connection:") -> viewModelScope.launch {
                val conn = container.connectionRepo.get(arg.removePrefix("connection:"))
                if (conn == null) {
                    failure = appContext.getString(R.string.term_connection_missing)
                    state = SessionState.DISCONNECTED
                } else {
                    startSession(conn, null)
                }
            }
            arg.startsWith("quick:") -> viewModelScope.launch {
                try {
                    val uri = Uri.parse(arg.removePrefix("quick:"))
                    val (parsed, password) = parseConnectionUri(container.context, uri)
                    val conn = parsed.toTransientConnection()
                    val creds = parsed.username?.let {
                        IdentityCredentials(
                            id = "",
                            nickname = "",
                            username = it,
                            password = password,
                            privateKey = null,
                            privateKeyPassphrase = null,
                        )
                    }
                    startSession(conn, creds)
                } catch (e: Throwable) {
                    failure = e.message ?: appContext.getString(R.string.term_invalid_address)
                    state = SessionState.DISCONNECTED
                }
            }
            arg.startsWith("forward:") -> viewModelScope.launch {
                val forward = container.portForwardRepo.get(arg.removePrefix("forward:"))
                val conn = forward?.let { container.connectionRepo.get(it.connectionId) }
                if (conn == null) {
                    failure = appContext.getString(R.string.term_port_forward_missing)
                    state = SessionState.DISCONNECTED
                } else {
                    startSession(conn, null)
                }
            }
            arg == "local" -> viewModelScope.launch {
                startSession(Connection(nickname = appContext.getString(R.string.type_local), type = ConnectionType.LOCAL, port = 0), null)
            }
            else -> {
                failure = appContext.getString(R.string.term_unknown_args)
                state = SessionState.DISCONNECTED
            }
        }
    }

    /** Binds this view model to a live session and observes its state and title. */
    private fun attach(s: TermSession) {
        session = s
        lastCredentials = s.runtimeCredentials
        updateTarget(s.connection)
        viewModelScope.launch {
            s.state.collect { (st, msg) ->
                state = st
                stateMessage = msg
                when (st) {
                    SessionState.CONNECTING -> recordStatus(msg ?: appContext.getString(R.string.term_connecting))
                    SessionState.AUTHENTICATING -> recordStatus(msg ?: appContext.getString(R.string.term_authenticating))
                    SessionState.FAILED -> recordStatus(msg ?: appContext.getString(R.string.term_connect_failed))
                    SessionState.DISCONNECTED -> recordStatus(msg ?: appContext.getString(R.string.term_disconnected))
                    SessionState.CONNECTED -> Unit
                }
                if (st == SessionState.CONNECTED && title.isBlank()) title = s.connection.displayName
            }
        }
        viewModelScope.launch {
            s.title.collect { if (it.isNotBlank()) title = it }
        }
    }

    /** Updates title, transport label, and host label for a connection. */
    private fun updateTarget(conn: Connection) {
        title = conn.displayName
        connectionTypeLabel = when (conn.type) {
            ConnectionType.SSH -> "SSH"
            ConnectionType.MOSH -> "Mosh"
            ConnectionType.TELNET -> "Telnet"
            ConnectionType.LOCAL -> appContext.getString(R.string.type_local)
        }
        hostLabel = when (conn.type) {
            ConnectionType.LOCAL -> appContext.getString(R.string.type_local_device)
            else -> "${conn.address}:${conn.port}"
        }
    }

    /** Records de-duplicated connection progress text and updates [progress]. */
    private fun recordStatus(raw: String?) {
        val msg = raw?.trim().orEmpty()
        if (msg.isEmpty()) return
        progress = msg
        if (connectionLogs.lastOrNull() != msg) {
            connectionLogs = (connectionLogs + msg).takeLast(300)
        }
    }

    /** Records de-duplicated raw protocol log output without changing [progress]. */
    private fun recordRawOutput(raw: String?) {
        val msg = raw?.trim().orEmpty()
        if (msg.isEmpty()) return
        if (connectionLogs.lastOrNull() != msg) {
            connectionLogs = (connectionLogs + msg).takeLast(300)
        }
    }

    /**
     * Starts a session with a blocking UI prompter and attaches on success.
     *
     * Prompts for host keys, passwords, key passphrases, and keyboard-interactive challenges are
     * posted to the main thread as [PromptRequest] values and awaited on blocking threads;
     * entered secrets are cached for retry and optionally persisted after success.
     */
    private suspend fun startSession(conn: Connection, creds: IdentityCredentials?) {
        lastCredentials = creds
        state = SessionState.CONNECTING
        stateMessage = null
        failure = null
        connectionLogs = emptyList()
        updateTarget(conn)
        recordStatus(
            when (conn.type) {
                ConnectionType.LOCAL -> appContext.getString(R.string.term_starting_local_terminal)
                ConnectionType.MOSH -> appContext.getString(R.string.term_starting_mosh)
                else -> appContext.getString(R.string.term_connecting_address, conn.address, conn.port)
            },
        )
        val prompter = object : ConnectPrompter {
            override fun confirmHostKey(prompt: HostKeyPrompt): HostKeyAnswer {
                val d = CompletableDeferred<HostKeyAnswer>()
                mainHandler.post {
                    recordStatus(appContext.getString(R.string.term_wait_hostkey))
                    this@TerminalViewModel.prompt = PromptRequest.HostKey(prompt, d)
                }
                return runBlocking { d.await() }
            }

            override fun requestSecret(prompt: SecretPrompt): String? {
                val d = CompletableDeferred<String?>()
                mainHandler.post {
                    recordStatus(
                        when (prompt.kind) {
                            SecretKind.PASSWORD -> appContext.getString(R.string.term_wait_password)
                            SecretKind.KEY_PASSPHRASE -> appContext.getString(R.string.term_wait_passphrase)
                            else -> appContext.getString(R.string.term_wait_auth)
                        },
                    )
                    this@TerminalViewModel.prompt = PromptRequest.Secret(prompt, d)
                }
                val answer = runBlocking { d.await() }
                if (!answer.isNullOrEmpty()) rememberSecret(prompt.kind, answer, prompt.identityId)
                return answer
            }

            override fun requestKeyboardInteractive(name: String, instruction: String, prompt: String, echo: Boolean): String? {
                val d = CompletableDeferred<String?>()
                mainHandler.post {
                    recordStatus(appContext.getString(R.string.term_wait_auth))
                    this@TerminalViewModel.prompt = PromptRequest.KeyboardInteractive(name, instruction, prompt, echo, d)
                }
                val answer = runBlocking { d.await() }
                if (!answer.isNullOrEmpty() && !echo) rememberSecret(SecretKind.KEYBOARD_INTERACTIVE, answer, null)
                return answer
            }

            override fun onProgress(message: String) {
                mainHandler.post { recordStatus(message) }
            }

            override fun onDebugOutput(message: String) {
                mainHandler.post { recordRawOutput(message) }
            }

            override fun persistSecret(identityId: String?, kind: SecretKind, value: String) {
                if (identityId.isNullOrBlank()) return
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val identity = container.identityRepo.get(identityId) ?: return@launch
                        when (kind) {
                            SecretKind.PASSWORD -> container.identityRepo.save(identity, SecretEdit.Set(value))
                            SecretKind.KEY_PASSPHRASE -> {
                                val keyId = identity.sshKeyId
                                if (!keyId.isNullOrBlank()) container.sshKeyRepo.setPassphrase(keyId, value)
                                else container.identityRepo.save(identity, keyPassphrase = SecretEdit.Set(value))
                            }
                            else -> {}
                        }
                    } catch (_: Throwable) {}
                }
            }
        }
        try {
            val s = container.sessionManager.start(conn, 80, 24, prompter, creds)

            attach(s)
        } catch (e: Throwable) {
            failure = e.message ?: appContext.getString(R.string.term_connect_failed)
            state = SessionState.FAILED
        }
    }


    /** Caches a newly entered secret in memory for reconnect attempts. */
    private fun rememberSecret(kind: SecretKind, value: String, identityId: String?) {
        val base = lastCredentials
        lastCredentials = when (kind) {
            SecretKind.PASSWORD, SecretKind.KEYBOARD_INTERACTIVE -> base?.copy(password = value)
                ?: IdentityCredentials(
                    id = identityId ?: "",
                    nickname = "",
                    username = "",
                    password = value,
                    privateKey = null,
                    privateKeyPassphrase = null,
                )
            SecretKind.KEY_PASSPHRASE -> base?.copy(privateKeyPassphrase = value)
            else -> base
        }
    }

    /** Disconnects the attached session while keeping it available for review. */
    fun disconnect() {
        val key = session?.sessionKey ?: return
        container.sessionManager.disconnect(key)
    }

    /** Aborts an in-progress connection, removes the session, and clears it from the view model. */
    fun cancelConnect() {
        val cur = session
        if (cur != null) {
            container.sessionManager.disconnect(cur.sessionKey)
            container.sessionManager.remove(cur.sessionKey)
        }
        session = null
        state = SessionState.DISCONNECTED
    }

    /** Removes a finished session entry when leaving its screen. */
    fun dismissFinished() {
        val cur = session ?: return
        if (!cur.isRunning) {
            container.sessionManager.remove(cur.sessionKey)
        }
    }

    /** Replaces the current session with a fresh attempt using cached credentials. */
    fun reconnect() {
        val s = session ?: return
        val conn = s.connection
        val oldKey = s.sessionKey
        container.sessionManager.remove(oldKey)
        viewModelScope.launch { startSession(conn, lastCredentials) }
    }

    /**
     * Reloads enabled built-in and custom commands filtered for the active connection.
     *
     * Categories disabled in preferences are excluded, and only categories explicitly assigned to the
     * active connection are available. Connections with no assigned categories receive an empty
     * command list so the terminal menu shows that no commands or scripts are assigned.
     */
    fun refreshCommands() {
        viewModelScope.launch {
            val custom = container.snippetRepo.all()
            val customCategoryRows = container.snippetRepo.allCustomCategories()
            val settings = container.prefs.current()
            val assigned = session?.connection?.snippetCategories.orEmpty()
            customCategories = customCategoryRows
            val customEntries = custom.map { snippet ->
                CommandEntry(
                    id = snippet.id,
                    name = snippet.name,
                    content = snippet.content,
                    categoryId = snippet.categoryId,
                    description = snippet.description.ifBlank { null },
                    builtIn = false,
                )
            }
            val disabled = settings.disabledCommandCategories
            val availableCategories = CommandCatalog.combinedCategories(customCategoryRows)
            commandCategories = availableCategories.filter { category ->
                category.id in assigned && category.id !in disabled
            }
            val existingCategoryIds = availableCategories.mapTo(HashSet()) { it.id }
            commandEntries = (CommandCatalog.builtInEntries() + customEntries).filter { entry ->
                val categoryId = entry.categoryId
                when {
                    categoryId.isBlank() -> true
                    categoryId !in existingCategoryIds -> false
                    categoryId in disabled -> false
                    else -> categoryId in assigned
                }
            }
        }
    }

    /**
     * Sends a command or script to the session.
     *
     * Single-line commands are written directly. Scripts are encoded into the active shell and
     * sent as a hidden payload with terminal echo disabled, so script text does not mix
     * with command output. Echo is restored when the script finishes or is interrupted.
     */
    fun runCommand(entry: CommandEntry) {
        val s = session ?: return
        if (!entry.isScript) {
            s.transport.write(terminalBytes(entry.content.replace("\r\n", "\n") + "\n"))
            return
        }
        val normalized = entry.content.replace("\r\n", "\n").trimEnd('\n')
        if (entry.isPowerShellScript) {
            val encoded = Base64.getEncoder().encodeToString(normalized.toByteArray(Charsets.UTF_16LE))
            s.transport.write(terminalBytes("powershell -NoLogo -NoProfile -EncodedCommand $encoded\n"))
            return
        }
        val interpreter = scriptInterpreter(normalized)
        val encoded = Base64.getEncoder().encodeToString(normalized.toByteArray(Charsets.UTF_8))
        val evalFlag = when {
            interpreter.startsWith("python") -> "-c"
            interpreter in setOf("node", "nodejs", "perl", "ruby") -> "-e"
            else -> "-c"
        }
        val decode = "s=\$(printf '%s' \"\$b\" | base64 -d 2>/dev/null) || " +
            "s=\$(printf '%s' \"\$b\" | base64 -D 2>/dev/null)"
        val runPart = "trap 'stty echo; trap - INT' INT; $decode; " +
            "$interpreter $evalFlag \"\$s\"; stty echo; trap - INT"
        val chunks = encoded.chunked(1500)
        val scriptLines = buildList {
            if (chunks.size == 1) {
                add("b='${chunks[0]}'; $runPart")
            } else {
                add("b='${chunks[0]}'")
                chunks.drop(1).forEach { chunk -> add("b=\"\$b$chunk\"") }
                add(runPart)
            }
        }
        viewModelScope.launch {
            s.transport.write(terminalBytes("stty -echo 2>/dev/null; printf '\\033[1A\\033[2K\\r'\n"))
            delay(180)
            s.transport.write(terminalBytes(scriptLines.joinToString("\n") + "\n"))
        }
    }

    /** Converts LF text to CRLF bytes expected by interactive remote shells. */
    private fun terminalBytes(text: String): ByteArray =
        text.replace("\r\n", "\n").replace("\n", "\r").toByteArray(Charsets.UTF_8)
    }

/** Returns whether a script uses PowerShell based on its leading `#` header comment. */
private val CommandEntry.isPowerShellScript: Boolean
    get() = content.lineSequence().any { line ->
        val trimmed = line.trimStart()
        trimmed.startsWith("#") && trimmed.contains("PowerShell", ignoreCase = true)
    }

/** Extracts a safe interpreter name from a shebang, defaulting to bash. */
private fun scriptInterpreter(content: String): String {
    val first = content.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    if (!first.startsWith("#!")) return "bash"
    val tokens = first.removePrefix("#!").trim().split(Regex("\\s+"))
    val firstToken = tokens.firstOrNull().orEmpty()
    val candidate = if (firstToken.substringAfterLast('/') == "env") {
        tokens.drop(1).firstOrNull { !it.startsWith("-") }.orEmpty()
    } else {
        firstToken.substringAfterLast('/')
    }
    return candidate.takeIf { it.matches(Regex("[A-Za-z0-9._-]+")) } ?: "bash"
}

/**
 * Full-screen interactive terminal route.
 *
 * Shows a connection status/log screen until connected, then renders the terminal view with
 * the configurable extra-key bar, automatic per-connection port forwards, keep-screen-on and
 * volume/pinch font adjustments, hardware back handling, host-key/password/authentication
 * dialogs, leave options (run in background, disconnect, close), and a long-press menu for
 * copying/selecting/saving/sharing the transcript, pasting, running commands and scripts, and
 * clearing the screen. Text selection opens a dialog scrolled to the bottom with a Close button.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TerminalScreen(arg: String, onExit: () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val chinese = remember(configuration) { configuration.locales[0].language.startsWith("zh") }
    val container = (context.applicationContext as RiceApp).container
    val vm = containerViewModel(key = "terminal-$arg") { TerminalViewModel(it, arg) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { vm.ensureStarted() }

    val settings by container.prefs.settings.collectAsState(initial = null)
    val s = vm.session

    var terminalView by remember { mutableStateOf<TerminalView?>(null) }
    LaunchedEffect(vm.state, s?.sessionKey, terminalView) {
        if (vm.state == SessionState.CONNECTED && s != null && terminalView != null) {
            delay(150)
            terminalView?.showSoftKeyboard()
        }
    }
    var latchTick by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var snippetsOpen by remember { mutableStateOf(false) }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var exitDialog by remember { mutableStateOf(false) }
    var selectionText by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selectionPhase by remember { mutableIntStateOf(0) }
    var keepConnectedWhileHidden by remember { mutableStateOf(false) }
    var pendingTranscript by remember { mutableStateOf<String?>(null) }
    var shareText by remember { mutableStateOf<String?>(null) }
    var localFontSize by remember { mutableIntStateOf(-1) }
    var keyBarVisible by remember { mutableStateOf(true) }
    val effectiveFontSize = if (localFontSize > 0) localFontSize else (settings?.terminalFontSize ?: 8)
    val keyBarRow1 = remember(settings?.keyBarRow1) {
        KeyBarKeys.parse(settings?.keyBarRow1 ?: KeyBarKeys.DEFAULT_ROW1)
    }
    val keyBarRow2 = remember(settings?.keyBarRow2) {
        KeyBarKeys.parse(settings?.keyBarRow2 ?: KeyBarKeys.DEFAULT_ROW2)
    }

    val keepScreenOn = settings?.keepScreenOn ?: false
    val view = LocalView.current
    val window = (context as? android.app.Activity)?.window
    DisposableEffect(keepScreenOn) {
        val window = (context as? android.app.Activity)?.window
        if (keepScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            if (keepScreenOn) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val latestSettings = rememberUpdatedState(settings)
    DisposableEffect(Unit) {
        TerminalVolumeRouter.handler = { keyCode ->
            val cfg = latestSettings.value
            if (cfg?.volumeKeyFontSize != true) {
                false
            } else {
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_VOLUME_UP -> {
                        val base = if (localFontSize > 0) localFontSize else cfg.terminalFontSize
                        localFontSize = (base + 1).coerceAtMost(32)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        val base = if (localFontSize > 0) localFontSize else cfg.terminalFontSize
                        localFontSize = (base - 1).coerceAtLeast(4)
                        true
                    }
                    else -> false
                }
            }
        }
        onDispose { TerminalVolumeRouter.handler = null }
    }


    LaunchedEffect(vm.state, s) {
        val session = s ?: return@LaunchedEffect
        if (vm.state == SessionState.CONNECTED) {
            val failures = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                val forwards = try { container.portForwardRepo.all() } catch (_: Throwable) { emptyList() }
                for (f in forwards.filter { it.connectionId == session.connection.id }) {
                    if (!session.activeForwards.containsKey(f.id)) {
                        try {
                            session.activeForwards[f.id] = PortForwarder.start(session, f, container.context)
                        } catch (e: Throwable) {
                            android.util.Log.w("PortForward", "start failed for ${f.name}: ${e.message}", e)
                            failures.add("${f.name}: ${e.message}")
                        }
                    }
                }
            }
            failures.forEach { Toast.makeText(context, context.getString(R.string.term_forward_start_failed, it), Toast.LENGTH_SHORT).show() }
        }
    }


    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingTranscript
        pendingTranscript = null
        if (uri != null && text != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(context, context.getString(R.string.term_transcript_saved), Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                Toast.makeText(context, context.getString(R.string.term_save_failed, e.message), Toast.LENGTH_SHORT).show()
            }
        }
    }


    LaunchedEffect(shareText) {
        val text = shareText ?: return@LaunchedEffect
        shareText = null
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(send, context.getString(R.string.term_share_title)))
        } catch (e: Throwable) {
            Toast.makeText(context, context.getString(R.string.term_share_failed, e.message), Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = selecting) {
        terminalView?.cancelSelection()
        selecting = false
        selectionPhase = 0
    }

    BackHandler(enabled = !selecting && vm.state == SessionState.CONNECTED) {
        exitDialog = true
    }

    BackHandler(enabled = !selecting && vm.state != SessionState.CONNECTED) {
        if (vm.state == SessionState.CONNECTING || vm.state == SessionState.AUTHENTICATING) {
            vm.cancelConnect()
        } else {
            vm.dismissFinished()
        }
        onExit()
    }

    val topKeyboard = settings?.popupKeyboardPosition == 0
    val bottomKeyboard = settings?.popupKeyboardPosition == 1


    val appDark = isAppInDarkTheme(settings?.darkTheme ?: 0)
    val theme = TerminalTheme.byId(settings?.terminalTheme ?: TerminalTheme.DEFAULT_ID).resolve(appDark)
    DisposableEffect(theme.isDark) {
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !theme.isDark
            controller.isAppearanceLightNavigationBars = !theme.isDark
        }
        onDispose {
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !appDark
                controller.isAppearanceLightNavigationBars = !appDark
            }
        }
    }
    val imeVisible = WindowInsets.isImeVisible

    Box(Modifier.fillMaxSize().background(Color(theme.background))) {
        if (vm.state != SessionState.CONNECTED) {
            val statusMessage = when (vm.state) {
                SessionState.FAILED -> vm.failure ?: vm.stateMessage ?: stringResource(R.string.term_connect_failed)
                SessionState.DISCONNECTED -> vm.stateMessage ?: stringResource(R.string.term_disconnected)
                SessionState.CONNECTING -> vm.progress.ifBlank { stringResource(R.string.term_connecting) }
                SessionState.AUTHENTICATING -> vm.progress.ifBlank { stringResource(R.string.term_authenticating) }
                else -> ""
            }
            ConnectionStatusScreen(
                state = vm.state,
                hostLabel = vm.hostLabel,
                typeLabel = vm.connectionTypeLabel,
                message = statusMessage,
                logs = vm.connectionLogs,
                theme = theme,
                onReconnect = if (s != null) ({ vm.reconnect() }) else null,
                onCancel = if (vm.state == SessionState.CONNECTING || vm.state == SessionState.AUTHENTICATING) {
                    { vm.cancelConnect(); onExit() }
                } else null,
                onExit = {
                    vm.dismissFinished()
                    onExit()
                },
            )
        } else {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            if (topKeyboard && settings?.popupKeyboardPosition != 2 && keyBarVisible) {
                TerminalKeyBar(
                    theme = theme,
                    imeVisible = imeVisible,
                    terminalView = { terminalView },
                    latchVersion = latchTick,
                    row1 = keyBarRow1,
                    row2 = keyBarRow2,
                    hapticEnabled = settings?.keyBarHaptic ?: true,
                    onInvalidate = { latchTick++ },
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (s != null) {

                    val emu by s.emulatorFlow.collectAsState()
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            TerminalView(ctx).also { tv ->
                                tv.emulator = emu
                                tv.disableSecureKeyboard = settings?.disableSecureKeyboard ?: false
                                terminalView = tv
                                tv.onLatchChanged = { latchTick++ }
                                tv.onInput = { bytes -> s.transport.write(bytes) }
                                tv.onLongPress = { menuOpen = true; selectedCategoryId = null; vm.refreshCommands() }
                                tv.onSingleTap = { if (imeVisible) keyBarVisible = !keyBarVisible }
                                tv.onSelectionChanged = { active, phase ->
                                    selecting = active
                                    selectionPhase = phase
                                }
                                tv.onSelectionComplete = { text ->
                                    selecting = false
                                    selectionPhase = 0
                                    if (text.isNotEmpty()) {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
                                        Toast.makeText(ctx, ctx.getString(R.string.term_copied_chars, text.length), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        update = { tv ->
                            tv.emulator = emu
                            tv.onLatchChanged = { latchTick++ }
                            tv.terminalType = s.terminalType
                            tv.legacyBackspace = s.backspaceMode == com.rice.ssh.data.BackspaceMode.LEGACY
                            tv.onInput = { bytes -> s.transport.write(bytes) }


                            tv.onSingleTap = { if (imeVisible) keyBarVisible = !keyBarVisible }
                            val cfg = settings
                            tv.disableSecureKeyboard = cfg?.disableSecureKeyboard ?: false
                            tv.pinchZoomEnabled = cfg?.pinchZoomFontSize ?: false
                            tv.onPinchZoom = { factor ->
                                if (cfg?.pinchZoomFontSize == true) {
                                    val base = if (localFontSize > 0) localFontSize else (cfg.terminalFontSize)
                                    val next = if (factor > 1f) base + 1 else base - 1
                                    localFontSize = next.coerceIn(4, 32)
                                }
                            }
                            val density = tv.resources.displayMetrics.density
                            tv.applySettings(
                                fontPath = settings?.terminalFont ?: "",
                                fontSizeSp = effectiveFontSize,
                                marginPx = ((settings?.terminalMargin ?: 0) * density).toInt(),
                                newTheme = theme,
                                cursorStyle = settings?.cursorStyle ?: TerminalCursorStyle.BLOCK,
                                cursorBlink = settings?.cursorBlink ?: true,
                                lockCursorStyle = settings?.lockCursorStyle ?: false,
                            )
                        },
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.term_no_session), color = Color(theme.foreground))
                    }
                }
            }

            if (bottomKeyboard && settings?.popupKeyboardPosition != 2 && keyBarVisible) {
                TerminalKeyBar(
                    theme = theme,
                    imeVisible = imeVisible,
                    terminalView = { terminalView },
                    latchVersion = latchTick,
                    row1 = keyBarRow1,
                    row2 = keyBarRow2,
                    hapticEnabled = settings?.keyBarHaptic ?: true,
                    onInvalidate = { latchTick++ },
                )
            }
        }
        }
    }


    vm.prompt?.let { request ->
        when (request) {
            is PromptRequest.HostKey -> {
                val p = request.prompt
                RiceDialog(
                    icon = Icons.Default.Key,
                    title = stringResource(if (p.isChanged) R.string.term_hostkey_changed_warning else R.string.term_hostkey_confirm),
                    onDismissRequest = {},
                    confirmButton = {
                        TextButton(onClick = {
                            vm.prompt = null
                            request.deferred.complete(HostKeyAnswer.ACCEPT_AND_SAVE)
                        }) { Text(stringResource(R.string.term_accept_save)) }
                    },
                    dismissButton = {
                        Row {
                            TextButton(onClick = {
                                vm.prompt = null
                                request.deferred.complete(HostKeyAnswer.REJECT)
                            }) { Text(stringResource(R.string.term_reject)) }
                            TextButton(onClick = {
                                vm.prompt = null
                                request.deferred.complete(HostKeyAnswer.ACCEPT_ONCE)
                            }) { Text(stringResource(R.string.term_accept_once)) }
                        }
                    },
                ) {
                    Text(stringResource(R.string.term_host_info, "${p.hostname}:${p.port}"))
                    Text(stringResource(R.string.term_key_type, p.keyType))
                    Text(stringResource(R.string.term_fingerprint_sha, p.fingerprint), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    if (p.isChanged) {
                        Text(stringResource(R.string.term_old_fingerprint, p.oldFingerprint ?: stringResource(R.string.common_unknown)), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.term_hostkey_changed_desc), color = MaterialTheme.colorScheme.error)
                    } else {
                        Text(stringResource(R.string.term_hostkey_verify_desc), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            is PromptRequest.Secret -> {
                var value by remember(request) { mutableStateOf("") }
                RiceDialog(
                    icon = Icons.Default.Lock,
                    title = request.prompt.title,
                    onDismissRequest = {},
                    confirmButton = {
                        TextButton(onClick = {
                            vm.prompt = null
                            request.deferred.complete(value)
                        }) { Text(stringResource(R.string.common_ok)) }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            vm.prompt = null
                            request.deferred.complete(null)
                        }) { Text(stringResource(R.string.common_cancel)) }
                    },
                ) {
                    Text(request.prompt.message)
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = { Text(stringResource(if (request.prompt.kind == SecretKind.KEY_PASSPHRASE) R.string.term_passphrase_label else R.string.common_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            is PromptRequest.KeyboardInteractive -> {
                var value by remember(request) { mutableStateOf("") }
                RiceDialog(
                    icon = Icons.Default.Person,
                    title = request.name.ifBlank { stringResource(R.string.common_authentication) },
                    onDismissRequest = {},
                    confirmButton = {
                        TextButton(onClick = {
                            vm.prompt = null
                            request.deferred.complete(value)
                        }) { Text(stringResource(R.string.common_ok)) }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            vm.prompt = null
                            request.deferred.complete(null)
                        }) { Text(stringResource(R.string.common_cancel)) }
                    },
                ) {
                    if (request.instruction.isNotBlank()) Text(request.instruction)
                    Text(request.prompt)
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = { Text(stringResource(R.string.term_reply_label)) },
                        singleLine = true,
                        visualTransformation = if (request.echo) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }


    if (exitDialog) {
        RiceDialog(
            icon = Icons.Default.Logout,
            title = stringResource(R.string.term_leave_title),
            onDismissRequest = { exitDialog = false },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        exitDialog = false
                        s?.backgrounded = true
                        onExit()
                    }) { Text(stringResource(R.string.term_run_background)) }
                    TextButton(onClick = {
                        exitDialog = false
                        vm.disconnect()
                        onExit()
                    }) { Text(stringResource(R.string.term_disconnect), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { exitDialog = false }) { Text(stringResource(R.string.common_close)) }
                }
            },
        ) {
            Text(stringResource(R.string.term_leave_desc), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }


    if (menuOpen) {
        val terminalMenuTitle = stringResource(R.string.term_terminal_menu)
        val commandMenuTitle = stringResource(R.string.sn_title)
        val selectedCategoryForTitle = selectedCategoryId
        val dialogTitle = when {
            !snippetsOpen -> terminalMenuTitle
            selectedCategoryForTitle != null -> CommandCatalog.categoryName(selectedCategoryForTitle, chinese, vm.customCategories)
            else -> commandMenuTitle
        }
        RiceDialog(
            icon = if (snippetsOpen) Icons.Default.TextSnippet else Icons.Default.MoreVert,
            title = dialogTitle,
            onDismissRequest = { menuOpen = false; snippetsOpen = false; selectedCategoryId = null },
            confirmButton = {
                TextButton(onClick = { menuOpen = false; snippetsOpen = false; selectedCategoryId = null }) { Text(stringResource(R.string.common_close)) }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
            ) {
                if (!snippetsOpen) {
                    MenuAction(stringResource(R.string.term_copy_transcript), icon = Icons.Default.Description) {
                        val text = terminalView?.copyTranscript() ?: ""
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
                        Toast.makeText(context, context.getString(R.string.term_copied_transcript), Toast.LENGTH_SHORT).show()
                        menuOpen = false
                    }
                    MenuAction(stringResource(R.string.term_select_text_ellipsis), icon = Icons.Default.SelectAll) {
                        selectionText = terminalView?.copyTranscript() ?: ""
                        menuOpen = false
                    }
                    MenuAction(stringResource(R.string.term_paste), icon = Icons.Default.ContentPaste) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
                        if (text.isNotEmpty()) {
                            val emu = s?.emulator
                            val payload = if (emu?.bracketedPaste == true) "\u001b[200~$text\u001b[201~" else text
                            s?.transport?.write(payload.replace("\r\n", "\n").replace("\n", "\r").toByteArray(Charsets.UTF_8))
                        }
                        menuOpen = false
                    }
                    MenuAction(stringResource(R.string.sn_title), icon = Icons.Default.TextSnippet) {
                        snippetsOpen = true
                        selectedCategoryId = null
                    }
                    MenuAction(stringResource(R.string.term_save_transcript), icon = Icons.Default.Save) {
                        if (s != null && terminalView != null) {
                            pendingTranscript = terminalView?.copyTranscript() ?: ""
                            val safeName = (s.connection.displayName.ifBlank { context.getString(R.string.common_terminal) }).replace(Regex("[^A-Za-z0-9_\\-\\u4e00-\\u9fa5]"), "_")
                            saveLauncher.launch("$safeName.txt")
                        }
                        menuOpen = false
                    }
                    MenuAction(stringResource(R.string.term_share_title), icon = Icons.Default.Share) {
                        shareText = terminalView?.copyTranscript() ?: ""
                        menuOpen = false
                    }
                    MenuAction(stringResource(R.string.term_clear_screen), icon = Icons.Default.DeleteSweep) {
                        s?.emulator?.reset()
                        terminalView?.scrollToBottom()
                        menuOpen = false
                    }
                } else {
                    val activeCategoryId = selectedCategoryId
                    if (activeCategoryId == null) {
                        MenuAction(stringResource(R.string.common_return), icon = Icons.AutoMirrored.Filled.ArrowBack) {
                            snippetsOpen = false
                        }
                        val uncategorized = vm.commandEntries.filter { it.categoryId.isBlank() }
                        if (vm.commandCategories.isEmpty() && uncategorized.isEmpty()) {
                            CommandEmptyMessage(stringResource(R.string.cmd_none))
                        } else {
                            vm.commandCategories.forEach { category ->
                                val entries = vm.commandEntries.filter { it.categoryId == category.id }
                                Row(
                                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                        .clickable { selectedCategoryId = category.id }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            CommandCatalog.categoryName(category.id, chinese, vm.customCategories),
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            stringResource(R.string.cmd_category_counts, entries.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                                }
                            }
                            if (uncategorized.isNotEmpty()) {
                                CommandSectionLabel(CommandCatalog.categoryName("", chinese))
                                uncategorized.forEach { entry ->
                                    CommandMenuRow(entry = entry) {
                                        vm.runCommand(entry)
                                        snippetsOpen = false
                                        selectedCategoryId = null
                                        menuOpen = false
                                    }
                                }
                            }
                        }
                    } else {
                        MenuAction(stringResource(R.string.common_return), icon = Icons.AutoMirrored.Filled.ArrowBack) {
                            selectedCategoryId = null
                        }
                        val entries = vm.commandEntries.filter { it.categoryId == activeCategoryId }
                        if (entries.isEmpty()) {
                            CommandEmptyMessage(stringResource(R.string.cmd_none))
                        } else {
                            entries.forEach { entry ->
                                CommandMenuRow(entry = entry) {
                                    vm.runCommand(entry)
                                    snippetsOpen = false
                                    selectedCategoryId = null
                                    menuOpen = false
                                }
                            }
                        }
                    }
                }
            }
        }
    }


    val selectableContent = selectionText
    if (selectableContent != null) {
        RiceDialog(
            icon = Icons.Default.SelectAll,
            title = stringResource(R.string.term_select_text),
            onDismissRequest = { selectionText = null },
            confirmButton = {
                TextButton(onClick = { selectionText = null }) { Text(stringResource(R.string.common_close)) }
            },
        ) {
            if (selectableContent.isBlank()) {
                Text(
                    stringResource(R.string.term_no_selectable_text),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val displayContent = remember(selectableContent) {
                    selectableContent.lines()
                        .dropWhile { it.isBlank() }
                        .dropLastWhile { it.isBlank() }
                        .joinToString("\n")
                }
                val scrollState = rememberScrollState()
                LaunchedEffect(displayContent, scrollState.maxValue) {
                    if (scrollState.maxValue > 0) scrollState.scrollTo(scrollState.maxValue)
                }
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(scrollState),
                ) {
                    SelectionContainer {
                        Text(
                            displayContent,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}


@Composable
/** Section caption inside the command and script menu dialog. */
private fun CommandSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
    )
}

@Composable
/** Centered empty-state text inside the command menu dialog. */
private fun CommandEmptyMessage(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp),
        textAlign = TextAlign.Center,
    )
}

@Composable
/** Clickable command or script row shown inside the terminal menu dialog. */
private fun CommandMenuRow(
    entry: CommandEntry,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                entry.displayName.ifBlank { stringResource(R.string.sn_unnamed) },
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val description = entry.description?.takeIf { it.isNotBlank() }
            val fallbackPreview = entry.content.takeIf { !entry.isScript && description == null }?.takeIf { it.isNotBlank() }
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (fallbackPreview != null) {
                Text(
                    fallbackPreview,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
/** Clickable row inside the terminal menu dialog with optional icon and tint. */
private fun MenuAction(
    label: String,
    icon: ImageVector? = null,
    tint: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    val contentColor = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(label, style = MaterialTheme.typography.bodyLarge, color = contentColor)
    }
}

/**
 * Themed connection status screen showing progress or failure details and logs.
 *
 * Offers reconnect after failure or disconnect, cancel while connecting or authenticating,
 * and exit; keeps colors aligned with the active terminal theme.
 */
@Composable
private fun ConnectionStatusScreen(
    state: SessionState,
    hostLabel: String,
    typeLabel: String,
    message: String,
    logs: List<String>,
    theme: TerminalTheme,
    onReconnect: (() -> Unit)?,
    onCancel: (() -> Unit)?,
    onExit: () -> Unit,
) {
    val fg = Color(theme.foreground)
    val bg = Color(theme.background)
    val busy = state == SessionState.CONNECTING || state == SessionState.AUTHENTICATING
    val errorColor = Color(theme.resolve(1, theme.foreground))
    val primaryBg = lerp(bg, fg, if (theme.isDark) 0.16f else 0.12f)
    val hostLine = listOf(typeLabel, hostLabel).filter { it.isNotBlank() }.joinToString(" · ")
    Box(
        Modifier.fillMaxSize().background(bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    color = fg.copy(alpha = 0.82f),
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(46.dp),
                )
                Spacer(Modifier.height(22.dp))
                Text(
                    stringResource(if (state == SessionState.CONNECTING) R.string.term_connecting else R.string.term_authenticating),
                    color = fg.copy(alpha = 0.88f),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.Dns,
                        contentDescription = null,
                        tint = fg.copy(alpha = 0.5f),
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        hostLine,
                        color = fg.copy(alpha = 0.55f),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        message,
                        color = fg.copy(alpha = 0.45f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
                if (onCancel != null) {
                    Spacer(Modifier.height(20.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .border(BorderStroke(1.dp, fg.copy(alpha = 0.25f)), RoundedCornerShape(10.dp))
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(stringResource(R.string.term_connect_cancel), color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                Icon(
                    if (state == SessionState.FAILED) Icons.Default.ErrorOutline else Icons.Default.LinkOff,
                    contentDescription = null,
                    tint = errorColor,
                    modifier = Modifier.size(52.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(if (state == SessionState.FAILED) R.string.term_connect_failed else R.string.term_disconnected),
                    color = fg,
                    style = MaterialTheme.typography.headlineMedium,
                )
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        message,
                        color = fg.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    hostLine,
                    color = fg.copy(alpha = 0.5f),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onReconnect != null) {
                        Box(
                            Modifier
                                .background(primaryBg, RoundedCornerShape(10.dp))
                                .clickable(onClick = onReconnect)
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                        ) {
                            Text(stringResource(R.string.term_reconnect), color = fg, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Box(
                        Modifier
                            .border(BorderStroke(1.dp, fg.copy(alpha = 0.35f)), RoundedCornerShape(10.dp))
                            .clickable(onClick = onExit)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(stringResource(R.string.term_return), color = fg, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        if (logs.isNotEmpty()) {
            val logScroll = rememberScrollState()
            LaunchedEffect(logs.size) { logScroll.scrollTo(logScroll.maxValue) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .align(Alignment.BottomStart)
                    .verticalScroll(logScroll)
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                logs.takeLast(120).forEach { line ->
                    Text(
                        line,
                        color = fg.copy(alpha = 0.48f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}
