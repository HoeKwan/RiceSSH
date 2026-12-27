package com.rice.ssh.ssh

/**
 * Lifecycle state reported by a terminal transport.
 *
 * `CONNECTING` covers DNS, TCP, and SSH bootstrap; `AUTHENTICATING` covers credential exchanges;
 * terminal states are `DISCONNECTED` and `FAILED`.
 */
enum class SessionState { CONNECTING, AUTHENTICATING, CONNECTED, DISCONNECTED, FAILED }

/**
 * Callbacks through which a transport reports progress and terminal I/O.
 *
 * Implementations may be invoked from transport background threads; callers are responsible for
 * marshalling UI state updates to their main thread when needed.
 */
interface TransportListener {
    /** Reports a lifecycle state change with an optional user-facing detail message. */
    fun onState(state: SessionState, message: String? = null)
    /** Delivers decoded terminal bytes; only the first [length] bytes of [data] are valid. */
    fun onOutput(data: ByteArray, length: Int)
    /** Called once when the session becomes usable for input and output. */
    fun onConnected()
    /** Called when a live session closes, with an optional reason. */
    fun onDisconnected(reason: String?)
}

/**
 * Host-key verification request shown before accepting an unknown or changed server key.
 *
 * @property hostKey `host:port` identifier used for known-hosts lookup.
 * @property hostname Display host name.
 * @property port Target port.
 * @property keyType SSH key algorithm name.
 * @property fingerprint Newly presented fingerprint.
 * @property keyBlob Raw public key blob used for exact trust matching.
 * @property isChanged Whether a different key is already stored for this host.
 * @property oldFingerprint Previously trusted fingerprint when [isChanged] is true.
 */
data class HostKeyPrompt(

    val hostKey: String,
    val hostname: String,
    val port: Int,
    val keyType: String,
    val fingerprint: String,
    val keyBlob: ByteArray,

    val isChanged: Boolean,
    val oldFingerprint: String?,
)

/** Decision returned for a host-key prompt. */
enum class HostKeyAnswer { ACCEPT_ONCE, ACCEPT_AND_SAVE, REJECT }

/** Category of secret requested while connecting, used for prompting and optional persistence. */
enum class SecretKind { PASSWORD, KEY_PASSPHRASE, KEYBOARD_INTERACTIVE }

/**
 * Description of a credential prompt shown to the user during authentication.
 *
 * @property kind Secret category.
 * @property title Dialog title.
 * @property message Explanatory dialog text.
 * @property identityId Identity that may persist the entered secret, if any.
 */
data class SecretPrompt(
    val kind: SecretKind,
    val title: String,
    val message: String,
    val identityId: String? = null,
)

/**
 * Blocking UI bridge used by transports while a connection is being established.
 *
 * Methods are called from a transport worker thread and must block until the UI supplies an
 * answer. Progress and debug callbacks are informational and do not affect connection flow.
 */
interface ConnectPrompter {
    /** Prompts the user to trust, permanently save, or reject a host key. */
    fun confirmHostKey(prompt: HostKeyPrompt): HostKeyAnswer
    /** Requests a password or passphrase; null means the user cancelled. */
    fun requestSecret(prompt: SecretPrompt): String?

    /** Answers one keyboard-interactive challenge with optional echo; null cancels authentication. */
    fun requestKeyboardInteractive(name: String, instruction: String, prompt: String, echo: Boolean): String?
    /** Reports a user-visible connection progress message. */
    fun onProgress(message: String)

    /** Receives raw library or protocol log output while connecting. */
    fun onDebugOutput(message: String) {}

    /** Offers a newly entered secret for persistence after successful authentication. */
    fun persistSecret(identityId: String?, kind: SecretKind, value: String) {}
}

/**
 * Common contract for byte-stream terminal transports.
 *
 * A transport is created on the UI side, connects on a background thread, streams terminal bytes
 * through [listener], and can be disconnected idempotently. Implementations must not call
 * listener methods after [disconnect] completes unless they guard against races.
 */
interface Transport {
    /** Listener receiving state changes and terminal output. */
    var listener: TransportListener?


    /** Starts the connection and authentication flow using [prompter] for user interaction. */
    fun connect(prompter: ConnectPrompter)

    /** Sends user input bytes to the remote side. */
    fun write(data: ByteArray)
    /** Notifies the remote side of a terminal grid resize. */
    fun resize(cols: Int, rows: Int)
    /** Closes the transport and releases sockets or processes; safe to call repeatedly. */
    fun disconnect()


    /** Returns true while the transport is connected and not closed. */
    fun isConnected(): Boolean
}
