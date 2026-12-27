package com.rice.ssh.ssh

import android.content.Context
import android.util.Base64
import android.util.Log
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.Identity
import com.jcraft.jsch.IdentityRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Proxy
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory as JschSocketFactory
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import com.rice.ssh.data.HostKey as StoredHostKey
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Vector
import javax.net.SocketFactory

/**
 * Decrypted authentication credentials resolved for one connection attempt.
 *
 * @property id Identity identifier used for persistence callbacks and key naming.
 * @property nickname Display name shown in credential prompts.
 * @property username SSH login name.
 * @property password Plaintext password, if available.
 * @property privateKey Plaintext private key text, if configured.
 * @property privateKeyPassphrase Plaintext passphrase for [privateKey], if known.
 */
data class IdentityCredentials(
    val id: String,
    val nickname: String,
    val username: String,
    val password: String?,
    val privateKey: String?,
    val privateKeyPassphrase: String?,
)

/**
 * A host in an SSH connection chain.
 *
 * @property connection Target connection profile.
 * @property credentials Identity credentials for this hop, or null for jump hosts.
 * @property via Optional next jump-host endpoint forming the chain.
 */
data class SshEndpoint(
    val connection: Connection,
    val credentials: IdentityCredentials?,
    val via: SshEndpoint? = null,
)

/**
 * Persistence abstraction for trusted SSH host keys.
 *
 * Implementations are called synchronously from JSch connection threads; blocking database
 * bridges must keep the transaction short and must not touch the Android main thread.
 */
interface KnownHostStore {
    /** Returns the trusted key for a `host:port` identifier, or null when unknown. */
    fun find(hostKey: String): StoredHostKey?
    /** Stores a newly accepted host key. */
    fun save(hostKey: StoredHostKey)
}

/**
 * SSH2 transport implemented with the JSch library.
 *
 * Supports password, public-key, and keyboard-interactive authentication; recursive jump-host
 * chains through direct-tcpip proxy channels; host-key verification with change detection;
 * optional agent forwarding; a PTY shell channel with dynamic resize; and a one-shot exec
 * helper used by Mosh bootstrap. Network I/O runs on daemon threads and a single-thread write
 * executor so input and PTY resizes are serialized.
 *
 * @param endpoint Target connection, credentials, and optional jump-host chain.
 * @param terminalType TERM value requested for the shell PTY.
 * @param cols Initial terminal column count.
 * @param rows Initial terminal row count.
 * @param agentForwarding Whether to request SSH agent forwarding.
 * @param knownHostStore Trust store for known-host verification.
 * @param appContext Context used for localized messages.
 */
class SshTransport(
    private val endpoint: SshEndpoint,
    private val terminalType: String,
    private val cols: Int,
    private val rows: Int,
    private val agentForwarding: Boolean,
    private val knownHostStore: KnownHostStore,
    private val appContext: Context,
) : Transport {

    /** Receives state changes, terminal output, and disconnect events. */
    override var listener: TransportListener? = null

    private val target = endpoint.connection
    private var jsch: JSch? = null
    private var session: Session? = null
    private var channel: ChannelShell? = null
    private var outputStream: OutputStream? = null
    private var jumpSessions = mutableListOf<Session>()
    @Volatile private var closed = false
    @Volatile private var connected = false
    private var readerThread: Thread? = null
    private val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "ssh-io-${target.address}").apply { isDaemon = true }
    }

    @Volatile private var resolvedPassword: String? = null
    @Volatile private var prompter: ConnectPrompter? = null
    private var currentCols = cols.coerceAtLeast(2)
    private var currentRows = rows.coerceAtLeast(1)

    override fun isConnected(): Boolean = connected && !closed


    /** Returns the connected JSch session for port forwarding, or null before connect completes. */
    fun jschSession(): Session? = session

    /** Starts the asynchronous connection flow on a daemon thread. */
    override fun connect(prompter: ConnectPrompter) {
        this.prompter = prompter
        val t = Thread({ doConnect(prompter) }, "ssh-connect-${target.address}")
        t.isDaemon = true
        t.start()
    }

    /**
     * Connects the SSH chain, opens a PTY shell channel, and starts reading output.
     *
     * Reports connecting, authenticating, and connected states through [listener] and maps any
     * failure to a localized message before cleaning up sockets and sessions.
     */
    private fun doConnect(prompter: ConnectPrompter) {
        try {
            listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.transport_connecting_to, target.address))
            prompter.onProgress(appContext.getString(R.string.transport_connecting_to_port, target.address, target.port))
            val s = connectChain(endpoint, prompter)
            session = s
            if (closed) {
                s.disconnect()
                return
            }
            listener?.onState(SessionState.AUTHENTICATING, appContext.getString(R.string.transport_opening_shell))
            prompter.onProgress(appContext.getString(R.string.transport_starting_shell))
            val ch = s.openChannel("shell") as ChannelShell
            ch.setPtyType(terminalType, currentCols, currentRows, 0, 0)
            try {
                ch.setEnv("LANG", "en_US.UTF-8")
                ch.setEnv("LC_ALL", "en_US.UTF-8")
            } catch (_: Throwable) {
            }
            val credentials = endpoint.credentials
            if (agentForwarding && credentials != null && credentials.privateKey != null) {
                ch.setAgentForwarding(true)
            }
            outputStream = ch.outputStream
            val input = ch.inputStream
            channel = ch
            ch.connect(15000)
            connected = true
            listener?.onState(SessionState.CONNECTED, appContext.getString(R.string.transport_connected))
            listener?.onConnected()
            startReader(input)
        } catch (e: Throwable) {
            if (closed) return
            val message = mapError(e)
            Log.w(TAG, "SSH connection failed: ${e.javaClass.simpleName}: ${e.message}")
            connected = false
            listener?.onState(SessionState.FAILED, message)
            cleanup()
        }
    }



    /**
     * Runs a remote command without a PTY and returns its combined stdout and stderr.
     *
     * Used by [MoshTransport] to launch `mosh-server` and read the `MOSH CONNECT` line. The
     * temporary session and jump hosts are always cleaned up before returning or throwing.
     *
     * @param command Remote shell command to execute.
     * @param prompter UI bridge for host-key and credential prompts.
     * @return Combined stdout followed by stderr decoded as UTF-8.
     * @throws java.io.IOException When the exec channel fails with an empty JSch error message.
     */
    fun runExec(command: String, prompter: ConnectPrompter): String {
        this.prompter = prompter
        listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.transport_connecting_to, target.address))
        prompter.onProgress(appContext.getString(R.string.transport_connecting_to_port, target.address, target.port))
        try {
            val s = connectChain(endpoint, prompter)
            session = s
            val ch = s.openChannel("exec") as com.jcraft.jsch.ChannelExec
            ch.setCommand(command)
            val err = java.io.ByteArrayOutputStream()
            ch.setErrStream(err)
            val input = ch.inputStream
            ch.connect(15000)
            val out = input.readBytes().toString(Charsets.UTF_8)
            val deadline = System.currentTimeMillis() + 5000
            while (!ch.isClosed && System.currentTimeMillis() < deadline) Thread.sleep(50)
            val errText = err.toString(Charsets.UTF_8.name())
            try { ch.disconnect() } catch (_: Throwable) {}
            cleanup()
            return out + errText
        } catch (e: Throwable) {
            cleanup()
            if (e is JSchException && e.message.isNullOrBlank()) throw java.io.IOException(mapError(e), e)
            throw e
        }
    }

    /**
     * Builds and connects one SSH session, recursively connecting its jump host first.
     *
     * Configures JSch logging, strict host-key verification backed by [KnownHostStore], preferred
     * authentication order, keep-alive settings, identity loading, password state, interactive
     * user info, and an optional jump-host proxy. The returned session is not yet shell-capable;
     * callers open either a shell or exec channel on it.
     */
    private fun connectChain(ep: SshEndpoint, prompter: ConnectPrompter): Session {
        val conn = ep.connection
        val jschInstance = JSch()
        jschInstance.setInstanceLogger(object : com.jcraft.jsch.Logger {
            override fun isEnabled(level: Int): Boolean = level >= com.jcraft.jsch.Logger.DEBUG
            override fun log(level: Int, message: String?) {
                val msg = message?.trim().orEmpty()
                if (msg.isEmpty()) return
                Log.d(TAG, "jsch: $msg")
                if (!closed) prompter.onDebugOutput(msg)
            }
        })
        val creds = ep.credentials
        val username = creds?.username?.takeIf { it.isNotBlank() } ?: System.getProperty("user.name") ?: "root"
        val host = conn.address.substringBefore("://").substringBefore("/").trim()
        if (host.isEmpty()) throw JSchException("Invalid host")
        val port = if (conn.port > 0) conn.port else 22

        val s = jschInstance.getSession(username, host, port)
        weakAlgorithms(jschInstance)


        val hostKeyId = knownHostKeyId(host, port)
        jschInstance.hostKeyRepository = object : HostKeyRepository {
            override fun check(hostArg: String, key: ByteArray?): Int {
                if (key == null) return HostKeyRepository.NOT_INCLUDED
                val saved = knownHostStore.find(hostKeyId)
                val keyType = readKeyType(key)
                val fingerprint = fingerprint(key)
                if (saved != null && saved.blobBase64 == Base64.encodeToString(key, Base64.NO_WRAP)) {
                    return HostKeyRepository.OK
                }
                val isChanged = saved != null
                val answer = prompter.confirmHostKey(
                    HostKeyPrompt(
                        hostKey = hostKeyId,
                        hostname = host,
                        port = port,
                        keyType = keyType,
                        fingerprint = fingerprint,
                        keyBlob = key,
                        isChanged = isChanged,
                        oldFingerprint = saved?.fingerprint,
                    ),
                )
                return when (answer) {
                    HostKeyAnswer.ACCEPT_AND_SAVE -> {
                        knownHostStore.save(
                            StoredHostKey(
                                key = hostKeyId,
                                keyType = keyType,
                                fingerprint = fingerprint,
                                blobBase64 = Base64.encodeToString(key, Base64.NO_WRAP),
                                modified = System.currentTimeMillis(),
                            ),
                        )
                        HostKeyRepository.OK
                    }
                    HostKeyAnswer.ACCEPT_ONCE -> HostKeyRepository.OK
                    HostKeyAnswer.REJECT -> HostKeyRepository.NOT_INCLUDED
                }
            }

            override fun add(hostkey: HostKey?, userinfo: UserInfo?) {}
            override fun remove(host: String?, type: String?) {}
            override fun remove(host: String?, type: String?, key: ByteArray?) {}
            override fun getKnownHostsRepositoryID(): String = "ricessh"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("HashKnownHosts", "no")
        s.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password")
        try {
            s.setServerAliveInterval(60000)
            s.setServerAliveCountMax(3)
        } catch (_: Throwable) {
        }

        var identity: Identity? = null
        resolvedPassword = creds?.password

        if (creds != null && !creds.privateKey.isNullOrBlank()) {
            identity = loadIdentity(jschInstance, creds, prompter)
            if (identity != null) {
                if (agentForwarding) {
                    jschInstance.identityRepository = SingleIdentityRepository(identity)
                } else {
                    jschInstance.addIdentity(identity, null)
                }
            }
        }
        if (resolvedPassword != null) {
            s.setPassword(resolvedPassword)
        }
        val userInfo = SshUserInfo(ep, prompter)
        s.userInfo = userInfo


        if (ep.via != null) {
            prompter.onProgress(appContext.getString(R.string.transport_connecting_jump, ep.via.connection.address))
            val jumpSession = connectChain(ep.via, prompter)
            jumpSessions.add(jumpSession)
            s.setProxy(JumpHostProxy(jumpSession))
        }
        jsch = jschInstance
        s.connect(20000)
        return s
    }

    /** Reserved extension point for adjusting JSch algorithms; defaults are intentionally retained. */
    private fun weakAlgorithms(jschInstance: JSch) {

    }

    /**
     * Loads and decrypts a private key and wraps it as a JSch identity.
     *
     * Prompts for a passphrase only when the key is encrypted and no stored passphrase was
     * supplied. The returned identity exposes signing while keeping the key material in memory
     * only for the session lifetime.
     */
    private fun loadIdentity(jschInstance: JSch, creds: IdentityCredentials, prompter: ConnectPrompter): Identity? {
        val raw = creds.privateKey ?: return null
        val bytes = raw.trim().toByteArray(Charsets.UTF_8)
        val kp = try {
            KeyPair.load(jschInstance, bytes, null)
        } catch (e: Throwable) {
            throw JSchException("Invalid private key format: ${e.message}", e)
        }
        var pass = creds.privateKeyPassphrase
        if (kp.isEncrypted) {
            if (pass.isNullOrEmpty()) {
                pass = prompter.requestSecret(
                    SecretPrompt(
                        SecretKind.KEY_PASSPHRASE,
                        appContext.getString(R.string.term_passphrase_prompt_title),
                        appContext.getString(R.string.term_passphrase_prompt_msg, creds.nickname.ifBlank { creds.username }),
                        creds.id,
                    ),
                )
                if (pass == null) {
                    kp.dispose()
                    throw JSchException("Auth cancel")
                }
            }
            val ok = try {
                kp.decrypt(pass.toByteArray(Charsets.UTF_8))
            } catch (e: Throwable) {
                false
            }
            if (!ok) {
                kp.dispose()
                throw JSchException("Invalid passphrase for private key")
            }
        }
        return KeyIdentity(kp, "ricessh:${creds.id}")
    }

    /**
     * JSch [UserInfo] and keyboard-interactive bridge backed by [ConnectPrompter].
     *
     * Supplies cached password state, prompts for missing passwords, reports informational
     * messages as progress, and answers keyboard-interactive challenges either from a known
     * password or through the UI one prompt at a time.
     */
    private inner class SshUserInfo(private val ep: SshEndpoint, private val prompter: ConnectPrompter) : UserInfo, UIKeyboardInteractive {

        /** Returns null because key passphrases are handled during identity loading. */
        override fun getPassphrase(): String? = null

        /** Returns the currently cached password for JSch authentication. */
        override fun getPassword(): String? = resolvedPassword

        /** Requests a password from the UI when none is cached and caches it for the attempt. */
        override fun promptPassword(message: String?): Boolean {
            if (resolvedPassword != null) return false
            val password = prompter.requestSecret(
                SecretPrompt(
                    SecretKind.PASSWORD,
                    appContext.getString(R.string.term_password_required),
                    "${ep.credentials?.username ?: ""}@${ep.connection.address}: ${message ?: appContext.getString(R.string.term_enter_password)}",
                    ep.credentials?.id,
                ),
            )
            if (password == null) return false
            resolvedPassword = password
            ep.credentials?.id?.let { prompter.persistSecret(it, SecretKind.PASSWORD, password) }
            return true
        }

        /** Returns false because public-key passphrases are handled by [loadIdentity]. */
        override fun promptPassphrase(message: String?): Boolean = false

        /** Returns true for non-host-key confirmation prompts already covered by our flow. */
        override fun promptYesNo(message: String?): Boolean = true

        /** Forwards non-blank server messages as connection progress text. */
        override fun showMessage(message: String?) {
            if (!message.isNullOrBlank()) prompter.onProgress(message)
        }

        /**
         * Answers one or more keyboard-interactive prompts.
         *
         * Prompts mentioning password-related keywords reuse a cached password; all others are forwarded
         * to [ConnectPrompter.requestKeyboardInteractive]. Returning null cancels authentication.
         */
        override fun promptKeyboardInteractive(
            destination: String?,
            name: String?,
            instruction: String?,
            prompt: Array<out String>?,
            echo: BooleanArray?,
        ): Array<String>? {
            if (prompt == null || prompt.isEmpty()) return emptyArray()
            val answers = Array(prompt.size) { "" }
            for (i in prompt.indices) {
                val question = prompt[i]
                val lower = question.lowercase()
                val stored = resolvedPassword
                if (stored != null && (lower.contains("password") || lower.contains("密码"))) {
                    answers[i] = stored
                } else {
                    val answer = prompter.requestKeyboardInteractive(
                        name ?: appContext.getString(R.string.ssh_keyboard_interactive),
                        instruction ?: "",
                        question,
                        echo?.getOrNull(i) ?: true,
                    ) ?: return null
                    answers[i] = answer
                }
            }
            return answers
        }
    }

    /** Starts a daemon thread that copies shell output bytes to the listener until EOF or close. */
    private fun startReader(input: InputStream) {
        val thread = Thread({
            val buffer = ByteArray(16384)
            try {
                while (!closed) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n > 0) listener?.onOutput(buffer.copyOf(n), n)
                }
                if (!closed) {
                    connected = false
                    listener?.onDisconnected(null)
                }
            } catch (e: Throwable) {
                if (!closed) {
                    connected = false
                    listener?.onDisconnected(e.message)
                }
            }
        }, "ssh-reader-${target.address}")
        thread.isDaemon = true
        readerThread = thread
        thread.start()
    }

    /** Queues input bytes on the serialized I/O executor and writes them to the shell channel. */
    override fun write(data: ByteArray) {
        if (closed || data.isEmpty()) return
        try {
            ioExecutor.execute {
                val out = outputStream ?: return@execute
                try {
                    synchronized(this) {
                        out.write(data)
                        out.flush()
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "write failed: ${e.message}")
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    /** Queues a PTY window-size update on the serialized I/O executor. */
    override fun resize(cols: Int, rows: Int) {
        currentCols = cols.coerceAtLeast(2)
        currentRows = rows.coerceAtLeast(1)
        if (closed) return
        try {
            ioExecutor.execute {
                val ch = channel ?: return@execute
                try {
                    if (ch.isConnected) ch.setPtySize(currentCols, currentRows, 0, 0)
                } catch (_: Throwable) {
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    /** Marks the transport closed and schedules session cleanup on the I/O executor. */
    override fun disconnect() {
        if (closed) return
        closed = true
        try {
            ioExecutor.execute { cleanup() }
            ioExecutor.shutdown()
        } catch (_: Throwable) {
            cleanup()
        }
    }

    /** Disconnects the shell, primary session, and every jump session and clears references. */
    private fun cleanup() {
        connected = false
        outputStream = null
        try { channel?.disconnect() } catch (_: Throwable) {}
        try { session?.disconnect() } catch (_: Throwable) {}
        jumpSessions.forEach { try { it.disconnect() } catch (_: Throwable) {} }
        jumpSessions.clear()
        channel = null
        session = null
    }

    /** Translates JSch and Java network exceptions into localized user-facing messages. */
    private fun mapError(e: Throwable): String {
        val msg = e.message ?: ""
        return when {
            msg.contains("Auth fail", true) || msg.contains("Auth cancel", true) -> appContext.getString(R.string.ssh_auth_failed)
            msg.contains("reject HostKey", true) || msg.contains("HostKey has been changed", true) -> appContext.getString(R.string.ssh_hostkey_rejected)
            msg.contains("Invalid passphrase", true) -> appContext.getString(R.string.ssh_invalid_passphrase)
            msg.contains("Invalid private key", true) -> appContext.getString(R.string.ssh_invalid_key_format)
            msg.contains("Invalid host", true) -> appContext.getString(R.string.ssh_invalid_host)
            e is UnknownHostException || msg.contains("UnknownHost", true) -> appContext.getString(R.string.ssh_could_not_resolve, target.address)
            e is ConnectException || msg.contains("Connection refused", true) -> appContext.getString(R.string.ssh_connection_refused, target.address, target.port)
            e is NoRouteToHostException -> appContext.getString(R.string.ssh_no_route)
            e is SocketTimeoutException || msg.contains("timed out", true) || msg.contains("timeout", true) -> appContext.getString(R.string.ssh_connection_timeout)
            msg.contains("connection is closed", true) -> appContext.getString(R.string.ssh_connection_closed)
            msg.contains("Algorithm negotiation fail", true) -> appContext.getString(R.string.ssh_algorithm_failed)
            msg.contains("invalid server's version", true) -> appContext.getString(R.string.ssh_not_ssh_server)
            else -> msg.ifBlank { e.javaClass.simpleName }
        }
    }

    /** Constants and static SSH key helper functions. */
    companion object {
        /** Logcat tag. */
        private const val TAG = "SshTransport"

        /** Builds the normalized lowercase `host:port` key used for trust storage and lookup. */
        fun knownHostKeyId(host: String, port: Int): String = "${host.lowercase()}:$port"

        /** Reads the length-prefixed algorithm name from an SSH public-key blob. */
        fun readKeyType(blob: ByteArray): String {
            if (blob.size < 4) return "unknown"
            val len = ((blob[0].toInt() and 0xFF) shl 24) or ((blob[1].toInt() and 0xFF) shl 16) or
                ((blob[2].toInt() and 0xFF) shl 8) or (blob[3].toInt() and 0xFF)
            if (len <= 0 || len > blob.size - 4) return "unknown"
            return String(blob, 4, len, Charsets.US_ASCII)
        }


        /** Computes the OpenSSH-style SHA256 fingerprint without Base64 padding. */
        fun fingerprint(blob: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(blob)
            return "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP or Base64.NO_PADDING)
        }


        /** Computes a colon-separated lowercase MD5 fingerprint for display alongside SHA256. */
        fun md5Fingerprint(blob: ByteArray): String {
            val digest = MessageDigest.getInstance("MD5").digest(blob)
            return digest.joinToString(":") { "%02x".format(it) }
        }
    }
}

/** JSch identity backed directly by a decrypted JSch [KeyPair]. */
private class KeyIdentity(private val keyPair: KeyPair, private val name: String) : Identity {
    /** Reports success because the key is already decrypted. */
    override fun setPassphrase(passphrase: ByteArray?): Boolean = true
    /** Returns the raw SSH public-key blob. */
    override fun getPublicKeyBlob(): ByteArray = keyPair.publicKeyBlob
    /** Signs data with the key pair default algorithm. */
    override fun getSignature(data: ByteArray): ByteArray? = keyPair.getSignature(data)
    /** Signs data with an explicitly requested algorithm when provided. */
    override fun getSignature(data: ByteArray, alg: String?): ByteArray? =
        if (alg != null) keyPair.getSignature(data, alg) else keyPair.getSignature(data)
    /** Returns the SSH algorithm name of the key. */
    override fun getAlgName(): String = keyPair.keyTypeString
    /** Returns the stable identity display name. */
    override fun getName(): String = name
    /** Returns false because decryption happened before this identity was created. */
    override fun isEncrypted(): Boolean = false
    /** Disposes native key-pair resources. */
    override fun clear() {
        keyPair.dispose()
    }
}

/** Immutable in-memory identity repository exposing exactly one authenticating key for agent forwarding. */
private class SingleIdentityRepository(private val identity: Identity) : IdentityRepository {
    private val list = Vector<Identity>().apply { add(identity) }
    /** Returns the repository display name. */
    override fun getName(): String = "ricessh-agent"
    /** Reports the repository as running so JSch exposes identities to the remote agent. */
    override fun getStatus(): Int = IdentityRepository.RUNNING
    /** Returns the single identity list. */
    override fun getIdentities(): Vector<Identity> = list
    /** Rejects adding identities; this repository is fixed for one session. */
    override fun add(identity: ByteArray?): Boolean = false
    /** Rejects removing identities. */
    override fun remove(identity: ByteArray?): Boolean = false
    /** Ignores clear requests to preserve the authenticating identity. */
    override fun removeAll() {}
}

/**
 * JSch [Proxy] that tunnels a target session through direct-tcpip channels on a jump session.
 *
 * The proxy opens one direct-tcpip channel per connection attempt and exposes its streams as
 * the target session transport. Java socket access is intentionally unsupported.
 */
class JumpHostProxy(private val jumpSession: Session) : Proxy {
    private var channel: ChannelDirectTCPIP? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    /**
     * Opens a direct-tcpip channel to [host] and [port] through the jump session.
     *
     * Channel streams are obtained before connecting so early remote data is not dropped.
     */
    override fun connect(socketFactory: JschSocketFactory?, host: String?, port: Int, timeout: Int) {
        val ch = jumpSession.openChannel("direct-tcpip") as ChannelDirectTCPIP
        ch.setHost(host)
        ch.setPort(port)
        ch.setOrgIPAddress("127.0.0.1")
        ch.setOrgPort(0)


        input = ch.inputStream
        output = ch.outputStream
        ch.connect(if (timeout > 0) timeout else 15000)
        channel = ch
    }

    /** Returns the connected jump channel input stream. */
    override fun getInputStream(): InputStream {
        return input ?: throw IllegalStateException("Jump channel not connected")
    }

    /** Returns the connected jump channel output stream. */
    override fun getOutputStream(): OutputStream {
        return output ?: throw IllegalStateException("Jump channel not connected")
    }

    /** Returns null because the proxy is stream-based rather than socket-based. */
    override fun getSocket(): Socket? = null

    /** Closes streams and disconnects the jump channel. */
    override fun close() {
        try { input?.close() } catch (_: Throwable) {}
        try { output?.close() } catch (_: Throwable) {}
        try { channel?.disconnect() } catch (_: Throwable) {}
        input = null
        output = null
        channel = null
    }
}
