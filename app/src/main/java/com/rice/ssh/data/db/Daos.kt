package com.rice.ssh.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Room data-access object for saved connection rows.
 *
 * Exposes a sorted observable stream, one-shot reads, replace-style upserts, and deletion by ID.
 * Sorting is case-insensitive by nickname and address so the UI order matches the host list.
 */
@Dao
interface ConnectionDao {
    @Query("SELECT * FROM connections ORDER BY nickname COLLATE NOCASE, address COLLATE NOCASE")
    /** Observes connections sorted case-insensitively by nickname and address. */
    fun observeAll(): Flow<List<ConnectionEntity>>

    @Query("SELECT * FROM connections")
    suspend fun getAll(): List<ConnectionEntity>

    @Query("SELECT * FROM connections WHERE id = :id")
    suspend fun getById(id: String): ConnectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConnectionEntity)

    @Query("UPDATE connections SET sortOrder = :sortOrder, modified = :modified WHERE id = :id")
    /** Updates the custom display position and modification timestamp of one connection. */
    suspend fun updateSortOrder(id: String, sortOrder: Int, modified: Long)

    @Query("DELETE FROM connections WHERE id = :id")
    suspend fun deleteById(id: String)
}

/**
 * Room data-access object for connection folders.
 *
 * Folder names are returned in case-insensitive alphabetical order; upserts replace by primary
 * key and writes are expected to run off the main thread.
 */
@Dao
interface GroupDao {
    @Query("SELECT * FROM groups ORDER BY name COLLATE NOCASE")
    /** Observes folders sorted case-insensitively by name. */
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups")
    suspend fun getAll(): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun getById(id: String): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GroupEntity)

    @Query("UPDATE groups SET sortOrder = :sortOrder, modified = :modified WHERE id = :id")
    /** Updates the custom display position and modification timestamp of one group. */
    suspend fun updateSortOrder(id: String, sortOrder: Int, modified: Long)

    @Query("DELETE FROM groups WHERE id = :id")
    suspend fun deleteById(id: String)
}

/**
 * Room data-access object for the many-to-many connection-folder relation.
 *
 * The join table uses `(connectionId, groupId)` as a composite primary key. Mutation methods
 * are suspend functions so repository operations can replace memberships atomically.
 */
@Dao
interface MembershipDao {
    @Query("SELECT * FROM group_memberships")
    /** Observes every connection-folder membership pair. */
    fun observeAll(): Flow<List<MembershipEntity>>

    @Query("SELECT * FROM group_memberships")
    suspend fun getAll(): List<MembershipEntity>

    @Query("SELECT * FROM group_memberships WHERE connectionId = :connectionId")
    /** Returns all membership rows belonging to one connection. */
    suspend fun forConnection(connectionId: String): List<MembershipEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<MembershipEntity>)

    @Query("DELETE FROM group_memberships WHERE connectionId = :connectionId")
    /** Deletes every folder membership of a connection. */
    suspend fun deleteForConnection(connectionId: String)

    @Query("DELETE FROM group_memberships WHERE groupId = :groupId")
    /** Deletes every membership belonging to a folder. */
    suspend fun deleteForGroup(groupId: String)

    @Query("DELETE FROM group_memberships")
    /** Removes all membership rows; used before inserting a merged set. */
    suspend fun deleteAll()
}

/**
 * Room data-access object for authentication identity rows.
 *
 * Rows hold encrypted secret columns created by the repository layer; this DAO performs no
 * encryption and only persists and queries raw values ordered by name and username.
 */
@Dao
interface IdentityDao {
    @Query("SELECT * FROM identities ORDER BY nickname COLLATE NOCASE, username COLLATE NOCASE")
    /** Observes identities sorted case-insensitively by nickname and username. */
    fun observeAll(): Flow<List<IdentityEntity>>

    @Query("SELECT * FROM identities")
    suspend fun getAll(): List<IdentityEntity>

    @Query("SELECT * FROM identities WHERE id = :id")
    suspend fun getById(id: String): IdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: IdentityEntity)

    @Query("DELETE FROM identities WHERE id = :id")
    suspend fun deleteById(id: String)
}

/**
 * Room data-access object for reusable SSH key rows.
 *
 * Results are ordered by descending modification time so recently added keys appear first.
 * Private material remains encrypted in the stored columns.
 */
@Dao
interface SshKeyDao {
    @Query("SELECT * FROM ssh_keys ORDER BY modified DESC")
    /** Observes SSH keys most recently modified first. */
    fun observeAll(): Flow<List<SshKeyEntity>>

    @Query("SELECT * FROM ssh_keys ORDER BY modified DESC")
    suspend fun getAll(): List<SshKeyEntity>

    @Query("SELECT * FROM ssh_keys WHERE id = :id")
    suspend fun getById(id: String): SshKeyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SshKeyEntity)

    @Query("DELETE FROM ssh_keys WHERE id = :id")
    suspend fun deleteById(id: String)
}

/**
 * Room data-access object for user-created command and script rows.
 *
 * Provides CRUD operations and a bulk clear used when replacing custom entries from sync or user
 * action. Usage counters are intentionally no longer stored or updated.
 */
@Dao
interface SnippetDao {
    @Query("SELECT * FROM snippets ORDER BY name COLLATE NOCASE, content COLLATE NOCASE")
    /** Observes custom commands sorted case-insensitively by name and content. */
    fun observeAll(): Flow<List<SnippetEntity>>

    @Query("SELECT * FROM snippets ORDER BY name COLLATE NOCASE, content COLLATE NOCASE")
    suspend fun getAll(): List<SnippetEntity>

    @Query("SELECT * FROM snippets WHERE id = :id")
    suspend fun getById(id: String): SnippetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SnippetEntity)

    @Query("DELETE FROM snippets WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM snippets")
    /** Deletes all custom command rows in one statement. */
    suspend fun clear()
}

/**
 * Room data-access object for user-created command categories.
 *
 * Built-in categories are defined in [com.rice.ssh.data.CommandCatalog] and are never stored in
 * this table. Rows are ordered by their user-defined sort index and name.
 */
@Dao
interface CommandCategoryDao {
    @Query("SELECT * FROM command_categories ORDER BY sortOrder, name COLLATE NOCASE")
    /** Observes user-created categories in display order. */
    fun observeAll(): Flow<List<CommandCategoryEntity>>

    @Query("SELECT * FROM command_categories ORDER BY sortOrder, name COLLATE NOCASE")
    suspend fun getAll(): List<CommandCategoryEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM command_categories")
    suspend fun maxSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CommandCategoryEntity)

    @Query("DELETE FROM command_categories WHERE id = :id")
    suspend fun deleteById(id: String)
}

/**
 * Room data-access object for SSH port-forward rules.
 *
 * Results are ordered by name. Deleting a connection can remove all of its rules through
 * [deleteForConnection] without iterating in the caller.
 */
@Dao
interface PortForwardDao {
    @Query("SELECT * FROM port_forwards ORDER BY name COLLATE NOCASE")
    /** Observes port-forward rules sorted case-insensitively by name. */
    fun observeAll(): Flow<List<PortForwardEntity>>

    @Query("SELECT * FROM port_forwards")
    suspend fun getAll(): List<PortForwardEntity>

    @Query("SELECT * FROM port_forwards WHERE id = :id")
    suspend fun getById(id: String): PortForwardEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PortForwardEntity)

    @Query("DELETE FROM port_forwards WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM port_forwards WHERE connectionId = :connectionId")
    /** Deletes every port-forward rule attached to a connection. */
    suspend fun deleteForConnection(connectionId: String)
}

/**
 * Room data-access object for trusted SSH host keys.
 *
 * Host keys are keyed by the `host:port` string stored in the `key` column, which is quoted in
 * SQL because `key` is a reserved word.
 */
@Dao
interface HostKeyDao {
    @Query("SELECT * FROM host_keys ORDER BY modified DESC")
    /** Observes trusted host keys most recently verified first. */
    fun observeAll(): Flow<List<HostKeyEntity>>

    @Query("SELECT * FROM host_keys WHERE `key` = :key")
    /** Looks up a trusted host key by its `host:port` identifier. */
    suspend fun get(key: String): HostKeyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: HostKeyEntity)

    @Query("DELETE FROM host_keys WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("SELECT COUNT(*) FROM host_keys")
    /** Returns the number of trusted host keys. */
    suspend fun count(): Int

    @Query("DELETE FROM host_keys")
    suspend fun clearAll()
}

/**
 * Room data-access object for connection usage counters.
 *
 * Only counters with a positive count are exposed to the UI. Callers replace the stored count
 * after computing an increment or merged maximum.
 */
@Dao
interface ConnectionCounterDao {
    @Query("SELECT * FROM connection_counters WHERE count > 0 ORDER BY count DESC")
    /** Observes positive usage counters ordered from most to least used. */
    fun observeAll(): Flow<List<ConnectionCounterEntity>>

    @Query("SELECT * FROM connection_counters WHERE count > 0 ORDER BY count DESC")
    suspend fun getAll(): List<ConnectionCounterEntity>

    @Query("SELECT * FROM connection_counters WHERE connectionId = :connectionId")
    suspend fun get(connectionId: String): ConnectionCounterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConnectionCounterEntity)

    @Query("DELETE FROM connection_counters WHERE connectionId = :connectionId")
    suspend fun delete(connectionId: String)
}

/**
 * Room data-access object for sync deletion tombstones.
 *
 * Tombstones record removed item IDs and their collection so deletions can win last-write-wins
 * merges. Old rows are purged after the sync retention period.
 */
@Dao
interface DeletedItemDao {
    @Query("SELECT * FROM deleted_items")
    suspend fun getAll(): List<DeletedItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DeletedItemEntity)

    @Query("DELETE FROM deleted_items WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM deleted_items WHERE modified < :before")
    /** Deletes tombstones whose modification time is older than [before]. */
    suspend fun purgeOlderThan(before: Long)
}
