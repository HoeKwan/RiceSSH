package com.rice.ssh.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.ForwardMode
import com.rice.ssh.data.PortForward
import com.rice.ssh.data.SshKey

@Composable
/** Returns the display label for a connection transport type. */
fun connectionTypeLabel(type: ConnectionType): String = when (type) {
    ConnectionType.SSH -> "SSH"
    ConnectionType.MOSH -> "Mosh"
    ConnectionType.LOCAL -> stringResource(R.string.type_local)
    ConnectionType.TELNET -> "Telnet"
}

@Composable
/** Returns a short protocol subtitle used under a connection title. */
fun connectionSubtitle(connection: Connection): String = when (connection.type) {
    ConnectionType.LOCAL -> stringResource(R.string.type_local_device)
    ConnectionType.MOSH -> "Mosh"
    ConnectionType.TELNET -> "Telnet"
    ConnectionType.SSH -> "SSH"
}

@Composable
/** Returns the key name or a localized unnamed placeholder. */
fun sshKeyDisplayName(key: SshKey): String =
    key.name.ifBlank { stringResource(R.string.keys_unnamed) }

@Composable
/** Formats key algorithm and bit size, degrading gracefully when metadata is missing. */
fun sshKeySummary(key: SshKey): String = when {
    key.algorithm.isNotBlank() && key.bits > 0 -> stringResource(R.string.keys_summary, key.algorithm, key.bits)
    key.algorithm.isNotBlank() -> key.algorithm
    else -> stringResource(R.string.keys_summary_fallback)
}

@Composable
/** Formats a compact key type label such as RSA2048 or ED25519 for dense list subtitles. */
fun sshKeyTypeLabel(key: SshKey): String {
    val algorithm = key.algorithm.trim().uppercase()
        .removePrefix("SSH-")
        .replace("_", "")
        .replace("-", "")
    if (algorithm.isBlank()) return stringResource(R.string.keys_summary_fallback)
    val hasEmbeddedBits = algorithm.any { it.isDigit() }
    return if (!hasEmbeddedBits && key.bits > 0 && (algorithm == "RSA" || algorithm.contains("ECDSA"))) {
        "$algorithm${key.bits}"
    } else {
        algorithm
    }
}

@Composable
/** Builds a human-readable endpoint summary for a local, remote, or SOCKS port forward. */
fun portForwardDescription(forward: PortForward, connectionAddress: String?): String = when (forward.mode) {
    ForwardMode.LOCAL -> stringResource(
        R.string.pf_desc_local,
        forward.localPort,
        forward.host.ifBlank { connectionAddress ?: "?" },
        forward.remotePort,
    )
    ForwardMode.REMOTE -> stringResource(
        R.string.pf_desc_remote,
        connectionAddress ?: "?",
        forward.localPort,
        forward.host,
        forward.remotePort,
    )
    ForwardMode.SOCKS -> stringResource(R.string.pf_desc_socks, forward.localPort)
}
