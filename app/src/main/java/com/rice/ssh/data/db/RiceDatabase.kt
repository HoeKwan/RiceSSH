package com.rice.ssh.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    version = 5,
    exportSchema = false,
)
/**
 * Room database for all persistent RiceSSH data.
 *
 * The database stores connections, groups, identities, SSH keys, scripts, port forwards, host
 * keys, usage counters, and sync tombstones. Schema changes are applied through explicit
 * migrations so user data is preserved across released versions.
 *
 * Schema version: 5.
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
         * Adds creation timestamps, custom sort positions, and last-connected timestamps.
         *
         * Existing rows are backfilled from their modification timestamps and SQLite row order so
         * upgraded installations retain a stable custom ordering matching their prior list.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val now = System.currentTimeMillis()
                db.execSQL("ALTER TABLE connections ADD COLUMN created INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE connections ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE connections SET created = CASE WHEN modified > 0 THEN modified ELSE $now END")
                db.execSQL("UPDATE connections SET sortOrder = rowid")
                db.execSQL("ALTER TABLE groups ADD COLUMN created INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE groups ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE groups SET created = CASE WHEN modified > 0 THEN modified ELSE $now END")
                db.execSQL("UPDATE groups SET sortOrder = rowid")
                db.execSQL("ALTER TABLE connection_counters ADD COLUMN lastConnected INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Builds the Room database and registers all schema migrations.
         *
         * The database file is named `ricessh.db`.
         *
         * @param context Any context; the application context is used internally.
         * @return Configured singleton-style database instance.
         */
        fun build(context: Context): RiceDatabase = Room.databaseBuilder(
            context.applicationContext,
            RiceDatabase::class.java,
            "ricessh.db",
        ).addMigrations(MIGRATION_4_5).build()
    }
}
