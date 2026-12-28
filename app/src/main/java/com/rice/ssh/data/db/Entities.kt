package com.rice.ssh.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room persistence model for a saved connection.
 *
 * Enum values are stored as their stable integer codes so database rows remain independent of
 * enum declaration order.
 *
 * @property id Stable UUID primary key.
 * @property nickname User-defined or fallback display name.
 * @property address Host name or IP address.
 * @property port TCP port number.
 * @property type [com.rice.ssh.data.ConnectionType] storage code.
 * @property identityId Optional identity reference.
 * @property viaId Optional jump-host connection reference.
 * @property snippetId Optional post-connect script reference.
 * @property moshCommand Optional Mosh server command override.
 * @property backspaceMode [com.rice.ssh.data.BackspaceMode] storage code.
 * @property modified Last modification timestamp for sync.
 * @property created Creation timestamp used for recently-added sorting.
 * @property sortOrder User-defined position used for custom sorting.
 * @property snippetCategories Comma-separated category identifiers assigned to the connection.
 */
@Entity(tableName = "connections")
data class ConnectionEntity(
    @PrimaryKey val id: String,
    val nickname: String,
    val address: String,
    val port: Int,
    val type: Int,
    val identityId: String?,
    val viaId: String?,
    val snippetId: String?,
    val moshCommand: String?,
    val backspaceMode: Int,
    val modified: Long,
    val created: Long = 0L,
    val sortOrder: Int = 0,
    val snippetCategories: String = "",
)

/**
 * Room persistence model for a connection folder.
 *
 * @property id Stable UUID primary key.
 * @property name Folder display name.
 * @property modified Last modification timestamp for sync.
 * @property created Creation timestamp used for recently-added sorting.
 * @property sortOrder User-defined position used for custom sorting.
 */
@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val modified: Long,
    val created: Long = 0L,
    val sortOrder: Int = 0,
)

/**
 * Room join row assigning a connection to a group.
 *
 * The composite key of [connectionId] and [groupId] prevents duplicate membership rows.
 *
 * @property connectionId Connection identifier.
 * @property groupId Group identifier.
 */
@Entity(tableName = "group_memberships", primaryKeys = ["connectionId", "groupId"])
data class MembershipEntity(
    val connectionId: String,
    val groupId: String,
)

/**
 * Room persistence model for an authentication identity.
 *
 * Secret columns contain ciphertext produced by CryptoManager and never plaintext.
 *
 * @property id Stable UUID primary key.
 * @property nickname Profile display name.
 * @property username Login name.
 * @property password Encrypted password ciphertext.
 * @property privateKey Encrypted inline private-key ciphertext.
 * @property privateKeyPassword Encrypted inline key passphrase ciphertext.
 * @property snippetId Optional script reference.
 * @property sshKeyId Optional reusable SSH key reference.
 * @property passUpdated Timestamp of the last password change.
 * @property keyUpdated Timestamp of the last key change.
 * @property modified Last modification timestamp for sync.
 */
@Entity(tableName = "identities")
data class IdentityEntity(
    @PrimaryKey val id: String,
    val nickname: String,
    val username: String,
    val password: String?,
    val privateKey: String?,
    val privateKeyPassword: String?,
    val snippetId: String?,
    val sshKeyId: String? = null,
    val passUpdated: Long,
    val keyUpdated: Long,
    val modified: Long,
)

/**
 * Room persistence model for a reusable SSH key pair.
 *
 * @property id Stable UUID primary key.
 * @property name Key display name.
 * @property algorithm Key algorithm.
 * @property bits Key size in bits.
 * @property fingerprint OpenSSH fingerprint.
 * @property publicKey OpenSSH public key text.
 * @property privateKey Encrypted private-key text.
 * @property passphrase Encrypted passphrase text.
 * @property encrypted Whether a passphrase protects the key.
 * @property modified Last modification timestamp for sync.
 */
@Entity(tableName = "ssh_keys")
data class SshKeyEntity(
    @PrimaryKey val id: String,
    val name: String,
    val algorithm: String,
    val bits: Int,
    val fingerprint: String,
    val publicKey: String,
    val privateKey: String?,
    val passphrase: String?,
    val encrypted: Boolean,
    val modified: Long,
)

/**
 * Room persistence model for a user-created reusable command or script.
 *
 * Built-in commands live in [com.rice.ssh.data.CommandCatalog]; this table only stores custom
 * entries. Uncategorized entries store a blank category identifier.
 *
 * @property id Stable UUID primary key.
 * @property name Command or script display name.
 * @property content Command or script body.
 * @property categoryId Owning category identifier, or blank when uncategorized.
 * @property kind Persisted [com.rice.ssh.data.CommandKind] integer.
 * @property modified Last modification timestamp for sync.
 */
@Entity(tableName = "snippets")
data class SnippetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val content: String,
    val categoryId: String = com.rice.ssh.data.UNCATEGORIZED_COMMAND_CATEGORY_ID,
    val kind: Int = 0,
    val modified: Long,
)

/**
 * Room persistence model for a user-created command category.
 *
 * Built-in categories are defined in [com.rice.ssh.data.CommandCatalog] and never stored here.
 *
 * @property id Stable UUID primary key.
 * @property name User-visible category name.
 * @property sortOrder User-defined ordering position.
 * @property modified Last modification timestamp for sync.
 */
@Entity(tableName = "command_categories")
data class CommandCategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sortOrder: Int = 0,
    val modified: Long = 0L,
)

/**
 * Room persistence model for an SSH port-forward rule.
 *
 * @property id Stable UUID primary key.
 * @property name Rule display name.
 * @property connectionId Owning connection identifier.
 * @property mode [com.rice.ssh.data.ForwardMode] storage code.
 * @property host Target or bind host.
 * @property localPort Local-side port.
 * @property remotePort Remote-side port.
 * @property modified Last modification timestamp for sync.
 */
@Entity(tableName = "port_forwards")
data class PortForwardEntity(
    @PrimaryKey val id: String,
    val name: String,
    val connectionId: String,
    val mode: Int,
    val host: String,
    val localPort: Int,
    val remotePort: Int,
    val modified: Long,
)

/**
 * Room persistence model for a trusted SSH host key.
 *
 * @property key `host:port` lookup key and primary key.
 * @property keyType SSH key algorithm.
 * @property fingerprint Display fingerprint.
 * @property blobBase64 Base64 public key blob for exact verification.
 * @property modified Last modification timestamp for sync.
 */
@Entity(tableName = "host_keys")
data class HostKeyEntity(
    @PrimaryKey val key: String,
    val keyType: String,
    val fingerprint: String,
    val blobBase64: String,
    val modified: Long,
)

/**
 * Room persistence model for a connection usage counter.
 *
 * @property connectionId Connection identifier and primary key.
 * @property count Number of completed connections.
 * @property lastConnected Timestamp of the most recent completed connection.
 */
@Entity(tableName = "connection_counters")
data class ConnectionCounterEntity(
    @PrimaryKey val connectionId: String,
    val count: Int,
    val lastConnected: Long = 0L,
)

/**
 * Sync tombstone recording that an item was deleted locally.
 *
 * Tombstones propagate deletions to other devices and are purged after the retention period.
 *
 * @property id Identifier of the deleted item.
 * @property collection Collection name, such as `connections` or `snippets`.
 * @property modified Deletion timestamp in epoch milliseconds.
 */
@Entity(tableName = "deleted_items")
data class DeletedItemEntity(
    @PrimaryKey val id: String,
    val collection: String,
    val modified: Long,
)
