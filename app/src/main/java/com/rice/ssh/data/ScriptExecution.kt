package com.rice.ssh.data

import kotlinx.coroutines.delay
import java.util.Base64

/**
 * Shared terminal payload builder for quick commands and scripts.
 *
 * Any content containing a line whose first non-whitespace character is `#` is treated as a
 * script. Shell scripts are executed in the current interactive shell after terminal echo and
 * prompts have been hidden, so `cd`, `sudo su`, and other interactive commands keep working.
 * Non-shell scripts are streamed through a here-document to their interpreter. Plain commands
 * are written unchanged.
 */
object ScriptExecution {
    /** Default pause between disabling terminal echo and sending the hidden payload. */
    const val DEFAULT_STAGE_DELAY_MS = 240L

    /** Interpreters that should receive a here-document instead of running as shell commands. */
    private val NON_SHELL_INTERPRETERS = setOf("python", "python3", "node", "nodejs", "perl", "ruby")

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
     * Non-shell scripts are streamed through a here-document to their interpreter. Shell scripts
     * run in the active interactive shell with echo and prompts hidden, preserving shell state and
     * interactive commands such as `sudo su`.
     */
    suspend fun send(
        content: String,
        stageDelayMs: Long = DEFAULT_STAGE_DELAY_MS,
        write: (ByteArray) -> Unit,
    ) {
        val normalized = content.replace("\r\n", "\n").trimEnd('\n')
        if (!isScript(normalized)) {
            write(terminalBytes(normalized + "\n"))
            return
        }
        if (isPowerShell(normalized)) {
            val encoded = Base64.getEncoder().encodeToString(normalized.toByteArray(Charsets.UTF_16LE))
            write(terminalBytes("powershell -NoLogo -NoProfile -EncodedCommand $encoded\n"))
            return
        }

        write(terminalBytes("stty -echo 2>/dev/null\n"))
        delay(stageDelayMs)
        val interpreter = interpreterFor(normalized)
        val hiddenPayload = if (interpreter in NON_SHELL_INTERPRETERS) {
            buildInterpreterPayload(normalized, interpreter)
        } else {
            buildShellPayload(normalized)
        }
        write(terminalBytes(hiddenPayload))
    }

    /**
     * Builds a payload that blanks the active prompt, clears the echoed prelude, runs the script,
     * and restores prompts and echo. Shell scripts stay in the current shell so directory changes
     * and interactive programs behave like manually entered commands.
     */
    private fun buildShellPayload(normalized: String): String {
        val lines = normalized.split('\n')
        val interactiveIndex = lines.indexOfFirst(::isInteractiveShellLine)
        return buildString {
            append(prelude())
            if (interactiveIndex < 0) {
                lines.forEach { append(it).append('\n') }
                append(restorePrompt())
            } else {
                lines.take(interactiveIndex).forEach { append(it).append('\n') }
                append(lines[interactiveIndex].trimEnd())
                append("; ")
                append(restorePrompt())
                val remaining = lines.drop(interactiveIndex + 1)
                // The nested login shell consumes these lines from the terminal queue. Run them
                // inside one brace group so `cd` persists, and restore echo for manual typing.
                append("PS2=; {\n")
                append("printf '\\033[2K\\r'\n")
                remaining.forEach { append(it).append('\n') }
                append("}; stty echo 2>/dev/null\n")
            }
        }
    }

    /** Builds a hidden here-document payload for Python, Node, Perl, or Ruby scripts. */
    private fun buildInterpreterPayload(normalized: String, interpreter: String): String {
        var marker = "__RICE_SSH_SCRIPT_EOF__"
        while (normalized.contains(marker)) marker += "_X"
        return buildString {
            append(prelude())
            append(interpreter)
            append(" <<'")
            append(marker)
            append("'\n")
            append(normalized)
            append('\n')
            append(marker)
            append('\n')
            append(restorePrompt())
        }
    }

    /** Hidden setup that blanks prompts and clears the initial echoed `stty` command line. */
    private fun prelude(): String =
        "__rp1=\$PS1; __rp2=\$PS2; PS1=; PS2=; " +
            "printf '\\033[2K\\r\\033[1A\\033[2K\\r'\n"

    /** Restores the saved prompt variables and terminal echo after script completion. */
    private fun restorePrompt(): String =
        "PS1=\$__rp1; PS2=\$__rp2; stty echo 2>/dev/null\n"

    /** Returns whether [line] starts an interactive shell such as `sudo su` or `sudo -i`. */
    private fun isInteractiveShellLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return false
        if (SUDO_LOGIN_SHELL.containsMatchIn(trimmed)) return true
        return SU_INTERACTIVE.containsMatchIn(trimmed) && !SHELL_COMMAND_FLAG.containsMatchIn(trimmed)
    }

    /** Extracts a safe interpreter name from a shebang, defaulting to bash. */
    fun interpreterFor(content: String): String {
        val first = content.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (!first.startsWith("#!")) return "bash"
        val tokens = first.removePrefix("#!").trim().split(WHITESPACE)
        val firstToken = tokens.firstOrNull().orEmpty()
        val candidate = if (firstToken.substringAfterLast('/') == "env") {
            tokens.drop(1).firstOrNull { !it.startsWith("-") }.orEmpty()
        } else {
            firstToken.substringAfterLast('/')
        }
        return candidate.takeIf { INTERPRETER_NAME.matches(it) } ?: "bash"
    }

    /** Converts LF text to CR bytes expected by an interactive remote terminal. */
    private fun terminalBytes(text: String): ByteArray =
        text.replace("\r\n", "\n").replace("\n", "\r").toByteArray(Charsets.UTF_8)

    private val SU_INTERACTIVE = Regex("""^(?:sudo\s+)?su(?:\s|$)""")
    private val SUDO_LOGIN_SHELL = Regex("""^sudo\s+(?:-i|-s|--login|--shell)(?:\s|$)""")
    private val SHELL_COMMAND_FLAG = Regex("""\s-c(?:\s|$)""")
    private val WHITESPACE = Regex("""\s+""")
    private val INTERPRETER_NAME = Regex("""[A-Za-z0-9._-]+""")
}