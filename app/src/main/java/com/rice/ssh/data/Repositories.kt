package com.rice.ssh.data

import android.content.Context
import androidx.room.withTransaction
import com.rice.ssh.R
import com.rice.ssh.data.CryptoManager
import com.rice.ssh.data.db.CommandCategoryDao
import com.rice.ssh.data.db.CommandCategoryEntity
import com.rice.ssh.data.db.ConnectionCounterDao
import com.rice.ssh.data.db.ConnectionCounterEntity
import com.rice.ssh.data.db.ConnectionDao
import com.rice.ssh.data.db.ConnectionEntity
import com.rice.ssh.data.db.DeletedItemDao
import com.rice.ssh.data.db.DeletedItemEntity
import com.rice.ssh.data.db.GroupDao
import com.rice.ssh.data.db.GroupEntity
import com.rice.ssh.data.db.HostKeyDao
import com.rice.ssh.data.db.HostKeyEntity
import com.rice.ssh.data.db.IdentityDao
import com.rice.ssh.data.db.IdentityEntity
import com.rice.ssh.data.db.MembershipDao
import com.rice.ssh.data.db.MembershipEntity
import com.rice.ssh.data.db.PortForwardDao
import com.rice.ssh.data.db.PortForwardEntity
import com.rice.ssh.data.db.RiceDatabase
import com.rice.ssh.data.db.SnippetDao
import com.rice.ssh.data.db.SnippetEntity
import com.rice.ssh.data.db.SshKeyDao
import com.rice.ssh.data.db.SshKeyEntity
import com.rice.ssh.data.BackspaceMode
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionCounter
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.ForwardMode
import com.rice.ssh.data.HostKey
import com.rice.ssh.data.Identity
import com.rice.ssh.data.PortForward
import com.rice.ssh.data.Snippet
import com.rice.ssh.data.SshKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Sync collection identifiers and delete-tombstone names.
 *
 * These strings are serialized into sync payloads and stored in tombstone rows, so their values
 * form part of the sync protocol and must remain stable.
 */
const val COL_CONNECTIONS = "connections"
/** Sync collection key for connection groups. */
const val COL_GROUPS = "groups"
/** Sync collection key for authentication identities. */
const val COL_IDENTITIES = "identities"
/** Sync collection key for managed SSH keys. */
const val COL_SSH_KEYS = "ssh_keys"
/** Sync collection key for reusable scripts. */
const val COL_SNIPPETS = "snippets"
/** Sync collection key for port-forward rules. */
const val COL_PORT_FORWARDS = "port_forwards"

/** Returns the current wall-clock time used for modification timestamps. */
private fun stamp(): Long = System.currentTimeMillis()

/**
 * Repository for saved connections, folders, memberships, and usage counters.
 *
 * Exposes model-level [Flow] projections for UI observation, CRUD operations that stamp
 * modification times and record sync tombstones, and raw entity accessors used by the sync engine
 * to avoid re-encrypting or re-stamping rows during a merge. Deleting a connection also removes
 * its group memberships, usage counter, and attached port forwards.
 */
class ConnectionRepository(private val db: RiceDatabase, private val appContext: Context) {
    private val dao: ConnectionDao = db.connectionDao()
    private val groupDao: GroupDao = db.groupDao()
    private val membershipDao: MembershipDao = db.membershipDao()
    private val counterDao: ConnectionCounterDao = db.counterDao()
    private val deletedDao: DeletedItemDao = db.deletedItemDao()

    /** Live stream of saved connections ordered by display name and address. */
    val connections: Flow<List<Connection>> = dao.observeAll().map { list -> list.map { it.toModel() } }
    /** Live stream of connection folders ordered by name. */
    val groups: Flow<List<ConnectionGroup>> = groupDao.observeAll().map { list -> list.map { ConnectionGroup(it.id, it.name, it.modified, it.created, it.sortOrder) } }
    /** Live stream of `(connectionId, groupId)` membership pairs. */
    val memberships: Flow<List<Pair<String, String>>> = membershipDao.observeAll().map { list -> list.map { it.connectionId to it.groupId } }
    /** Live stream of non-zero connection usage counters ordered by count. */
    val counters: Flow<List<ConnectionCounter>> = counterDao.observeAll().map { list -> list.map { ConnectionCounter(connectionId = it.connectionId, count = it.count, lastConnected = it.lastConnected) } }

    /** Returns all saved connections as a one-shot list. */
    suspend fun all(): List<Connection> = dao.getAll().map { it.toModel() }
    /** Looks up a connection by ID, returning null for a null or missing ID. */
    suspend fun get(id: String?): Connection? = id?.let { dao.getById(it)?.toModel() }
    /** Returns all folders as a one-shot list. */
    suspend fun allGroups(): List<ConnectionGroup> = groupDao.getAll().map { ConnectionGroup(it.id, it.name, it.modified, it.created, it.sortOrder) }

    /**
     * Inserts or updates a connection and stamps its modification time.
     *
     * New rows receive the current timestamp as their creation time and the next custom position.
     * Existing rows keep their original creation timestamp and custom position unless explicitly
     * changed by the caller.
     *
     * @param connection Connection model to persist.
     * @return The saved copy carrying the new modification timestamp.
     */
    suspend fun save(connection: Connection): Connection {
        val now = stamp()
        val existing = dao.getById(connection.id)
        val created = when {
            connection.created > 0L -> connection.created
            existing != null -> existing.created
            else -> now
        }
        val sortOrder = when {
            connection.sortOrder > 0 -> connection.sortOrder
            existing != null -> existing.sortOrder
            else -> (dao.getAll().maxOfOrNull { it.sortOrder } ?: 0) + 1
        }
        val updated = connection.copy(modified = now, created = created, sortOrder = sortOrder)
        dao.upsert(updated.toEntity())
        return updated
    }

    /**
     * Deletes a connection with its memberships, counter, and port forwards.
     *
     * A sync tombstone is written so the deletion propagates to other devices.
     */
    suspend fun delete(id: String) {
        dao.deleteById(id)
        membershipDao.deleteForConnection(id)
        counterDao.delete(id)
        db.portForwardDao().deleteForConnection(id)
        deletedDao.upsert(DeletedItemEntity(id, COL_CONNECTIONS, stamp()))
    }

    /**
     * Creates a copy of an existing connection with a new ID and copied folder memberships.
     *
     * @param id Source connection ID.
     * @return Saved duplicate, or null when the source does not exist.
     */
    suspend fun duplicate(id: String): Connection? {
        val original = get(id) ?: return null
        val copy = original.copy(
            id = java.util.UUID.randomUUID().toString(),
            nickname = appContext.getString(R.string.common_copy_of, original.displayName),
            modified = 0,
            created = 0L,
            sortOrder = 0,
        )
        val saved = save(copy)
        groupIdsFor(id).forEach { addToGroup(saved.id, it) }
        return saved
    }

    /**
     * Persists a new custom ordering for connections within one group or the ungrouped section.
     *
     * Only the supplied IDs are repositioned; each row receives its one-based position and a fresh
     * modification timestamp so the change participates in sync last-write-wins merging.
     *
     * @param orderedIds Connection IDs in their new display order.
     */
    suspend fun reorderConnections(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        val now = stamp()
        db.withTransaction {
            orderedIds.forEachIndexed { index, id -> dao.updateSortOrder(id, index + 1, now) }
        }
    }

    /** Returns the folder IDs containing the connection. */
    suspend fun groupIdsFor(connectionId: String): List<String> = membershipDao.forConnection(connectionId).map { it.groupId }

    /** Replaces all folder memberships of a connection atomically. */
    suspend fun setGroups(connectionId: String, groupIds: Collection<String>) {
        membershipDao.deleteForConnection(connectionId)
        if (groupIds.isNotEmpty()) {
            membershipDao.insertAll(groupIds.map { MembershipEntity(connectionId, it) })
        }
    }

    /** Adds a connection to a folder; replacing an existing row is harmless. */
    suspend fun addToGroup(connectionId: String, groupId: String) {
        membershipDao.insertAll(listOf(MembershipEntity(connectionId, groupId)))
    }

    /**
     * Inserts or updates a folder and stamps its modification time.
     *
     * New folders receive the current timestamp as creation time and the next custom position.
     * Existing folders retain their creation timestamp and custom position unless changed.
     */
    suspend fun saveGroup(group: ConnectionGroup): ConnectionGroup {
        val now = stamp()
        val existing = groupDao.getById(group.id)
        val created = when {
            group.created > 0L -> group.created
            existing != null -> existing.created
            else -> now
        }
        val sortOrder = when {
            group.sortOrder > 0 -> group.sortOrder
            existing != null -> existing.sortOrder
            else -> (groupDao.getAll().maxOfOrNull { it.sortOrder } ?: 0) + 1
        }
        val updated = group.copy(modified = now, created = created, sortOrder = sortOrder)
        groupDao.upsert(GroupEntity(updated.id, updated.name, updated.modified, updated.created, updated.sortOrder))
        return updated
    }

    /** Creates and persists a new folder with the supplied display name. */
    suspend fun createGroup(name: String): ConnectionGroup = saveGroup(ConnectionGroup(name = name))

    /**
     * Persists a new custom ordering for groups.
     *
     * Each supplied group receives a one-based position and a fresh modification timestamp.
     *
     * @param orderedIds Group IDs in their new display order.
     */
    suspend fun reorderGroups(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        val now = stamp()
        db.withTransaction {
            orderedIds.forEachIndexed { index, id -> groupDao.updateSortOrder(id, index + 1, now) }
        }
    }

    /** Deletes a folder, its memberships, and records a sync tombstone. */
    suspend fun deleteGroup(id: String) {
        groupDao.deleteById(id)
        membershipDao.deleteForGroup(id)
        deletedDao.upsert(DeletedItemEntity(id, COL_GROUPS, stamp()))
    }



    /**
     * Increments the connection usage counter and records the latest successful connection time.
     *
     * The timestamp drives the recently-connected host sort mode.
     */
    suspend fun incrementCounter(connectionId: String) {
        val existing = counterDao.get(connectionId)
        val now = stamp()
        counterDao.upsert(
            ConnectionCounterEntity(
                connectionId = connectionId,
                count = (existing?.count ?: 0) + 1,
                lastConnected = now,
            )
        )
    }



    /** Writes a raw connection row without changing its modification timestamp. */
    suspend fun upsertRaw(entity: ConnectionEntity) = dao.upsert(entity)
    /** Deletes a raw connection row without writing a tombstone (used during sync). */
    suspend fun deleteRaw(id: String) = dao.deleteById(id)
    /** Writes a raw folder row without changing its modification timestamp. */
    suspend fun upsertGroupRaw(entity: GroupEntity) = groupDao.upsert(entity)
    /** Deletes a raw folder row without writing a tombstone (used during sync). */
    suspend fun deleteGroupRaw(id: String) = groupDao.deleteById(id)
    /** Replaces the complete membership table with the merged sync result. */
    suspend fun replaceMemberships(list: List<MembershipEntity>) {
        membershipDao.deleteAll()
        if (list.isNotEmpty()) membershipDao.insertAll(list)
    }
    /** Returns raw connection rows for sync encoding. */
    suspend fun rawConnections(): List<ConnectionEntity> = dao.getAll()
    /** Returns raw folder rows for sync encoding. */
    suspend fun rawGroups(): List<GroupEntity> = groupDao.getAll()
    /** Returns raw membership rows for sync encoding. */
    suspend fun rawMemberships(): List<MembershipEntity> = membershipDao.getAll()
    /** Returns raw usage-counter rows for sync encoding. */
    suspend fun rawCounters(): List<ConnectionCounterEntity> = counterDao.getAll()
    /** Writes a raw usage-counter row during sync. */
    suspend fun upsertCounterRaw(entity: ConnectionCounterEntity) = counterDao.upsert(entity)
    /** Returns all local deletion tombstones. */
    suspend fun deletedItems(): List<DeletedItemEntity> = deletedDao.getAll()
    /** Removes tombstones older than [time] in epoch milliseconds. */
    suspend fun purgeDeletedBefore(time: Long) = deletedDao.purgeOlderThan(time)
}

/** Converts a Room connection row into the domain model, decoding enum storage codes. */
private fun ConnectionEntity.toModel() = Connection(
    id = id,
    nickname = nickname,
    address = address,
    port = port,
    type = ConnectionType.fromStorage(type),
    identityId = identityId,
    viaId = viaId,
    snippetId = snippetId,
    moshCommand = moshCommand,
    backspaceMode = BackspaceMode.fromStorage(backspaceMode),
    created = created,
    sortOrder = sortOrder,
    modified = modified,
    snippetCategories = decodeCommandCategoryIds(snippetCategories),
)

/** Converts a connection model into its Room row representation. */
private fun Connection.toEntity() = ConnectionEntity(
    id = id,
    nickname = nickname,
    address = address,
    port = port,
    type = type.storage,
    identityId = identityId,
    viaId = viaId,
    snippetId = snippetId,
    moshCommand = moshCommand,
    backspaceMode = backspaceMode.storage,
    modified = modified,
    created = created,
    sortOrder = sortOrder,
    snippetCategories = encodeCommandCategoryIds(snippetCategories),
)

/**
 * Describes an explicit edit to an encrypted identity secret.
 *
 * `Unchanged` preserves existing ciphertext, `Clear` removes the secret, and `Set` encrypts
 * new plaintext with the Android Keystore key. This prevents callers from accidentally
 * re-encrypting unchanged values when saving unrelated profile fields.
 */
sealed interface SecretEdit {
    /** Keep the currently stored ciphertext unchanged. */
    data object Unchanged : SecretEdit
    /** Remove the stored secret and clear its timestamp. */
    data object Clear : SecretEdit
    /** Replace the secret with new plaintext to be encrypted before storage. */
    data class Set(val plaintext: String) : SecretEdit
}

/**
 * Repository for authentication identities and encrypted credentials.
 *
 * Secrets are encrypted before database writes and decrypted only on demand through
 * [passwordOf], [privateKeyOf], and [keyPassphraseOf]. Deletion also clears references from
 * connections and writes a sync tombstone.
 */
class IdentityRepository(private val db: RiceDatabase, private val crypto: CryptoManager) {
    private val dao: IdentityDao = db.identityDao()
    private val deletedDao: DeletedItemDao = db.deletedItemDao()

    /** Live stream of identities ordered by display name and username. */
    val identities: Flow<List<Identity>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    /** Returns all identities as a one-shot list. */
    suspend fun all(): List<Identity> = dao.getAll().map { it.toModel() }
    /** Looks up an identity by ID, returning null when absent. */
    suspend fun get(id: String?): Identity? = id?.let { dao.getById(it)?.toModel() }



    /**
     * Creates or updates an identity while preserving unchanged secrets.
     *
     * @param identity Domain model containing profile fields and existing ciphertext.
     * @param password Explicit operation for the password secret.
     * @param privateKey Explicit operation for an inline private key.
     * @param keyPassphrase Explicit operation for the key passphrase.
     * @param fallbackId Optional existing row ID used when the identity was created without one.
     * @return Saved identity with updated ciphertext fields and modification time.
     */
    suspend fun save(
        identity: Identity,
        password: SecretEdit = SecretEdit.Unchanged,
        privateKey: SecretEdit = SecretEdit.Unchanged,
        keyPassphrase: SecretEdit = SecretEdit.Unchanged,
        fallbackId: String? = null,
    ): Identity {
        val existing = dao.getById(fallbackId ?: identity.id)
        val now = stamp()
        val encPassword = when (password) {
            is SecretEdit.Unchanged -> existing?.password ?: identity.password
            is SecretEdit.Clear -> null
            is SecretEdit.Set -> crypto.encryptSecret(password.plaintext)
        }
        val encKey = when (privateKey) {
            is SecretEdit.Unchanged -> existing?.privateKey ?: identity.privateKey
            is SecretEdit.Clear -> null
            is SecretEdit.Set -> crypto.encryptSecret(privateKey.plaintext)
        }
        val encKeyPass = when (keyPassphrase) {
            is SecretEdit.Unchanged -> existing?.privateKeyPassword ?: identity.privateKeyPassword
            is SecretEdit.Clear -> null
            is SecretEdit.Set -> crypto.encryptSecret(keyPassphrase.plaintext)
        }
        val passUpdated = when (password) {
            is SecretEdit.Set -> now
            is SecretEdit.Clear -> 0L
            else -> existing?.passUpdated ?: identity.passUpdated
        }
        val keyUpdated = when (privateKey) {
            is SecretEdit.Set -> now
            is SecretEdit.Clear -> 0L
            else -> existing?.keyUpdated ?: identity.keyUpdated
        }
        val updated = identity.copy(
            password = encPassword,
            privateKey = encKey,
            privateKeyPassword = encKeyPass,
            passUpdated = passUpdated,
            keyUpdated = keyUpdated,
            modified = now,
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /** Deletes an identity, clears references from connections, and records a sync tombstone. */
    suspend fun delete(id: String) {
        dao.deleteById(id)
        db.connectionDao().getAll().forEach { conn ->
            if (conn.identityId == id) db.connectionDao().upsert(conn.copy(identityId = null))
        }
        deletedDao.upsert(DeletedItemEntity(id, COL_IDENTITIES, stamp()))
    }

    /** Decrypts and returns the identity password, or null when absent. */
    fun passwordOf(identity: Identity): String? = crypto.decryptSecret(identity.password)
    /** Decrypts and returns the inline private key, or null when absent. */
    fun privateKeyOf(identity: Identity): String? = crypto.decryptSecret(identity.privateKey)
    /** Decrypts and returns the inline private-key passphrase, or null when absent. */
    fun keyPassphraseOf(identity: Identity): String? = crypto.decryptSecret(identity.privateKeyPassword)

    /** Writes a raw identity row during sync without re-encrypting secrets. */
    suspend fun upsertRaw(entity: IdentityEntity) = dao.upsert(entity)
    /** Deletes a raw identity row during sync without writing a tombstone. */
    suspend fun deleteRaw(id: String) = dao.deleteById(id)
    /** Returns raw identity rows for sync encoding. */
    suspend fun rawAll(): List<IdentityEntity> = dao.getAll()
}

/** Converts a Room identity row into the domain model. */
private fun IdentityEntity.toModel() = Identity(
    id = id,
    nickname = nickname,
    username = username,
    password = password,
    privateKey = privateKey,
    privateKeyPassword = privateKeyPassword,
    sshKeyId = sshKeyId,
    snippetId = snippetId,
    passUpdated = passUpdated,
    keyUpdated = keyUpdated,
    modified = modified,
)

/** Converts an identity model into its Room row representation. */
private fun Identity.toEntity() = IdentityEntity(
    id = id,
    nickname = nickname,
    username = username,
    password = password,
    privateKey = privateKey,
    privateKeyPassword = privateKeyPassword,
    snippetId = snippetId,
    sshKeyId = sshKeyId,
    passUpdated = passUpdated,
    keyUpdated = keyUpdated,
    modified = modified,
)

/**
 * Repository for reusable SSH key pairs.
 *
 * Private key material and optional passphrases are stored encrypted with the Android
 * Keystore key. Public metadata remains readable for key lists and export. Deleting a key
 * clears references from identities and writes a sync tombstone.
 */
class SshKeyRepository(private val db: RiceDatabase, private val crypto: CryptoManager) {
    private val dao: SshKeyDao = db.sshKeyDao()
    private val identityDao: IdentityDao = db.identityDao()
    private val deletedDao: DeletedItemDao = db.deletedItemDao()

    /** Live stream of stored SSH keys ordered by most recently modified. */
    val keys: Flow<List<SshKey>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    /** Returns all stored SSH keys as a one-shot list. */
    suspend fun all(): List<SshKey> = dao.getAll().map { it.toModel() }

    /** Looks up a stored SSH key by ID. */
    suspend fun get(id: String?): SshKey? = id?.let { dao.getById(it)?.toModel() }

    /**
     * Creates or updates a key pair, encrypting private key material and passphrase.
     *
     * @param key Public metadata and identifiers.
     * @param privateKeyPlain Plaintext OpenSSH private key material.
     * @param passphrasePlain Optional key passphrase; null or empty marks the key unencrypted.
     * @return Saved key model with encrypted fields and a new modification time.
     */
    suspend fun save(
        key: SshKey,
        privateKeyPlain: String,
        passphrasePlain: String?,
    ): SshKey {
        val now = stamp()
        val updated = key.copy(
            privateKey = crypto.encryptSecret(privateKeyPlain),
            passphrase = crypto.encryptSecret(passphrasePlain),
            encrypted = !passphrasePlain.isNullOrEmpty(),
            modified = now,
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /** Updates only the passphrase of an existing key and its encrypted flag. */
    suspend fun setPassphrase(id: String, passphrase: String) {
        val existing = dao.getById(id) ?: return
        dao.upsert(
            existing.copy(
                passphrase = crypto.encryptSecret(passphrase),
                encrypted = passphrase.isNotEmpty(),
                modified = stamp(),
            ),
        )
    }

    /** Deletes a key, clears identity references, and records a sync tombstone. */
    suspend fun delete(id: String) {
        dao.deleteById(id)
        identityDao.getAll().forEach { identity ->
            if (identity.sshKeyId == id) identityDao.upsert(identity.copy(sshKeyId = null))
        }
        deletedDao.upsert(DeletedItemEntity(id, COL_SSH_KEYS, stamp()))
    }

    /** Decrypts and returns the private key text, or null when unavailable. */
    fun privateKeyOf(key: SshKey): String? = crypto.decryptSecret(key.privateKey)
    /** Decrypts and returns the stored passphrase, or null when absent. */
    fun passphraseOf(key: SshKey): String? = crypto.decryptSecret(key.passphrase)

    /** Writes a raw SSH key row during sync without re-encrypting material. */
    suspend fun upsertRaw(entity: SshKeyEntity) = dao.upsert(entity)
    /** Deletes a raw SSH key row during sync without writing a tombstone. */
    suspend fun deleteRaw(id: String) = dao.deleteById(id)
    /** Returns raw SSH key rows for sync encoding. */
    suspend fun rawAll(): List<SshKeyEntity> = dao.getAll()
}

/** Converts a Room SSH key row into the domain model. */
private fun SshKeyEntity.toModel() = SshKey(
    id = id,
    name = name,
    algorithm = algorithm,
    bits = bits,
    fingerprint = fingerprint,
    publicKey = publicKey,
    privateKey = privateKey,
    passphrase = passphrase,
    encrypted = encrypted,
    modified = modified,
)

/** Converts an SSH key model into its Room row representation. */
private fun SshKey.toEntity() = SshKeyEntity(
    id = id,
    name = name,
    algorithm = algorithm,
    bits = bits,
    fingerprint = fingerprint,
    publicKey = publicKey,
    privateKey = privateKey,
    passphrase = passphrase,
    encrypted = encrypted,
    modified = modified,
)

/**
 * Repository for reusable command scripts.
 *
 * Saves stamp the modification time and deletes create sync tombstones. Usage counts are no
 * longer tracked; built-in catalog entries are resolved on demand without database rows.
 */
class SnippetRepository(private val db: RiceDatabase) {
    private val dao: SnippetDao = db.snippetDao()
    private val categoryDao: CommandCategoryDao = db.commandCategoryDao()
    private val deletedDao: DeletedItemDao = db.deletedItemDao()

    /** Live stream of custom commands ordered by name and content. */
    val snippets: Flow<List<Snippet>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    /** Live stream of user-created command categories in display order. */
    val commandCategories: Flow<List<CommandCategory>> = categoryDao.observeAll().map { list ->
        list.map { CommandCategory(it.id, it.name, it.name, builtIn = false) }
    }

    /** Returns all user-created categories as a one-shot list. */
    suspend fun allCustomCategories(): List<CommandCategory> = categoryDao.getAll().map {
        CommandCategory(it.id, it.name, it.name, builtIn = false)
    }

    /**
     * Creates a new user-created category with the supplied display [name].
     *
     * Returns null when the trimmed name is blank. The new row is appended after existing
     * categories and timestamped for WebDAV sync.
     */
    suspend fun addCategory(name: String): CommandCategory? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val entity = CommandCategoryEntity(
            id = java.util.UUID.randomUUID().toString(),
            name = clean,
            sortOrder = categoryDao.maxSortOrder() + 1,
            modified = stamp(),
        )
        categoryDao.upsert(entity)
        return CommandCategory(entity.id, entity.name, entity.name, builtIn = false)
    }

    /** Writes a raw category row during sync without changing its timestamp. */
    suspend fun upsertCategoryRaw(entity: CommandCategoryEntity) = categoryDao.upsert(entity)

    /** Deletes a raw category row during sync without writing a tombstone. */
    suspend fun deleteCategoryRaw(id: String) = categoryDao.deleteById(id)

    /** Returns raw user-created category rows for sync encoding. */
    suspend fun rawCategories(): List<CommandCategoryEntity> = categoryDao.getAll()

    /** Returns all custom commands as a one-shot list. */
    suspend fun all(): List<Snippet> = dao.getAll().map { it.toModel() }

    /** Looks up a custom command by ID. Built-in IDs are not stored in the database. */
    suspend fun get(id: String?): Snippet? = id?.let { dao.getById(it)?.toModel() }

    /**
     * Resolves the executable content for a startup command reference.
     *
     * Custom snippets are looked up in Room first; built-in entries fall back to [CommandCatalog]
     * so a connection can reference either source with the same `snippetId` field.
     */
    suspend fun resolveContent(id: String?): String? {
        if (id.isNullOrBlank()) return null
        return dao.getById(id)?.content ?: CommandCatalog.builtInContent(id)
    }

    /** Inserts or updates a custom command and stamps its modification time. */
    suspend fun save(snippet: Snippet): Snippet {
        val updated = snippet.copy(modified = stamp())
        dao.upsert(updated.toEntity())
        return updated
    }

    /** Deletes a custom command and records a sync tombstone. */
    suspend fun delete(id: String) {
        dao.deleteById(id)
        deletedDao.upsert(DeletedItemEntity(id, COL_SNIPPETS, stamp()))
    }

    /** Deletes every custom command while recording an individual tombstone for each item. */
    suspend fun clear() {
        dao.getAll().forEach { delete(it.id) }
    }

    /** Writes a raw command row during sync without changing its timestamp. */
    suspend fun upsertRaw(entity: SnippetEntity) = dao.upsert(entity)
    /** Deletes a raw command row during sync without writing a tombstone. */
    suspend fun deleteRaw(id: String) = dao.deleteById(id)
    /** Returns raw command rows for sync encoding. */
    suspend fun rawAll(): List<SnippetEntity> = dao.getAll()
}

/** Converts a Room command row into the domain model. */
private fun SnippetEntity.toModel() = Snippet(
    id = id,
    name = name,
    content = content,
    categoryId = categoryId,
    description = description,
    modified = modified,
)

/** Converts a command model into its Room row representation. */
private fun Snippet.toEntity() = SnippetEntity(
    id = id,
    name = name,
    content = content,
    categoryId = categoryId,
    description = description,
    modified = modified,
)

/**
 * Repository for SSH port-forward rules.
 *
 * Rules are attached to a connection and are removed implicitly when that connection is
 * deleted. Deletes by rule ID record a sync tombstone; duplicate names use a localised
 * "Copy of" suffix.
 */
class PortForwardRepository(private val db: RiceDatabase) {
    private val dao: PortForwardDao = db.portForwardDao()
    private val deletedDao: DeletedItemDao = db.deletedItemDao()

    /** Live stream of port-forward rules ordered by name. */
    val portForwards: Flow<List<PortForward>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    /** Returns all port-forward rules as a one-shot list. */
    suspend fun all(): List<PortForward> = dao.getAll().map { it.toModel() }
    /** Looks up a port-forward rule by ID. */
    suspend fun get(id: String?): PortForward? = id?.let { dao.getById(it)?.toModel() }

    /** Inserts or updates a port-forward rule and stamps its modification time. */
    suspend fun save(portForward: PortForward): PortForward {
        val updated = portForward.copy(modified = stamp())
        dao.upsert(updated.toEntity())
        return updated
    }

    /** Deletes a port-forward rule and records a sync tombstone. */
    suspend fun delete(id: String) {
        dao.deleteById(id)
        deletedDao.upsert(DeletedItemEntity(id, COL_PORT_FORWARDS, stamp()))
    }

    /**
     * Replaces the stored rules owned by one connection with a staged draft in one transaction.
     *
     * Removed rule identifiers receive sync tombstones, and every surviving rule receives a
     * fresh modification timestamp and the owning connection identifier.
     */
    suspend fun replaceForConnection(
        connectionId: String,
        rules: List<PortForward>,
        removedIds: Set<String>,
    ) {
        val now = stamp()
        db.withTransaction {
            removedIds.forEach { id ->
                dao.deleteById(id)
                deletedDao.upsert(DeletedItemEntity(id, COL_PORT_FORWARDS, now))
            }
            rules.forEach { rule ->
                val updated = rule.copy(connectionId = connectionId, modified = now)
                dao.upsert(updated.toEntity())
            }
        }
    }

    /** Writes a raw port-forward row during sync without changing its timestamp. */
    suspend fun upsertRaw(entity: PortForwardEntity) = dao.upsert(entity)
    /** Deletes a raw port-forward row during sync without writing a tombstone. */
    suspend fun deleteRaw(id: String) = dao.deleteById(id)
    /** Returns raw port-forward rows for sync encoding. */
    suspend fun rawAll(): List<PortForwardEntity> = dao.getAll()
}

/** Converts a Room port-forward row into the domain model. */
private fun PortForwardEntity.toModel() = PortForward(
    id = id,
    name = name,
    connectionId = connectionId,
    mode = ForwardMode.fromStorage(mode),
    host = host,
    localPort = localPort,
    remotePort = remotePort,
    modified = modified,
)

/** Converts a port-forward model into its Room row representation. */
private fun PortForward.toEntity() = PortForwardEntity(
    id = id,
    name = name,
    connectionId = connectionId,
    mode = mode.storage,
    host = host,
    localPort = localPort,
    remotePort = remotePort,
    modified = modified,
)

/**
 * Repository for trusted SSH host keys.
 *
 * Host keys are device-local trust records keyed by `host:port`; they are intentionally not
 * included in WebDAV sync so every device verifies hosts independently.
 */
class HostKeyRepository(private val db: RiceDatabase) {
    private val dao: HostKeyDao = db.hostKeyDao()

    /** Live stream of trusted host keys ordered by most recent verification. */
    val hostKeys: Flow<List<HostKey>> = dao.observeAll().map { list ->
        list.map { HostKey(it.key, it.keyType, it.fingerprint, it.blobBase64, it.modified) }
    }

    /** Looks up the trusted key for a `host:port` identifier. */
    suspend fun get(key: String): HostKey? = dao.get(key)?.let {
        HostKey(it.key, it.keyType, it.fingerprint, it.blobBase64, it.modified)
    }

    /** Inserts or replaces a trusted host-key record. */
    suspend fun save(hostKey: HostKey) {
        dao.upsert(HostKeyEntity(hostKey.key, hostKey.keyType, hostKey.fingerprint, hostKey.blobBase64, hostKey.modified))
    }

    /** Removes trust for a specific `host:port` identifier. */
    suspend fun remove(key: String) = dao.delete(key)
    /** Removes every trusted host key from the device. */
    suspend fun clearAll() = dao.clearAll()
}
