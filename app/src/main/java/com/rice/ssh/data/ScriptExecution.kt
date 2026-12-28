package com.rice.ssh.data

import kotlinx.coroutines.delay
import java.util.Base64

/**
 * Shared terminal payload builder for commands and multi-line scripts.
 *
 * Any content containing a line whose first non-whitespace character is `#` is treated as a
 * script. Scripts are sent in one here-document batch after terminal echo and secondary prompts
 * have been disabled, so their body neither appears in the terminal nor executes line by line.
 * Plain commands are written unchanged.
 */
object ScriptExecution {
    /** Default pause between disabling terminal echo and sending the script body. */
    const val DEFAULT_STAGE_DELAY_MS = 240L

    /**
     * Returns whether [content] should be treated as a script.
     *
     * A line starting with `#` after leading whitespace marks the entry as a script; there is no
     * separate persisted command/script type.
     */
    fun isScript(content: String): Boolean =
        content.lineSequence().any { it.trimStart().startsWith("#") }

    /** Returns whether [content] is a PowerShell script based on a `# ... PowerShell` header. */
    fun isPowerShell(content: String): Boolean =
        content.lineSequence().any { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("#") && trimmed.contains("PowerShell", ignoreCase = true)
        }

    /**
     * Sends command or script [content] to an interactive shell using [write].
     *
     * Plain commands are written directly. PowerShell scripts use a single encoded command line.
     * POSIX-style scripts first disable echo/prompts, pause for the remote shell to apply them,
     * then stream the full script inside a quoted here-document to a single interpreter process.
     * Echo and prompts are restored immediately after that process exits.
     */
    suspend fun send(
        content: String,
        stageDelayMs: Long = DEFAULT_STAGE_DELAY_MS,
        write: (ByteArray) -> Unit,
    ) {
        val normalized = content.replace("\r\n", "\n").trimEnd('\n')
        if (!isScript(content)) {
            write(terminalBytes(normalized + "\n"))
            return
        }
        if (isPowerShell(content)) {
            val encoded = Base64.getEncoder().encodeToString(normalized.toByteArray(Charsets.UTF_16LE))
            write(terminalBytes("powershell -NoLogo -NoProfile -EncodedCommand $encoded\n"))
            return
        }

        val interpreter = interpreterFor(normalized)
        var marker = "__RICE_SSH_SCRIPT_EOF__"
        while (normalized.contains(marker)) marker += "_X"

        val prelude =
            "__rp1=\$PS1; __rp2=\$PS2; PS1=; PS2=; stty -echo 2>/dev/null; " +
                "printf '\\033[1A\\033[2K\\r'"
        val body = buildString {
            append(interpreter)
            append(" <<'")
            append(marker)
            append("'\n")
            append(normalized)
            append('\n')
            append(marker)
            append('\n')
            append("PS1=\$__rp1; PS2=\$__rp2; stty echo 2>/dev/null\n")
        }

        write(terminalBytes(prelude + "\n"))
        delay(stageDelayMs)
        write(terminalBytes(body))
    }

    /** Extracts a safe interpreter name from a shebang, defaulting to bash. */
    fun interpreterFor(content: String): String {
        val first = content.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (!first.startsWith("#!")) return "bash"
        val tokens = first.removePrefix("#!").trim().split(Regex("\\s+"))
        val firstToken = tokens.firstOrNull().orEmpty()
        val candidate = if (firstToken.substringAfterLast('/') == "env") {
            tokens.drop(1).firstOrNull { !it.startsWith("-") }.orEmpty()
        } else {
            firstToken.substringAfterLast('/')
        }
        return candidate.takeIf { it.matches(Regex("[A-Za-z0-9._-]+")) } ?: "bash"
    }

    /** Converts LF text to CR bytes expected by an interactive remote terminal. */
    private fun terminalBytes(text: String): ByteArray =
        text.replace("\r\n", "\n").replace("\n", "\r").toByteArray(Charsets.UTF_8)
}