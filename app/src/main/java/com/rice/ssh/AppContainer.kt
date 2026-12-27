package com.rice.ssh

import android.content.Context
import com.rice.ssh.data.CryptoManager
import com.rice.ssh.data.db.RiceDatabase
import com.rice.ssh.data.AppPrefs
import com.rice.ssh.data.ConnectionRepository
import com.rice.ssh.data.HostKeyRepository
import com.rice.ssh.data.IdentityRepository
import com.rice.ssh.data.PortForwardRepository
import com.rice.ssh.data.SnippetRepository
import com.rice.ssh.data.SshKeyRepository
import com.rice.ssh.data.sync.SyncManager
import com.rice.ssh.data.update.UpdateManager
import com.rice.ssh.service.AppNotifications
import com.rice.ssh.ssh.SessionManager

/**
 * Application-wide dependency container.
 *
 * [RiceApp] creates exactly one instance and owns it for the process lifetime. The container
 * wires together local preferences, encrypted storage, Room repositories, background sync,
 * notifications, and the live-session manager so that UI and services share the same instances.
 *
 * @property context Application context used to access DataStore, Room, and system services.
 * @property prefs Typed DataStore accessor for user settings and sync metadata.
 * @property crypto Cryptographic helper for local secrets and portable sync payloads.
 * @property database Room database holding connections, identities, keys, scripts, and forwards.
 * @property connectionRepo Repository for saved connection profiles and groups.
 * @property identityRepo Repository for authentication identities with encrypted secrets.
 * @property sshKeyRepo Repository for reusable SSH key pairs.
 * @property snippetRepo Repository for reusable command scripts.
 * @property portForwardRepo Repository for SSH port-forward rules.
 * @property hostKeyRepo Repository for trusted SSH host keys.
 * @property syncManager Two-way encrypted WebDAV synchronisation coordinator.
 * @property updateManager GitHub Releases update checker and APK download coordinator.
 * @property notifications Notification channel helper for session and bell alerts.
 * @property sessionManager Manager that owns all live terminal sessions.
 */
class AppContainer(val context: Context) {
    /** Typed preference accessor backed by the application DataStore. */
    val prefs = AppPrefs(context)
    /** Cryptographic helper shared by repositories and sync. */
    val crypto = CryptoManager()
    /** Room database instance for all persisted application data. */
    val database: RiceDatabase = RiceDatabase.build(context)
    /** Repository for saved connections and folder groups. */
    val connectionRepo = ConnectionRepository(database, context)
    /** Repository for identities and their encrypted credentials. */
    val identityRepo = IdentityRepository(database, crypto)
    /** Repository for reusable SSH key pairs. */
    val sshKeyRepo = SshKeyRepository(database, crypto)
    /** Repository for reusable command scripts. */
    val snippetRepo = SnippetRepository(database)
    /** Repository for port-forward rules attached to connections. */
    val portForwardRepo = PortForwardRepository(database, context)
    /** Repository for trusted host-key records. */
    val hostKeyRepo = HostKeyRepository(database)
    /** WebDAV synchronisation coordinator shared across UI and background work. */
    val syncManager = SyncManager(connectionRepo, identityRepo, sshKeyRepo, snippetRepo, portForwardRepo, prefs, crypto, context)
    /** GitHub Releases update checker and APK download coordinator. */
    val updateManager = UpdateManager(context)
    /** Notification helper for session status and terminal bell events. */
    val notifications = AppNotifications(context)
    /** Manager responsible for creating, tracking, and closing live sessions. */
    val sessionManager = SessionManager(this)
}
