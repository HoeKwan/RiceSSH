package com.rice.ssh.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.rice.ssh.data.CommandCatalog

@Database(
    entities = [
        ConnectionEntity::class,
        GroupEntity::class,
        MembershipEntity::class,
        IdentityEntity::class,
        SshKeyEntity::class,
        SnippetEntity::class,
        CommandCategoryEntity::class,
        PortForwardEntity::class,
        HostKeyEntity::class,
        ConnectionCounterEntity::class,
        DeletedItemEntity::class,
    ],
    version = 10,
    exportSchema = false,
)
/**
 * Room database for all persistent RiceSSH data.
 *
 * The database stores connections, groups, identities, SSH keys, custom commands and scripts,
 * port forwards, host keys, usage counters, and sync tombstones. Schema changes are applied
 * through explicit migrations so user data is preserved across released versions.
 *
 * Schema version: 10.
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
    /** Returns data-access methods for user-created command categories. */
    abstract fun commandCategoryDao(): CommandCategoryDao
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
         * Adds connection category assignments and migrates custom commands to categorized rows.
         *
         * The legacy `snippets.useCount` column is removed by rebuilding the table so existing
         * custom commands survive with the default `custom` category.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE connections ADD COLUMN snippetCategories TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS snippets_new (" +
                        "id TEXT NOT NULL, name TEXT NOT NULL, content TEXT NOT NULL, " +
                        "categoryId TEXT NOT NULL, modified INTEGER NOT NULL, PRIMARY KEY(id))",
                )
                db.execSQL(
                    "INSERT INTO snippets_new (id, name, content, categoryId, modified) " +
                        "SELECT id, name, content, 'custom', modified FROM snippets",
                )
                db.execSQL("DROP TABLE snippets")
                db.execSQL("ALTER TABLE snippets_new RENAME TO snippets")
            }
        }

        /**
         * Adds custom command categories and migrates legacy custom category identifiers.
         *
         * The obsolete built-in `custom` category identifier is converted to the blank
         * uncategorized identifier so existing user-created entries remain uncategorized by
         * default and appear directly in the terminal menu.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE snippets SET categoryId = '' WHERE categoryId = 'custom'")
                db.execSQL(
                    "UPDATE connections SET snippetCategories = " +
                        "TRIM(REPLACE(',' || snippetCategories || ',', ',custom,', ','), ',')",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS command_categories (" +
                        "id TEXT NOT NULL, name TEXT NOT NULL, sortOrder INTEGER NOT NULL, " +
                        "modified INTEGER NOT NULL, PRIMARY KEY(id))",
                )
            }
        }

        /**
         * Removes command/script type metadata and the retired Linux Backup category.
         *
         * The snippets table is rebuilt without the `kind` column so existing custom commands
         * survive untouched. Entries and connection assignments referencing the removed
         * `linux-backup` category fall back to the uncategorized state.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE snippets SET categoryId = '' WHERE categoryId = 'linux-backup'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS snippets_new (" +
                        "id TEXT NOT NULL, name TEXT NOT NULL, content TEXT NOT NULL, " +
                        "categoryId TEXT NOT NULL, modified INTEGER NOT NULL, PRIMARY KEY(id))",
                )
                db.execSQL(
                    "INSERT INTO snippets_new (id, name, content, categoryId, modified) " +
                        "SELECT id, name, content, categoryId, modified FROM snippets",
                )
                db.execSQL("DROP TABLE snippets")
                db.execSQL("ALTER TABLE snippets_new RENAME TO snippets")
                db.execSQL(
                    "UPDATE connections SET snippetCategories = " +
                        "TRIM(REPLACE(',' || snippetCategories || ',', ',linux-backup,', ','), ',')",
                )
            }
        }

        /**
         * Adds the optional [SnippetEntity.description] column used by custom commands.
         *
         * The table is rebuilt to match Room's generated schema exactly while preserving
         * existing rows with an empty description.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS snippets_new (" +
                        "id TEXT NOT NULL, name TEXT NOT NULL, content TEXT NOT NULL, " +
                        "categoryId TEXT NOT NULL, description TEXT NOT NULL, " +
                        "modified INTEGER NOT NULL, PRIMARY KEY(id))",
                )
                db.execSQL(
                    "INSERT INTO snippets_new (id, name, content, categoryId, description, modified) " +
                        "SELECT id, name, content, categoryId, '', modified FROM snippets",
                )
                db.execSQL("DROP TABLE snippets")
                db.execSQL("ALTER TABLE snippets_new RENAME TO snippets")
            }
        }

        /**
         * Merges the former Linux domain categories into the single `linux` category.
         *
         * Custom commands and per-connection category assignments are rewritten to the unified
         * identifier, with duplicates removed from connection assignment lists.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE snippets SET categoryId = 'linux' WHERE categoryId IN (" +
                        "'linux-system', 'linux-network', 'linux-files', " +
                        "'linux-ops', 'linux-users', 'linux-logs')",
                )
                db.execSQL("UPDATE snippets SET categoryId = '' WHERE categoryId = 'linux-backup'")

                val updates = mutableListOf<Pair<String, String>>()
                db.query("SELECT id, snippetCategories FROM connections").use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow("id")
                    val categoriesIndex = cursor.getColumnIndexOrThrow("snippetCategories")
                    while (cursor.moveToNext()) {
                        val raw = cursor.getString(categoriesIndex).orEmpty()
                        val normalized = raw.split(',')
                            .map { CommandCatalog.normalizeCategoryId(it.trim()) }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(",")
                        if (normalized != raw) {
                            updates += cursor.getString(idIndex) to normalized
                        }
                    }
                }
                updates.forEach { (id, categories) ->
                    db.execSQL(
                        "UPDATE connections SET snippetCategories = ? WHERE id = ?",
                        arrayOf(categories, id),
                    )
                }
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
        ).addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10).build()
    }
}
