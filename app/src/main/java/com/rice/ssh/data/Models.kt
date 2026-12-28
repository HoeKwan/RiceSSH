package com.rice.ssh.data

import java.util.UUID

/**
 * Transport protocol used to reach a target.
 *
 * Each entry carries a stable storage integer, URI scheme, display label, and default TCP port.
 * The storage integer is persisted in Room and must remain stable across releases.
 *
 * @property storage Stable integer persisted in the database.
 * @property scheme URI scheme used in connection URLs.
 * @property label Human-readable transport name.
 * @property defaultPort Default port used when the user omits one.
 */
enum class ConnectionType(val storage: Int, val scheme: String, val label: String, val defaultPort: Int) {
    /** Secure Shell over TCP. */
    SSH(0, "ssh", "SSH", 22),
    /** Mosh session bootstrapped over SSH. */
    MOSH(1, "mosh", "Mosh", 22),
    /** Local device shell without a network connection. */
    LOCAL(2, "local", "Local", 0),
    /** Plain Telnet over TCP. */
    TELNET(3, "telnet", "Telnet", 23);

    companion object {
        /** Maps a persisted storage value back to a transport, defaulting to [SSH] for unknown values. */
        fun fromStorage(value: Int): ConnectionType = entries.firstOrNull { it.storage == value } ?: SSH
    }
}

/**
 * Backspace byte sent by the terminal when the user presses Backspace.
 *
 * @property storage Stable integer persisted in the database.
 */
enum class BackspaceMode(val storage: Int) {
    /** `DEFAULT` sends DEL (`0x7F`); `LEGACY` sends `^H` (`0x08`). */
    DEFAULT(0), LEGACY(1);

    companion object {
        /** Maps a persisted value to a backspace mode, defaulting to [DEFAULT]. */
        fun fromStorage(value: Int): BackspaceMode = entries.firstOrNull { it.storage == value } ?: DEFAULT
    }
}

/**
 * Direction and protocol of an SSH port forward.
 *
 * @property storage Stable integer persisted in the database.
 */
enum class ForwardMode(val storage: Int) {
    /** Local listener, remote listener, and dynamic SOCKS5 proxy modes. */
    LOCAL(0), REMOTE(1), SOCKS(2);

    companion object {
        /** Maps a persisted value to a forward mode, defaulting to [LOCAL]. */
        fun fromStorage(value: Int): ForwardMode = entries.firstOrNull { it.storage == value } ?: LOCAL
    }
}

/**
 * Saved connection profile.
 *
 * Secrets are not stored here; an optional [identityId] references an [Identity] and [viaId]
 * references another connection that acts as a jump host. [snippetId] may reference a script to
 * execute after connecting, and [moshCommand] overrides the global Mosh launch command.
 *
 * @property id Stable UUID primary key.
 * @property nickname User-defined display name, or blank to fall back to the address.
 * @property address Host name or IP address; empty for local connections.
 * @property port TCP port used by SSH, Mosh, or Telnet.
 * @property type Transport protocol.
 * @property identityId Optional identity providing authentication credentials.
 * @property viaId Optional saved connection used as a jump host chain.
 * @property snippetId Optional script executed after a session connects.
 * @property moshCommand Optional per-connection mosh-server command override.
 * @property backspaceMode Backspace byte convention for this connection.
 * @property modified Last modification time in epoch milliseconds for sync merging.
 * @property created Creation time in epoch milliseconds for recently-added sorting.
 * @property sortOrder Custom display position for manual drag sorting.
 * @property snippetCategories Category identifiers assigned to this connection for the terminal
 *   command and script menu. An empty set means no categories are assigned and the menu is empty.
 */
data class Connection(
    val id: String = UUID.randomUUID().toString(),
    val nickname: String = "",
    val address: String = "",
    val port: Int = 22,
    val type: ConnectionType = ConnectionType.SSH,
    val identityId: String? = null,
    val viaId: String? = null,
    val snippetId: String? = null,
    val moshCommand: String? = null,
    val backspaceMode: BackspaceMode = BackspaceMode.DEFAULT,
    val modified: Long = 0L,
    val created: Long = 0L,
    val sortOrder: Int = 0,
    val snippetCategories: Set<String> = emptySet(),
) {
    /** Returns the nickname, then address, then a transport-specific fallback for display. */
    val displayName: String
        get() = nickname.ifBlank { address.ifBlank { if (type == ConnectionType.LOCAL) "localhost" else "?" } }
}

/**
 * Named folder used to organise saved connections.
 *
 * @property id Stable UUID primary key.
 * @property name User-visible folder name.
 * @property modified Last modification time in epoch milliseconds.
 * @property created Creation time in epoch milliseconds for recently-added sorting.
 * @property sortOrder Custom display position for manual drag sorting.
 */
data class ConnectionGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val modified: Long = 0L,
    val created: Long = 0L,
    val sortOrder: Int = 0,
)

/**
 * Authentication profile used by one or more connections.
 *
 * Password and private-key fields may hold locally encrypted ciphertext. An identity can either
 * embed a key directly or reference a reusable [SshKey] through [sshKeyId].
 *
 * @property id Stable UUID primary key.
 * @property nickname User-defined profile name.
 * @property username Login name sent to remote hosts.
 * @property password Encrypted password or null when password auth is unused.
 * @property privateKey Encrypted inline private key or null.
 * @property privateKeyPassword Encrypted passphrase for the inline private key.
 * @property sshKeyId Optional reference to a reusable SSH key record.
 * @property snippetId Optional script identifier associated with the identity.
 * @property passUpdated Timestamp of the last password change.
 * @property keyUpdated Timestamp of the last private-key change.
 * @property modified Last modification time in epoch milliseconds.
 */
data class Identity(
    val id: String = UUID.randomUUID().toString(),
    val nickname: String = "",
    val username: String = "",

    val password: String? = null,

    val privateKey: String? = null,

    val privateKeyPassword: String? = null,

    val sshKeyId: String? = null,
    val snippetId: String? = null,
    val passUpdated: Long = 0L,
    val keyUpdated: Long = 0L,
    val modified: Long = 0L,
) {
    /** Returns the nickname, falling back to the username when unnamed. */
    val displayName: String get() = nickname.ifBlank { username }
    /** Whether a password is present for this identity. */
    val hasPassword: Boolean get() = !password.isNullOrEmpty()
    /** Whether an inline private key or referenced SSH key is present. */
    val hasPrivateKey: Boolean get() = !privateKey.isNullOrEmpty() || !sshKeyId.isNullOrBlank()
}

/**
 * Reusable SSH key pair stored in the key repository.
 *
 * Public material is available in plaintext for display and export; private material and its
 * passphrase are encrypted at rest when non-null.
 *
 * @property id Stable UUID primary key.
 * @property name User-visible key name.
 * @property algorithm Key algorithm such as Ed25519 or RSA.
 * @property bits Key size in bits, or zero when not applicable.
 * @property fingerprint OpenSSH-style fingerprint used for identification.
 * @property publicKey OpenSSH public key line.
 * @property privateKey Encrypted OpenSSH private key text, if retained.
 * @property passphrase Encrypted private-key passphrase, if any.
 * @property encrypted Whether the private key is protected by a passphrase.
 * @property modified Last modification time in epoch milliseconds.
 */
data class SshKey(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val algorithm: String = "",
    val bits: Int = 0,
    val fingerprint: String = "",

    val publicKey: String = "",

    val privateKey: String? = null,

    val passphrase: String? = null,
    val encrypted: Boolean = false,
    val modified: Long = 0L,
) {}

/**
 * User-created reusable command or script.
 *
 * Built-in catalog entries live in [CommandCatalog] and are not stored in the database. Custom
 * snippets always belong to a category so the library can group, filter, and enable/disable them
 * consistently with built-in entries.
 *
 * @property id Stable UUID primary key.
 * @property name User-visible command or script name.
 * @property content Shell text inserted or executed in a session.
 * @property categoryId Identifier of the owning category, or blank when uncategorized.
 * @property kind Whether the custom entry is treated as a command or a script.
 * @property modified Last modification time in epoch milliseconds.
 */
data class Snippet(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val content: String = "",
    val categoryId: String = UNCATEGORIZED_COMMAND_CATEGORY_ID,
    val kind: CommandKind = CommandKind.COMMAND,
    val modified: Long = 0L,
) {
    /** Returns the name, or the script body when the name is blank. */
    val displayName: String get() = name.ifBlank { content }
}

/**
 * Saved SSH port-forwarding rule bound to a connection.
 *
 * @property id Stable UUID primary key.
 * @property name User-visible rule name.
 * @property connectionId Connection that supplies the SSH transport.
 * @property mode Local, remote, or SOCKS forwarding direction.
 * @property host Target host for local forwards or bind host for remote forwards.
 * @property localPort Port opened on the local device.
 * @property remotePort Port reached on the remote side or target host.
 * @property modified Last modification time in epoch milliseconds.
 */
data class PortForward(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val connectionId: String = "",
    val mode: ForwardMode = ForwardMode.LOCAL,
    val host: String = "127.0.0.1",
    val localPort: Int = 0,
    val remotePort: Int = 0,
    val modified: Long = 0L,
) {}

/**
 * Trusted SSH host key recorded after user verification.
 *
 * @property key `host:port` lookup key.
 * @property keyType SSH key algorithm name.
 * @property fingerprint Human-readable host-key fingerprint.
 * @property blobBase64 Base64-encoded public key blob used for exact matching.
 * @property modified Last modification time in epoch milliseconds.
 */
data class HostKey(
    val key: String,
    val keyType: String,
    val fingerprint: String,
    val blobBase64: String,
    val modified: Long,
)

/**
 * Per-connection usage counter used for sorting frequent hosts.
 *
 * @property id Stable record identifier.
 * @property connectionId Connection whose counter is tracked.
 * @property count Number of completed connection attempts.
 * @property lastConnected Timestamp of the most recent successful connection in epoch milliseconds.
 */
data class ConnectionCounter(
    val id: String = UUID.randomUUID().toString(),
    val connectionId: String,
    val count: Int = 0,
    val lastConnected: Long = 0L,
)

/** Encodes category identifiers into the comma-separated form stored on connection rows. */
fun encodeCommandCategoryIds(ids: Set<String>): String = ids
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .distinct()
    .sorted()
    .joinToString(",")

/** Decodes comma-separated connection category identifiers, ignoring blank entries. */
fun decodeCommandCategoryIds(value: String): Set<String> = value
    .split(',')
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .toSet()
