package com.rice.ssh.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConnectionEntity::class,
        GroupEntity::class,
        MembershipEntity::class,
        IdentityEntity::class,
        SshKeyEntity::class,
        SnippetEntity::class,
        PortForwardEntity::class,
        HostKeyEntity::class,
        ConnectionCounterEntity::class,
        DeletedItemEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
/**
 * Room database for all persistent RiceSSH data.
 *
 * The database stores connections, groups, identities, SSH keys, scripts, port forwards, host
 * keys, usage counters, and sync tombstones. Version changes intentionally use destructive
 * migration because the application has no released data compatibility contract.
 *
 * Schema version: 4.
 */
abstract class RiceDatabase : RoomDatabase() {
    /** Returns data-access methods for saved connections. */
    abstract fun connectionDao(): ConnectionDao
    /** Returns data-access methods for connection groups. */
    abstract fun groupDao(): GroupDao
    /** Returns data-access methods for connection-group memberships. */
    abstract fun membershipDao(): MembershipDao
    /** Returns data-access methods for authentication identities. */
    abstract fun identityDao(): IdentityDao
    /** Returns data-access methods for reusable SSH keys. */
    abstract fun sshKeyDao(): SshKeyDao
    /** Returns data-access methods for command scripts. */
    abstract fun snippetDao(): SnippetDao
    /** Returns data-access methods for port-forward rules. */
    abstract fun portForwardDao(): PortForwardDao
    /** Returns data-access methods for trusted host keys. */
    abstract fun hostKeyDao(): HostKeyDao
    /** Returns data-access methods for connection usage counters. */
    abstract fun counterDao(): ConnectionCounterDao
    /** Returns data-access methods for sync deletion tombstones. */
    abstract fun deletedItemDao(): DeletedItemDao

    companion object {
        /**
         * Builds the Room database using a destructive fallback for schema changes.
         *
         * Destructive migration is acceptable while the project is in development and avoids carrying
         * legacy migration code. The database file is named `ricessh.db`.
         *
         * @param context Any context; the application context is used internally.
         * @return Configured singleton-style database instance.
         */
        fun build(context: Context): RiceDatabase = Room.databaseBuilder(
            context.applicationContext,
            RiceDatabase::class.java,
            "ricessh.db",
        ).fallbackToDestructiveMigration().build()
    }
}
