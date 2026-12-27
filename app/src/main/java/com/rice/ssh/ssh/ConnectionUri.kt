package com.rice.ssh.ssh

import android.content.Context
import android.net.Uri
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import java.util.UUID

/**
 * Result of parsing a connection URI from an incoming intent or quick-connect input.
 *
 * @property type Transport protocol derived from the URI scheme.
 * @property host Host name, IP address, or saved connection UUID from the authority.
 * @property port Explicit URI port or the protocol default.
 * @property username Optional user-info login name.
 * @property savedId Non-null when [host] is a valid UUID referencing a saved connection or forward.
 */
data class ParsedConnectionUri(
    val type: ConnectionType,
    val host: String,
    val port: Int,
    val username: String?,

    val savedId: String?,
)

/**
 * Parses `ssh://`, `sftp://`, `ssh-forward://`, `mosh://`, `local://`, or `telnet://` URIs.
 *
 * Handles bracketed IPv6 hosts, protocol default ports, optional `user:password@` user info, and
 * UUID authorities used to reference saved entities. Password text is returned separately so
 * callers can pass it as an ephemeral credential rather than storing it in the parsed model.
 *
 * @param context Context used for localized validation errors.
 * @param uri URI to parse.
 * @return Parsed URI data and an optional plaintext password.
 * @throws IllegalArgumentException When the scheme is missing or unsupported.
 */
fun parseConnectionUri(context: Context, uri: Uri): Pair<ParsedConnectionUri, String?> {
    val scheme = uri.scheme?.lowercase() ?: throw IllegalArgumentException(context.getString(R.string.conn_uri_missing_scheme))
    val type = when (scheme) {
        "ssh", "sftp" -> ConnectionType.SSH
        "ssh-forward" -> ConnectionType.SSH
        "mosh" -> ConnectionType.MOSH
        "local" -> ConnectionType.LOCAL
        "telnet" -> ConnectionType.TELNET
        else -> throw IllegalArgumentException(context.getString(R.string.conn_uri_unknown_scheme, scheme))
    }
    val rawHost = (uri.host ?: "").let { if (it.startsWith("[") && it.endsWith("]")) it.substring(1, it.length - 1) else it }
    val port = if (uri.port != -1) uri.port else if (type == ConnectionType.TELNET) 23 else 22
    val userInfo = uri.userInfo
    val username = userInfo?.substringBefore(':')?.takeIf { it.isNotEmpty() }
    val password = userInfo?.substringAfter(':', "")?.takeIf { it.isNotEmpty() }
    val savedId = rawHost.takeIf { host -> runCatching { UUID.fromString(host) }.isSuccess }
    return ParsedConnectionUri(
        type = type,
        host = rawHost,
        port = port,
        username = username,
        savedId = savedId,
    ) to password
}

/** Builds a temporary unsaved connection from parsed URI fields. */
fun ParsedConnectionUri.toTransientConnection(): Connection = Connection(
    id = UUID.randomUUID().toString(),
    nickname = "",
    address = host,
    port = port,
    type = type,
)
