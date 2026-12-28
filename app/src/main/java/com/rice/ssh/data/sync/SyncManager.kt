package com.rice.ssh.data.sync

import android.content.Context
import com.rice.ssh.R
import com.rice.ssh.data.db.ConnectionCounterEntity
import com.rice.ssh.data.db.ConnectionEntity
import com.rice.ssh.data.db.DeletedItemEntity
import com.rice.ssh.data.db.GroupEntity
import com.rice.ssh.data.db.IdentityEntity
import com.rice.ssh.data.db.CommandCategoryEntity
import com.rice.ssh.data.db.MembershipEntity
import com.rice.ssh.data.db.PortForwardEntity
import com.rice.ssh.data.db.SnippetEntity
import com.rice.ssh.data.db.SshKeyEntity
import com.rice.ssh.data.AppPrefs
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.COL_COMMAND_CATEGORIES
import com.rice.ssh.data.CommandCatalog
import com.rice.ssh.data.COL_CONNECTIONS
import com.rice.ssh.data.COL_GROUPS
import com.rice.ssh.data.COL_IDENTITIES
import com.rice.ssh.data.COL_PORT_FORWARDS
import com.rice.ssh.data.COL_SNIPPETS
import com.rice.ssh.data.COL_SSH_KEYS
import com.rice.ssh.data.UNCATEGORIZED_COMMAND_CATEGORY_ID
import com.rice.ssh.data.CryptoManager
import com.rice.ssh.data.decodeCommandCategoryIds
import com.rice.ssh.data.encodeCommandCategoryIds
import com.rice.ssh.data.ConnectionRepository
import com.rice.ssh.data.HostKeyRepository
import com.rice.ssh.data.IdentityRepository
import com.rice.ssh.data.PortForwardRepository
import com.rice.ssh.data.SnippetRepository
import com.rice.ssh.data.SshKeyRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import java.util.UUID

/**
 * Serialized representation of one syncable item.
 *
 * Payloads are stored as AES-GCM ciphertext because the payload format differs by collection and
 * must remain opaque to the WebDAV server. Deleted items are tombstones with [deleted] set and an
 * empty payload; their [modified] timestamp decides whether the deletion wins during merge.
 *
 * @property id Stable item identifier within its collection.
 * @property modified Last modification or deletion timestamp in epoch milliseconds.
 * @property deleted Whether this item is a deletion tombstone.
 * @property payload Base64 AES-GCM ciphertext of the collection-specific JSON payload.
 */
@Serializable
data class SyncItem(
    val id: String,
    val modified: Long,
    val deleted: Boolean = false,

    val payload: String = "",
)

/**
 * Encrypted terminal-settings blob contained in a sync envelope.
 *
 * @property modified Timestamp of the newest settings edit represented by this blob.
 * @property payload Base64 AES-GCM ciphertext of the JSON settings map.
 */
@Serializable
data class SyncSettingsBlob(
    val modified: Long = 0,
    val payload: String = "",
)

/**
 * Top-level encrypted sync document stored on the WebDAV server.
 *
 * Collections map a collection name to its encrypted items. Memberships, counters, and settings
 * are included alongside them; sensitive fields inside item payloads and settings are encrypted
 * before reaching this envelope.
 *
 * @property version Envelope schema version.
 * @property updated Timestamp when this envelope was assembled.
 * @property collections Encrypted item lists keyed by collection name.
 * @property memberships Pairs of `(connectionId, groupId)` included in the snapshot.
 * @property counters Connection usage counts keyed by connection ID.
 * @property lastConnected Most recent successful connection timestamps keyed by connection ID.
 * @property settings Optional encrypted settings snapshot for cross-device appearance sync.
 */
@Serializable
data class SyncEnvelope(
    val version: Int = 1,
    val updated: Long = 0,
    val collections: Map<String, List<SyncItem>> = emptyMap(),
    val memberships: List<List<String>> = emptyList(),
    val counters: Map<String, Int> = emptyMap(),
    val lastConnected: Map<String, Long> = emptyMap(),
    val settings: SyncSettingsBlob? = null,
)

@Serializable
/** Plaintext payload serialized inside an encrypted connection [SyncItem]. */
data class ConnectionPayload(
    val nickname: String = "",
    val address: String = "",
    val port: Int = 22,
    val type: Int = 0,
    val identityId: String? = null,
    val viaId: String? = null,
    val snippetId: String? = null,
    val moshCommand: String? = null,
    val backspaceMode: Int = 0,
    val created: Long = 0,
    val sortOrder: Int = 0,
    val snippetCategories: List<String> = emptyList(),
)

@Serializable
/** Plaintext payload serialized inside an encrypted folder [SyncItem]. */
data class GroupPayload(
    val name: String = "",
    val created: Long = 0,
    val sortOrder: Int = 0,
)

/**
 * Plaintext identity payload before per-item encryption.
 *
 * Secret fields contain plaintext only in memory immediately before passphrase encryption; the
 * resulting envelope payload is opaque to the WebDAV server.
 */
@Serializable
data class IdentityPayload(
    val nickname: String = "",
    val username: String = "",
    val password: String? = null,
    val privateKey: String? = null,
    val privateKeyPassphrase: String? = null,
    val sshKeyId: String? = null,
    val snippetId: String? = null,
    val passUpdated: Long = 0,
    val keyUpdated: Long = 0,
)

@Serializable
/** Plaintext SSH key payload before per-item encryption. */
data class SshKeyPayload(
    val name: String = "",
    val algorithm: String = "",
    val bits: Int = 0,
    val fingerprint: String = "",
    val publicKey: String = "",
    val privateKey: String? = null,
    val passphrase: String? = null,
    val encrypted: Boolean = false,
)

@Serializable
/** Plaintext command or script payload before per-item encryption. */
data class SnippetPayload(
    val name: String = "",
    val content: String = "",
    val categoryId: String = UNCATEGORIZED_COMMAND_CATEGORY_ID,
    val description: String = "",
)

@Serializable
/** Plaintext user-created command category payload before per-item encryption. */
data class CommandCategoryPayload(
    val name: String = "",
    val sortOrder: Int = 0,
)

@Serializable
/** Plaintext port-forward payload before per-item encryption. */
data class PortForwardPayload(
    val name: String = "",
    val connectionId: String = "",
    val mode: Int = 0,
    val host: String = "",
    val localPort: Int = 0,
    val remotePort: Int = 0,
)

/**
 * Summary of the remote sync document returned by [SyncManager.inspectRemote].
 *
 * @property exists Whether the sync file exists on the server.
 * @property size Size of the remote file in bytes.
 * @property updated Envelope update timestamp, or zero when unavailable.
 */
data class RemoteStatus(
    val exists: Boolean,
    val size: Long,
    val updated: Long,
)

/**
 * Two-way encrypted synchronisation with a user-supplied WebDAV server.
 *
 * Each sync run downloads the remote envelope, validates that its encrypted payloads can be
 * decrypted with the current passphrase, merges every collection using last-write-wins timestamps
 * with deletion tombstones, propagates memberships, counters, and terminal settings, then uploads
 * a new envelope only when the bytes changed. Every item payload is encrypted with AES-256-GCM
 * using a key derived from the sync passphrase before upload; identity secrets are additionally
 * encrypted with the device Keystore when stored locally.
 */
class SyncManager(
    private val connections: ConnectionRepository,
    private val identities: IdentityRepository,
    private val sshKeys: SshKeyRepository,
    private val snippets: SnippetRepository,
    private val portForwards: PortForwardRepository,
    private val prefs: AppPrefs,
    private val crypto: CryptoManager,
    private val appContext: Context,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val fileVersion = 1

    companion object {
        const val REMOTE_FILE = "ricessh.sync"
        const val SETTINGS_KEY = "terminalSettings"
    }

    /**
     * Builds a [WebDavClient] from stored sync settings.
     *
     * @throws WebDavException When the server URL is blank.
     */
    private fun client(settings: AppSettings): WebDavClient {
        if (settings.syncUrl.isBlank()) throw WebDavException(appContext.getString(R.string.webdav_url_required))
        return WebDavClient(settings.syncUrl, settings.syncUsername, decryptStored(settings.syncPassword), appContext)
    }

    /** Returns the normalized remote path of the sync file (default `ricessh.sync`). */
    private fun remotePath(settings: AppSettings): String {
        val dir = settings.syncRemoteDir.trim().trim('/')
        return if (dir.isEmpty()) REMOTE_FILE else "$dir/$REMOTE_FILE"
    }

    /**
     * Returns the decrypted sync passphrase from preferences.
     *
     * @throws WebDavException When no passphrase has been configured.
     */
    private fun passphrase(settings: AppSettings): String {
        val pass = decryptStored(settings.syncPassphrase)
        if (pass.isNullOrEmpty()) throw WebDavException(appContext.getString(R.string.webdav_passphrase_required))
        return pass
    }

    /** Decrypts a Keystore-encrypted local secret, returning an empty string on failure. */
    private fun decryptStored(value: String): String = crypto.decryptSecret(value) ?: ""

    /**
     * Tests WebDAV connectivity with unsaved credentials.
     *
     * @param url Base WebDAV URL.
     * @param username Account name.
     * @param password Plaintext account password.
     * @return User-facing success message from the server response.
     */
    suspend fun testConnection(url: String, username: String, password: String): String {
        return WebDavClient(url, username, password, appContext).testConnection()
    }

    /**
     * Reads remote sync metadata without modifying local or remote data.
     *
     * Ensures the remote parent directory exists when the sync file is absent. Invalid JSON in an
     * existing remote file reports a zero update timestamp instead of failing the inspection.
     */
    suspend fun inspectRemote(): RemoteStatus {
        val settings = prefs.current()
        val client = client(settings)
        val path = remotePath(settings)
        val data = client.get(path)
        if (data == null) {
            try { client.ensureParentDirectories(path) } catch (_: Throwable) {}
            return RemoteStatus(exists = false, size = 0, updated = 0)
        }
        val updated = try {
            json.decodeFromString<SyncEnvelope>(String(data, Charsets.UTF_8)).updated
        } catch (_: Throwable) {
            0
        }
        return RemoteStatus(exists = true, size = data.size.toLong(), updated = updated)
    }



    /**
     * Runs a complete two-way synchronisation cycle.
     *
     * The remote envelope is validated with the current passphrase before any local row changes.
     * Connection, folder, script, port-forward, and optionally identity and SSH-key collections are
     * merged independently. Memberships and counters are unioned/max-merged and filtered to items
     * that survived the merge. Terminal settings follow last-write-wins. The merged envelope is
     * uploaded only if its serialized bytes differ from the remote copy. Finally, tombstones older
     * than 90 days are purged and the completion timestamp is stored.
     *
     * @return Completion timestamp in epoch milliseconds.
     * @throws WebDavException When configuration, credentials, passphrase, or remote data is invalid.
     */
    suspend fun sync(): Long {
        val settings = prefs.current()
        val pass = passphrase(settings)
        initPassphrase(pass)
        val client = client(settings)
        val path = remotePath(settings)

        val remoteBytes = client.get(path)
        val remoteEnvelope: SyncEnvelope = if (remoteBytes != null) {
            try {
                json.decodeFromString(String(remoteBytes, Charsets.UTF_8))
            } catch (e: Throwable) {
                throw WebDavException(appContext.getString(R.string.webdav_remote_invalid, e.message))
            }
        } else SyncEnvelope()


        validatePassphrase(remoteEnvelope, pass)

        val now = System.currentTimeMillis()
        val tombstones = connections.deletedItems().associateBy { it.id }


        val localConnections = connections.rawConnections().associateBy { it.id }
        val localGroups = connections.rawGroups().associateBy { it.id }
        val localIdentities = identities.rawAll().associateBy { it.id }
        val localSshKeys = sshKeys.rawAll().associateBy { it.id }
        val localSnippets = snippets.rawAll().associateBy { it.id }
        val localCategories = snippets.rawCategories().associateBy { it.id }
        val localForwards = portForwards.rawAll().associateBy { it.id }

        val mergedCollections = HashMap<String, List<SyncItem>>()


        val remoteConn = remoteEnvelope.collections[COL_CONNECTIONS].orEmpty().associateBy { it.id }
        val connResult = mergeCollection(
            collection = COL_CONNECTIONS,
            local = localConnections.mapValues { item -> SyncItem(item.key, item.value.modified) },
            localModels = localConnections,
            remote = remoteConn,
            tombstones = tombstones,
            decode = { item -> json.decodeFromString<ConnectionPayload>(crypto.decryptWithPassphrase(item.payload, pass)).let { p ->
                ConnectionEntity(
                    id = item.id,
                    nickname = p.nickname,
                    address = p.address,
                    port = p.port,
                    type = p.type,
                    identityId = p.identityId,
                    viaId = p.viaId,
                    snippetId = p.snippetId,
                    moshCommand = p.moshCommand,
                    backspaceMode = p.backspaceMode,
                    modified = item.modified,
                    created = if (p.created > 0L) p.created else item.modified,
                    sortOrder = p.sortOrder,
                    snippetCategories = encodeCommandCategoryIds(
                        p.snippetCategories
                            .map { CommandCatalog.normalizeCategoryId(it) }
                            .filter { it.isNotBlank() }
                            .toSet(),
                    ),
                )
            } },
            encode = { entity ->
                val e = entity as ConnectionEntity
                json.encodeToString(
                    ConnectionPayload(
                        nickname = e.nickname,
                        address = e.address,
                        port = e.port,
                        type = e.type,
                        identityId = e.identityId,
                        viaId = e.viaId,
                        snippetId = e.snippetId,
                        moshCommand = e.moshCommand,
                        backspaceMode = e.backspaceMode,
                        created = e.created,
                        sortOrder = e.sortOrder,
                        snippetCategories = decodeCommandCategoryIds(e.snippetCategories)
                            .map { CommandCatalog.normalizeCategoryId(it) }
                            .filter { it.isNotBlank() }
                            .sorted(),
                    )
                )
            },
            applyLocal = { entity -> connections.upsertRaw(entity as ConnectionEntity) },
            deleteLocal = { id -> connections.deleteRaw(id) },
        )
        mergedCollections[COL_CONNECTIONS] = connResult


        val remoteGroups = remoteEnvelope.collections[COL_GROUPS].orEmpty().associateBy { it.id }
        val groupResult = mergeCollection(
            collection = COL_GROUPS,
            local = localGroups.mapValues { SyncItem(it.key, it.value.modified) },
            localModels = localGroups,
            remote = remoteGroups,
            tombstones = tombstones,
            decode = { item ->
                val p = json.decodeFromString<GroupPayload>(crypto.decryptWithPassphrase(item.payload, pass))
                GroupEntity(
                    id = item.id,
                    name = p.name,
                    modified = item.modified,
                    created = if (p.created > 0L) p.created else item.modified,
                    sortOrder = p.sortOrder,
                )
            },
            encode = { entity ->
                val e = entity as GroupEntity
                json.encodeToString(GroupPayload(e.name, e.created, e.sortOrder))
            },
            applyLocal = { entity -> connections.upsertGroupRaw(entity as GroupEntity) },
            deleteLocal = { id -> connections.deleteGroupRaw(id) },
        )
        mergedCollections[COL_GROUPS] = groupResult


        val remoteCategories = remoteEnvelope.collections[COL_COMMAND_CATEGORIES].orEmpty().associateBy { it.id }
        val categoryResult = mergeCollection(
            collection = COL_COMMAND_CATEGORIES,
            local = localCategories.mapValues { SyncItem(it.key, it.value.modified) },
            localModels = localCategories,
            remote = remoteCategories,
            tombstones = tombstones,
            decode = { item ->
                val p = json.decodeFromString<CommandCategoryPayload>(crypto.decryptWithPassphrase(item.payload, pass))
                CommandCategoryEntity(item.id, p.name, p.sortOrder, item.modified)
            },
            encode = { entity ->
                val e = entity as CommandCategoryEntity
                json.encodeToString(CommandCategoryPayload(e.name, e.sortOrder))
            },
            applyLocal = { entity -> snippets.upsertCategoryRaw(entity as CommandCategoryEntity) },
            deleteLocal = { id -> snippets.deleteCategoryRaw(id) },
        )
        mergedCollections[COL_COMMAND_CATEGORIES] = categoryResult


        val remoteSnippets = remoteEnvelope.collections[COL_SNIPPETS].orEmpty().associateBy { it.id }
        val snippetResult = mergeCollection(
            collection = COL_SNIPPETS,
            local = localSnippets.mapValues { SyncItem(it.key, it.value.modified) },
            localModels = localSnippets,
            remote = remoteSnippets,
            tombstones = tombstones,
            decode = { item ->
                val p = json.decodeFromString<SnippetPayload>(crypto.decryptWithPassphrase(item.payload, pass))
                val categoryId = CommandCatalog.normalizeCategoryId(p.categoryId)
                SnippetEntity(
                    id = item.id,
                    name = p.name,
                    content = p.content,
                    categoryId = if (categoryId.isBlank() || categoryId == "custom") {
                        UNCATEGORIZED_COMMAND_CATEGORY_ID
                    } else {
                        categoryId
                    },
                    description = p.description,
                    modified = item.modified,
                )
            },
            encode = { entity ->
                val e = entity as SnippetEntity
                json.encodeToString(SnippetPayload(e.name, e.content, e.categoryId, e.description))
            },
            applyLocal = { entity -> snippets.upsertRaw(entity as SnippetEntity) },
            deleteLocal = { id -> snippets.deleteRaw(id) },
        )
        mergedCollections[COL_SNIPPETS] = snippetResult


        val remoteForwards = remoteEnvelope.collections[COL_PORT_FORWARDS].orEmpty().associateBy { it.id }
        val forwardResult = mergeCollection(
            collection = COL_PORT_FORWARDS,
            local = localForwards.mapValues { SyncItem(it.key, it.value.modified) },
            localModels = localForwards,
            remote = remoteForwards,
            tombstones = tombstones,
            decode = { item -> val p = json.decodeFromString<PortForwardPayload>(crypto.decryptWithPassphrase(item.payload, pass)); PortForwardEntity(item.id, p.name, p.connectionId, p.mode, p.host, p.localPort, p.remotePort, item.modified) },
            encode = { entity -> val e = entity as PortForwardEntity; json.encodeToString(PortForwardPayload(e.name, e.connectionId, e.mode, e.host, e.localPort, e.remotePort)) },
            applyLocal = { entity -> portForwards.upsertRaw(entity as PortForwardEntity) },
            deleteLocal = { id -> portForwards.deleteRaw(id) },
        )
        mergedCollections[COL_PORT_FORWARDS] = forwardResult


        if (settings.syncIncludeIdentities) {
            val remoteKeys = remoteEnvelope.collections[COL_SSH_KEYS].orEmpty().associateBy { it.id }
            val keyResult = mergeCollection(
                collection = COL_SSH_KEYS,
                local = localSshKeys.mapValues { SyncItem(it.key, it.value.modified) },
                localModels = localSshKeys,
                remote = remoteKeys,
                tombstones = tombstones,
                decode = { item ->
                    val p = json.decodeFromString<SshKeyPayload>(crypto.decryptWithPassphrase(item.payload, pass))
                    SshKeyEntity(
                        id = item.id,
                        name = p.name,
                        algorithm = p.algorithm,
                        bits = p.bits,
                        fingerprint = p.fingerprint,
                        publicKey = p.publicKey,
                        privateKey = crypto.encryptSecret(p.privateKey),
                        passphrase = crypto.encryptSecret(p.passphrase),
                        encrypted = p.encrypted,
                        modified = item.modified,
                    )
                },
                encode = { entity ->
                    val e = entity as SshKeyEntity
                    json.encodeToString(
                        SshKeyPayload(
                            name = e.name,
                            algorithm = e.algorithm,
                            bits = e.bits,
                            fingerprint = e.fingerprint,
                            publicKey = e.publicKey,
                            privateKey = crypto.decryptSecret(e.privateKey),
                            passphrase = crypto.decryptSecret(e.passphrase),
                            encrypted = e.encrypted,
                        ),
                    )
                },
                applyLocal = { entity -> sshKeys.upsertRaw(entity as SshKeyEntity) },
                deleteLocal = { id -> sshKeys.deleteRaw(id) },
            )
            mergedCollections[COL_SSH_KEYS] = keyResult

            val remoteIdentities = remoteEnvelope.collections[COL_IDENTITIES].orEmpty().associateBy { it.id }
            val identityResult = mergeCollection(
                collection = COL_IDENTITIES,
                local = localIdentities.mapValues { SyncItem(it.key, it.value.modified) },
                localModels = localIdentities,
                remote = remoteIdentities,
                tombstones = tombstones,
                decode = { item ->
                    val p = json.decodeFromString<IdentityPayload>(crypto.decryptWithPassphrase(item.payload, pass))
                    IdentityEntity(
                        id = item.id,
                        nickname = p.nickname,
                        username = p.username,
                        password = crypto.encryptSecret(p.password),
                        privateKey = crypto.encryptSecret(p.privateKey),
                        privateKeyPassword = crypto.encryptSecret(p.privateKeyPassphrase),
                        snippetId = p.snippetId,
                        sshKeyId = p.sshKeyId,
                        passUpdated = p.passUpdated,
                        keyUpdated = p.keyUpdated,
                        modified = item.modified,
                    )
                },
                encode = { entity ->
                    val e = entity as IdentityEntity
                    json.encodeToString(
                        IdentityPayload(
                            nickname = e.nickname,
                            username = e.username,
                            password = crypto.decryptSecret(e.password),
                            privateKey = crypto.decryptSecret(e.privateKey),
                            privateKeyPassphrase = crypto.decryptSecret(e.privateKeyPassword),
                            sshKeyId = e.sshKeyId,
                            snippetId = e.snippetId,
                            passUpdated = e.passUpdated,
                            keyUpdated = e.keyUpdated,
                        ),
                    )
                },
                applyLocal = { entity -> identities.upsertRaw(entity as IdentityEntity) },
                deleteLocal = { id -> identities.deleteRaw(id) },
            )
            mergedCollections[COL_IDENTITIES] = identityResult
        }


        val connectionIdsAfter = mergedCollections[COL_CONNECTIONS]?.filter { !it.deleted }?.map { it.id }?.toSet() ?: emptySet()
        val groupIdsAfter = mergedCollections[COL_GROUPS]?.filter { !it.deleted }?.map { it.id }?.toSet() ?: emptySet()
        val localMemberships = connections.rawMemberships()
            .filter { it.connectionId in connectionIdsAfter && it.groupId in groupIdsAfter }
            .map { listOf(it.connectionId, it.groupId) }.toSet()
        val remoteMemberships = remoteEnvelope.memberships
            .filter { it.size == 2 && it[0] in connectionIdsAfter && it[1] in groupIdsAfter }.toSet()
        val mergedMemberships = localMemberships + remoteMemberships
        connections.replaceMemberships(mergedMemberships.map { MembershipEntity(it[0], it[1]) })

        val localCounters = connections.rawCounters().filter { it.connectionId in connectionIdsAfter }.associateBy { it.connectionId }
        val counterIds = (localCounters.keys + remoteEnvelope.counters.keys + remoteEnvelope.lastConnected.keys)
            .filter { it in connectionIdsAfter }
        val mergedCounters = counterIds.associateWith { id ->
            maxOf(localCounters[id]?.count ?: 0, remoteEnvelope.counters[id] ?: 0)
        }
        val mergedLastConnected = counterIds.associateWith { id ->
            maxOf(localCounters[id]?.lastConnected ?: 0L, remoteEnvelope.lastConnected[id] ?: 0L)
        }
        counterIds.forEach { id ->
            connections.upsertCounterRaw(
                ConnectionCounterEntity(
                    connectionId = id,
                    count = mergedCounters[id] ?: 0,
                    lastConnected = mergedLastConnected[id] ?: 0L,
                )
            )
        }


        val localSettings = prefs.current()
        val localSettingsMap = settingsToMap(localSettings)
        var mergedSettings = SyncSettingsBlob(
            modified = localSettings.settingsModified,
            payload = crypto.encryptWithPassphrase(json.encodeToString(localSettingsMap), pass),
        )
        val remoteSettings = remoteEnvelope.settings
        if (remoteSettings != null && remoteSettings.modified > localSettings.settingsModified && remoteSettings.payload.isNotEmpty()) {
            val map = json.decodeFromString<Map<String, String>>(crypto.decryptWithPassphrase(remoteSettings.payload, pass))
            prefs.applySyncedSettings(map, remoteSettings.modified)
            mergedSettings = remoteSettings
        } else if (localSettings.settingsModified <= 0) {
            mergedSettings = remoteSettings ?: mergedSettings
        }


        val mergedEnvelope = SyncEnvelope(
            version = fileVersion,
            updated = now,
            collections = mergedCollections,
            memberships = mergedMemberships.sortedWith(compareBy({ it[0] }, { it[1] })),
            counters = mergedCounters,
            lastConnected = mergedLastConnected,
            settings = mergedSettings,
        )
        val jsonBytes = json.encodeToString(mergedEnvelope).toByteArray(Charsets.UTF_8)
        val existing = client.get(path)
        if (existing == null || !existing.contentEquals(jsonBytes)) {
            client.put(path, jsonBytes, "application/json; charset=utf-8")
        }


        connections.purgeDeletedBefore(now - 90L * 24 * 3600 * 1000)

        prefs.setSyncTime(now)
        return now
    }

    /**
     * Verifies the sync passphrase against one encrypted remote payload.
     *
     * Decryption is attempted before any local mutation so a wrong passphrase aborts the whole
     * run without partial local changes. An empty envelope needs no validation.
     */
    private fun validatePassphrase(envelope: SyncEnvelope, pass: String) {
        val sample = envelope.collections.values.flatten().firstOrNull { !it.deleted && it.payload.isNotEmpty() }
            ?: envelope.settings?.takeIf { it.payload.isNotEmpty() }
            ?: return
        try {
            val payload = if (sample is SyncItem) sample.payload else (sample as SyncSettingsBlob).payload
            crypto.decryptWithPassphrase(payload, pass)
        } catch (e: Throwable) {
            throw WebDavException(appContext.getString(R.string.webdav_wrong_passphrase))
        }
    }



    /**
     * Merges one collection using last-write-wins timestamps and tombstones.
     *
     * For every ID in the union of local rows, remote items, and local tombstones: a newer remote
     * live item is decoded and applied locally; a newer remote tombstone deletes the local row; a
     * newer local edit is re-encrypted for upload; and tombstones are retained until they can be
     * propagated. Local models are read through [localModels] so unchanged content is never
     * decoded from ciphertext unnecessarily.
     *
     * @param collection Collection name used to match local tombstones.
     * @param local Local item metadata keyed by ID.
     * @param localModels Local persisted models keyed by ID.
     * @param remote Remote encrypted items keyed by ID.
     * @param tombstones Local deletion tombstones keyed by item ID.
     * @param decode Decodes and decrypts a remote item into a local model.
     * @param encode Serializes a local model into plaintext JSON before encryption.
     * @param applyLocal Persists a decoded remote model locally.
     * @param deleteLocal Deletes a local model when a remote tombstone wins.
     * @return Merged encrypted items to upload in the next envelope.
     * @throws WebDavException When a remote payload cannot be decoded or decrypted.
     */
    private suspend fun <M : Any> mergeCollection(
        collection: String,
        local: Map<String, SyncItem>,
        localModels: Map<String, M>,
        remote: Map<String, SyncItem>,
        tombstones: Map<String, DeletedItemEntity>,
        decode: suspend (SyncItem) -> M,
        encode: suspend (M) -> String,
        applyLocal: suspend (M) -> Unit,
        deleteLocal: suspend (String) -> Unit,
    ): List<SyncItem> {
        val merged = LinkedHashMap<String, SyncItem>()
        val ids = (local.keys + remote.keys + tombstones.values.filter { it.collection == collection }.map { it.id }).toSet()

        for (id in ids) {
            val localItem = local[id]
            val localTomb = tombstones[id]?.takeIf { it.collection == collection }
            val remoteItem = remote[id]


            val localModified = maxOf(localItem?.modified ?: 0L, localTomb?.modified ?: 0L)
            val localIsTomb = localTomb != null && (localItem == null || localTomb.modified >= (localItem.modified))

            val remoteModified = remoteItem?.modified ?: 0L
            val remoteDeleted = remoteItem?.deleted == true

            if (remoteItem == null) {

                if (localIsTomb) {
                    merged[id] = SyncItem(id, localModified, deleted = true)
                } else if (localItem != null) {
                    val model = localModels[id] ?: continue
                    merged[id] = SyncItem(id, localItem.modified, deleted = false, payload = encryptPayload(encode(model)))
                }
                continue
            }

            if (remoteDeleted) {
                if (remoteModified >= localModified) {

                    if (!localIsTomb) {
                        deleteLocal(id)
                    }
                    merged[id] = remoteItem
                } else {

                    if (localIsTomb) merged[id] = SyncItem(id, localModified, deleted = true)
                    else {
                        val model = localModels[id]
                        if (model != null) {
                            merged[id] = SyncItem(id, localItem!!.modified, deleted = false, payload = encryptPayload(encode(model)))
                        }
                    }
                }
                continue
            }


            if (localIsTomb && localModified > remoteModified) {
                merged[id] = SyncItem(id, localModified, deleted = true)
                continue
            }
            if (localItem == null || remoteModified > localModified) {

                try {
                    val model = decode(remoteItem)
                    applyLocal(model)
                    if (localIsTomb) {

                    }
                    merged[id] = remoteItem
                } catch (e: Throwable) {
                    throw WebDavException(appContext.getString(R.string.webdav_decrypt_failed, e.message))
                }
            } else {

                val model = localModels[id]
                if (model != null) {
                    merged[id] = SyncItem(id, localItem.modified, deleted = false, payload = encryptPayload(encode(model)))
                } else {
                    merged[id] = remoteItem
                }
            }
        }
        return merged.values.toList()
    }


    private var cachedPassphrase: String? = null
    /**
     * Encrypts plaintext JSON with the sync passphrase cached for this run.
     *
     * @throws IllegalStateException If called before [initPassphrase].
     */
    private fun encryptPayload(payloadJson: String): String {
        val pass = cachedPassphrase ?: throw IllegalStateException("Passphrase not initialised")
        return crypto.encryptWithPassphrase(payloadJson, pass)
    }

    /** Serializes syncable terminal settings into a stable string map. */
    private fun settingsToMap(s: AppSettings): Map<String, String> = mapOf(
        Keys.DARK to s.darkTheme.toString(),
        Keys.TERMINAL_THEME to s.terminalTheme.toString(),
        Keys.TERMINAL_FONT to s.terminalFont,
        Keys.TERMINAL_FONT_SIZE to s.terminalFontSize.toString(),
        Keys.TERMINAL_MARGIN to s.terminalMargin.toString(),
        Keys.MARGIN_SELECTION to s.terminalMarginSelection.toString(),
        Keys.CURSOR_STYLE to s.cursorStyle.toString(),
        Keys.CURSOR_BLINK to s.cursorBlink.toString(),
        Keys.LOCK_CURSOR_STYLE to s.lockCursorStyle.toString(),
        Keys.KEYBAR_ROW1 to s.keyBarRow1,
        Keys.KEYBAR_ROW2 to s.keyBarRow2,
        Keys.KEYBAR_HAPTIC to s.keyBarHaptic.toString(),
        Keys.VOLUME_KEY_FONT_SIZE to s.volumeKeyFontSize.toString(),
        Keys.PINCH_ZOOM_FONT_SIZE to s.pinchZoomFontSize.toString(),
        Keys.KEEP_SCREEN_ON to s.keepScreenOn.toString(),
        Keys.UTF8 to s.utf8.toString(),
        Keys.EMULATOR_TYPE to s.emulatorType,
        Keys.BELL to s.bellMode.toString(),
        Keys.KEYBOARD_POSITION to s.popupKeyboardPosition.toString(),
        Keys.AUTOCOMPLETE to s.terminalAutocomplete.toString(),
        Keys.MOSH to s.moshServerCommand,
        Keys.AGENT to s.agentForwarding.toString(),
    )

    /** Stable property names used inside encrypted settings payloads. */
    private object Keys {
        const val DARK = "dark"
        const val TERMINAL_THEME = "terminalTheme"
        const val TERMINAL_FONT = "terminalFont"
        const val TERMINAL_FONT_SIZE = "terminalFontSize"
        const val TERMINAL_MARGIN = "terminalMargin"
        const val MARGIN_SELECTION = "marginSelection"
        const val CURSOR_STYLE = "cursorStyle"
        const val CURSOR_BLINK = "cursorBlink"
        const val LOCK_CURSOR_STYLE = "lockCursorStyle"
        const val KEYBAR_ROW1 = "keyBarRow1"
        const val KEYBAR_ROW2 = "keyBarRow2"
        const val KEYBAR_HAPTIC = "keyBarHaptic"
        const val VOLUME_KEY_FONT_SIZE = "volumeKeyFontSize"
        const val PINCH_ZOOM_FONT_SIZE = "pinchZoomFontSize"
        const val KEEP_SCREEN_ON = "keepScreenOn"
        const val UTF8 = "utf8"
        const val EMULATOR_TYPE = "emulatorType"
        const val BELL = "bellMode"
        const val KEYBOARD_POSITION = "keyboardPosition"
        const val AUTOCOMPLETE = "autocomplete"
        const val MOSH = "moshCommand"
        const val AGENT = "agentForwarding"
    }


    /** Caches the current passphrase for payload encryption during one sync run. */
    private fun initPassphrase(pass: String) { cachedPassphrase = pass }
}
