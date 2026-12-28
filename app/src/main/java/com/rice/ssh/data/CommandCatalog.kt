package com.rice.ssh.data

/** Stable identifier used for commands and scripts that have no category assigned. */
const val UNCATEGORIZED_COMMAND_CATEGORY_ID = ""

/** Sync collection key for user-created command categories. */
const val COL_COMMAND_CATEGORIES = "command_categories"

/**
 * Distinguishes single-line commands from multi-line scripts inside the shared library.
 *
 * @property storage Persisted integer value stored in Room and sync payloads.
 */
enum class CommandKind(val storage: Int) {
    /** A single shell or PowerShell command intended for quick execution. */
    COMMAND(0),
    /** A multi-line shell or PowerShell script with control flow and output. */
    SCRIPT(1);

    companion object {
        /** Converts a persisted integer back to a [CommandKind], defaulting to command. */
        fun fromStorage(value: Int): CommandKind = entries.firstOrNull { it.storage == value } ?: COMMAND
    }
}

/**
 * A logical group of commands and scripts shown in the command library and terminal menu.
 *
 * Built-in category identifiers are stable strings stored on custom snippets and connections, so
 * they must not change across releases. User-created categories share this model with [builtIn]
 * set to false and keep their single user-supplied name for both languages.
 *
 * @property id Stable category identifier.
 * @property nameEn English display name.
 * @property nameZh Simplified Chinese display name.
 * @property builtIn Whether this category is bundled with the application.
 */
data class CommandCategory(
    val id: String,
    val nameEn: String,
    val nameZh: String,
    val builtIn: Boolean = true,
)

/**
 * A built-in command or script bundled with the application.
 *
 * Built-in content is immutable, ships with every installation, and is intentionally written in
 * English so command and script names, comments, and output remain recognizable across server
 * environments. Several scripts are adapted from the xuanz54/Shell operational collection.
 *
 * @property id Stable built-in identifier used when running or duplicating the entry.
 * @property categoryId Identifier of the owning category.
 * @property kind Whether this entry is a one-line command or a multi-line script.
 * @property name English display name.
 * @property description Short English explanation of what the command or script does.
 * @property content Shell, Bash, or PowerShell command or script body.
 */
data class BuiltInCommand(
    val id: String,
    val categoryId: String,
    val kind: CommandKind,
    val name: String,
    val description: String,
    val content: String,
)

/**
 * Runtime view of a command or script available for display and execution.
 *
 * Built-in entries and user-created snippets share this representation so the library screen,
 * connection editor, and terminal long-press menu can render and execute both uniformly.
 *
 * @property id Built-in identifier or custom snippet UUID.
 * @property name Display name; blank names fall back to [content].
 * @property content Command or script body sent to the terminal.
 * @property categoryId Owning category identifier, or blank when uncategorized.
 * @property kind Whether this entry is a command or a script.
 * @property builtIn Whether this entry comes from the bundled catalog.
 * @property description Optional short explanation shown for built-in entries.
 */
data class CommandEntry(
    val id: String,
    val name: String,
    val content: String,
    val categoryId: String,
    val kind: CommandKind = CommandKind.COMMAND,
    val builtIn: Boolean,
    val description: String? = null,
) {
    /** Returns the display name, falling back to the command body when the name is blank. */
    val displayName: String get() = name.ifBlank { content }
}

/**
 * Built-in command and script catalog.
 *
 * Categories cover Linux administration domains, Windows, and macOS. Each category contains both
 * concise commands and multi-line scripts adapted from common operational shell collections.
 * Users can disable a category globally, assign specific categories to each connection, and
 * create additional categories of their own. Commands without a category live directly at the
 * top level of the terminal long-press menu and are not a separate selectable category.
 */
object CommandCatalog {

    /** Pseudo category used only for grouping uncategorized custom entries in the UI. */
    val uncategorizedCategory = CommandCategory(
        id = UNCATEGORIZED_COMMAND_CATEGORY_ID,
        nameEn = "Uncategorized",
        nameZh = "未分类",
        builtIn = true,
    )

    /** Ordered list of built-in selectable categories. */
    val categories: List<CommandCategory> = listOf(
        CommandCategory("linux-system", "Linux System", "Linux 系统"),
        CommandCategory("linux-network", "Linux Network", "Linux 网络"),
        CommandCategory("linux-files", "Linux Files", "Linux 文件"),
        CommandCategory("linux-backup", "Linux Backup", "Linux 备份"),
        CommandCategory("linux-ops", "Linux Ops", "Linux 运维"),
        CommandCategory("linux-users", "Linux Users", "Linux 用户"),
        CommandCategory("linux-logs", "Linux Logs", "Linux 日志"),
        CommandCategory("windows", "Windows", "Windows"),
        CommandCategory("macos", "macOS", "macOS"),
    )

    /** Returns built-in categories followed by user-created categories. */
    fun combinedCategories(customCategories: List<CommandCategory>): List<CommandCategory> {
        val builtInIds = categories.mapTo(HashSet()) { it.id }
        return categories + customCategories.filter { it.id !in builtInIds && it.id.isNotBlank() }
    }

    /** Returns all display groups including the pseudo uncategorized group at the end. */
    fun displayCategories(customCategories: List<CommandCategory>): List<CommandCategory> =
        combinedCategories(customCategories) + uncategorizedCategory

    /** Returns the category with [id] from built-ins, custom categories, or uncategorized. */
    fun category(id: String?, customCategories: List<CommandCategory> = emptyList()): CommandCategory? {
        if (id.isNullOrBlank()) return uncategorizedCategory
        return combinedCategories(customCategories).firstOrNull { it.id == id }
    }

    /** Returns the localized display name for a category, falling back to the raw identifier. */
    fun categoryName(
        id: String,
        chinese: Boolean,
        customCategories: List<CommandCategory> = emptyList(),
    ): String {
        if (id.isBlank()) return if (chinese) uncategorizedCategory.nameZh else uncategorizedCategory.nameEn
        val category = category(id, customCategories) ?: return id
        if (!category.builtIn) return category.nameEn
        return if (chinese) category.nameZh else category.nameEn
    }

    /** Ordered built-in commands and scripts. */
    val builtIns: List<BuiltInCommand> = listOf(
        // ---------------------------------------------------------------------------------------
        // Linux System
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-system-info",
            "linux-system",
            CommandKind.COMMAND,
            "System information",
            "Show kernel, architecture, and distribution information.",
            "uname -a && cat /etc/os-release",
        ),
        BuiltInCommand(
            "builtin-linux-cpu-info",
            "linux-system",
            CommandKind.COMMAND,
            "CPU information",
            "Display processor model, core count, and cache details.",
            "lscpu",
        ),
        BuiltInCommand(
            "builtin-linux-memory-usage",
            "linux-system",
            CommandKind.COMMAND,
            "Memory usage",
            "Display total, used, and available memory.",
            "free -h",
        ),
        BuiltInCommand(
            "builtin-linux-disk-usage",
            "linux-system",
            CommandKind.COMMAND,
            "Disk usage",
            "Show filesystem capacity and mount points.",
            "df -h",
        ),
        BuiltInCommand(
            "builtin-linux-uptime",
            "linux-system",
            CommandKind.COMMAND,
            "System load",
            "Show uptime and one, five, and fifteen minute load averages.",
            "uptime",
        ),
        BuiltInCommand(
            "builtin-linux-top-memory",
            "linux-system",
            CommandKind.COMMAND,
            "Top memory processes",
            "List the ten processes using the most memory.",
            "ps aux --sort=-%mem | head -n 11",
        ),
        BuiltInCommand(
            "builtin-linux-system-report",
            "linux-system",
            CommandKind.SCRIPT,
            "System report script",
            "Collect hostname, OS, kernel, uptime, CPU, memory, disk, and network details.",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            echo "========== System report =========="
            echo "Hostname: $(hostname)"
            echo "OS:       $(. /etc/os-release 2>/dev/null && echo "${'$'}PRETTY_NAME" || uname -s)"
            echo "Kernel:   $(uname -r)"
            echo "Uptime:   $(uptime -p 2>/dev/null || uptime)"

            echo ""
            echo "========== CPU =========="
            grep -m1 "model name" /proc/cpuinfo 2>/dev/null | cut -d: -f2 | sed 's/^ //' || true
            echo "Cores:    $(nproc 2>/dev/null || echo unknown)"
            echo "Load:     $(cat /proc/loadavg 2>/dev/null || true)"

            echo ""
            echo "========== Memory =========="
            free -h 2>/dev/null || vm_stat 2>/dev/null || true

            echo ""
            echo "========== Disk =========="
            df -hT 2>/dev/null | grep -Ev "tmpfs|overlay|udev" || df -h

            echo ""
            echo "========== Network =========="
            ip -br addr 2>/dev/null || ifconfig 2>/dev/null || true
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-cpu-monitor",
            "linux-system",
            CommandKind.SCRIPT,
            "CPU monitor script",
            "Print periodic snapshots of CPU usage and top processes. Arguments: interval, count.",
            """
            #!/usr/bin/env bash
            interval="${'$'}{1:-2}"
            count="${'$'}{2:-0}"

            trap 'echo; exit 0' INT

            i=0
            while true; do
                clear
                echo "===== CPU monitor $(date '+%F %T') ====="
                top -bn1 2>/dev/null | grep "Cpu(s)" | head -n 1 || true
                ps -eo pid,ppid,user,pcpu,pmem,etime,comm --sort=-pcpu 2>/dev/null | head -n 11
                i=$((i + 1))
                if [ "${'$'}count" -gt 0 ] && [ "${'$'}i" -ge "${'$'}count" ]; then
                    break
                fi
                sleep "${'$'}interval"
            done
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Linux Network
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-ip-addresses",
            "linux-network",
            CommandKind.COMMAND,
            "Show IP addresses",
            "List network interfaces and their addresses.",
            "ip -br addr",
        ),
        BuiltInCommand(
            "builtin-linux-routing-table",
            "linux-network",
            CommandKind.COMMAND,
            "Routing table",
            "Display the current kernel routing table.",
            "ip route",
        ),
        BuiltInCommand(
            "builtin-linux-listening-ports",
            "linux-network",
            CommandKind.COMMAND,
            "Listening ports",
            "List TCP and UDP sockets listening for connections.",
            "ss -tulpn",
        ),
        BuiltInCommand(
            "builtin-linux-ping-test",
            "linux-network",
            CommandKind.COMMAND,
            "Ping test",
            "Send four ICMP echo requests to a public resolver.",
            "ping -c 4 1.1.1.1",
        ),
        BuiltInCommand(
            "builtin-linux-public-ip",
            "linux-network",
            CommandKind.COMMAND,
            "Public IP address",
            "Query the current outbound public IP address.",
            "curl -fsS https://ifconfig.me; echo",
        ),
        BuiltInCommand(
            "builtin-linux-dns-lookup",
            "linux-network",
            CommandKind.COMMAND,
            "DNS lookup",
            "Resolve a hostname with concise DNS output.",
            "dig +short example.com",
        ),
        BuiltInCommand(
            "builtin-linux-http-health-check",
            "linux-network",
            CommandKind.SCRIPT,
            "HTTP health check script",
            "Check status code, elapsed time, and optional response keyword. Usage: URL [status] [timeout] [keyword].",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            url="${'$'}{1:-https://example.com}"
            expect="${'$'}{2:-200}"
            timeout="${'$'}{3:-10}"
            keyword="${'$'}{4:-}"

            body=$(mktemp /tmp/rice_http_health.XXXXXX)
            start=$(date +%s)
            code=$(curl -sS -o "${'$'}body" -w "%{http_code}" --max-time "${'$'}timeout" "${'$'}url" 2>/dev/null || echo "000")
            elapsed=$(( $(date +%s) - start ))

            healthy=true
            [ "${'$'}code" != "${'$'}expect" ] && healthy=false
            if [ -n "${'$'}keyword" ]; then
                grep -q -- "${'$'}keyword" "${'$'}body" 2>/dev/null || healthy=false
            fi
            rm -f "${'$'}body"

            echo "URL:      ${'$'}url"
            echo "Status:   ${'$'}code (expected ${'$'}expect)"
            echo "Elapsed:  ${'$'}{elapsed}s"
            if ${'$'}healthy; then
                echo "Result:   [healthy]"
                exit 0
            fi
            echo "Result:   [unhealthy]"
            exit 1
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-port-check",
            "linux-network",
            CommandKind.SCRIPT,
            "Port connectivity check script",
            "Probe one or more TCP ports on a host. Usage: host [port ...].",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            host="${'$'}{1:-127.0.0.1}"
            shift || true
            if [ "${'$'}#" -eq 0 ]; then
                set -- 22 80 443
            fi

            echo "===== Port check ${'$'}host $(date '+%F %T') ====="
            failed=0
            for port in "${'$'}@"; do
                if timeout 3 bash -c "echo >/dev/tcp/${'$'}host/${'$'}port" 2>/dev/null; then
                    echo "  [OPEN]             ${'$'}host:${'$'}port"
                else
                    echo "  [CLOSED/FILTERED]  ${'$'}host:${'$'}port"
                    failed=$((failed + 1))
                fi
            done
            exit $([ "${'$'}failed" -gt 0 ] && echo 1 || echo 0)
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-batch-ping",
            "linux-network",
            CommandKind.SCRIPT,
            "Batch ping script",
            "Ping a list of hosts and print an up/down summary. Usage: [host ...].",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            if [ "${'$'}#" -gt 0 ]; then
                hosts=("${'$'}@")
            else
                hosts=(1.1.1.1 8.8.8.8)
            fi

            up=0
            down=0
            echo "===== Batch ping $(date '+%F %T') ====="
            for host in "${'$'}{hosts[@]}"; do
                if ping -c 2 -W 2 "${'$'}host" >/dev/null 2>&1; then
                    echo "  [UP]   ${'$'}host"
                    up=$((up + 1))
                else
                    echo "  [DOWN] ${'$'}host"
                    down=$((down + 1))
                fi
            done
            echo "Result: ${'$'}up up / ${'$'}down down"
            [ "${'$'}down" -eq 0 ]
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Linux Files
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-directory-sizes",
            "linux-files",
            CommandKind.COMMAND,
            "Directory sizes",
            "Show sizes of entries in the current directory, sorted.",
            "du -sh * | sort -h",
        ),
        BuiltInCommand(
            "builtin-linux-find-large-files",
            "linux-files",
            CommandKind.COMMAND,
            "Find large files",
            "Find files larger than 100 MB in the current tree.",
            "find . -type f -size +100M -exec ls -lh {} +",
        ),
        BuiltInCommand(
            "builtin-linux-recent-files",
            "linux-files",
            CommandKind.COMMAND,
            "Recently modified files",
            "List files modified within the last hour.",
            "find . -type f -mmin -60 -print",
        ),
        BuiltInCommand(
            "builtin-linux-duplicate-files",
            "linux-files",
            CommandKind.COMMAND,
            "Find duplicate files",
            "Find files with identical content by MD5 checksum.",
            "find . -type f -exec md5sum {} + | sort | uniq -w32 -D",
        ),
        BuiltInCommand(
            "builtin-linux-directory-listing",
            "linux-files",
            CommandKind.COMMAND,
            "Detailed directory listing",
            "List all entries with permissions, sizes, and timestamps.",
            "ls -lah",
        ),
        BuiltInCommand(
            "builtin-linux-batch-rename",
            "linux-files",
            CommandKind.SCRIPT,
            "Batch rename script",
            "Rename files by prefix, replacement, or sequence. Supports dry-run and --apply.",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            dir="."
            mode=""
            arg=""
            apply=false

            while [ $# -gt 0 ]; do
                case "${'$'}1" in
                    -d) dir="${'$'}2"; shift 2 ;;
                    -p) mode="prefix"; arg="${'$'}2"; shift 2 ;;
                    -r) mode="replace"; arg="${'$'}2"; shift 2 ;;
                    -s) mode="seq"; arg="${'$'}2"; shift 2 ;;
                    --apply) apply=true; shift ;;
                    *) echo "Unknown argument: ${'$'}1"; exit 1 ;;
                esac
            done

            [ -d "${'$'}dir" ] || { echo "Directory not found: ${'$'}dir"; exit 1; }
            [ -n "${'$'}mode" ] || { echo "Choose -p, -r, or -s."; exit 1; }

            rename_file() {
                local src="${'$'}1" dst="${'$'}2"
                [ "${'$'}src" = "${'$'}dst" ] && return 0
                if ${'$'}apply; then
                    if [ -e "${'$'}dst" ]; then
                        echo "[SKIP] target exists: ${'$'}dst"
                    else
                        mv -- "${'$'}src" "${'$'}dst"
                        echo "[RENAMED] ${'$'}src -> ${'$'}dst"
                    fi
                else
                    echo "[DRY RUN] ${'$'}src -> ${'$'}dst"
                fi
            }

            cd "${'$'}dir"
            shopt -s nullglob
            i=0
            for file in *; do
                [ -f "${'$'}file" ] || continue
                case "${'$'}mode" in
                    prefix) rename_file "${'$'}file" "${'$'}{arg}_${'$'}{file}" ;;
                    replace)
                        old="${'$'}{arg%%:*}"
                        new="${'$'}{arg#*:}"
                        rename_file "${'$'}file" "${'$'}{file//${'$'}old/${'$'}new}"
                        ;;
                    seq)
                        ext="${'$'}{file##*.}"
                        if [ "${'$'}ext" = "${'$'}file" ]; then ext=""; else ext=".${'$'}ext"; fi
                        i=$((i + 1))
                        rename_file "${'$'}file" "$(printf '%s_%03d%s' "${'$'}arg" "${'$'}i" "${'$'}ext")"
                        ;;
                esac
            done
            [ "${'$'}apply" = true ] || echo "Dry run only. Add --apply to rename files."
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-file-watch",
            "linux-files",
            CommandKind.SCRIPT,
            "File change monitor script",
            "Watch a directory tree for file changes with inotifywait. Usage: [directory].",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            dir="${'$'}{1:-.}"
            [ -d "${'$'}dir" ] || { echo "Directory not found: ${'$'}dir"; exit 1; }
            if ! command -v inotifywait >/dev/null 2>&1; then
                echo "inotifywait is required (install inotify-tools)."
                exit 1
            fi
            echo "Watching ${'$'}dir (Ctrl+C to stop)"
            inotifywait -m -r -e create,modify,delete,move "${'$'}dir"
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Linux Backup
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-sync-directories",
            "linux-backup",
            CommandKind.COMMAND,
            "Sync directories",
            "Mirror a local directory to a remote host with rsync.",
            "rsync -av --delete /source/ user@host:/backup/",
        ),
        BuiltInCommand(
            "builtin-linux-directory-backup",
            "linux-backup",
            CommandKind.SCRIPT,
            "Directory backup script",
            "Create timestamped tar.gz backups and keep only the newest N copies. Usage: source destination [keep].",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            src="${'$'}{1:-/path/to/source}"
            dest="${'$'}{2:-/path/to/backups}"
            keep="${'$'}{3:-7}"
            [ -d "${'$'}src" ] || { echo "Source directory not found: ${'$'}src"; exit 1; }

            mkdir -p "${'$'}dest"
            base=$(basename "${'$'}src")
            stamp=$(date +%Y%m%d_%H%M%S)
            archive="${'$'}dest/${'$'}{base}_${'$'}{stamp}.tar.gz"

            echo "Backing up ${'$'}src -> ${'$'}archive"
            tar -czf "${'$'}archive.tmp" -C "$(dirname "${'$'}src")" "${'$'}base"
            mv "${'$'}archive.tmp" "${'$'}archive"

            cd "${'$'}dest"
            ls -1t "${'$'}{base}"_*.tar.gz 2>/dev/null | tail -n +$((keep + 1)) | while read -r old; do
                rm -f -- "${'$'}old"
                echo "Removed old backup: ${'$'}old"
            done
            echo "Backup complete. Retained newest ${'$'}keep backups."
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-mysql-backup",
            "linux-backup",
            CommandKind.SCRIPT,
            "MySQL backup script",
            "Create a consistent timestamped SQL dump of a MySQL database. Usage: [database] [user].",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            db="${'$'}{1:-mydb}"
            user="${'$'}{2:-root}"
            out="mysql_${'$'}{db}_$(date +%Y%m%d_%H%M%S).sql"
            mysqldump -u "${'$'}user" -p --single-transaction --databases "${'$'}db" > "${'$'}out"
            echo "Backup written: ${'$'}out"
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-postgres-backup",
            "linux-backup",
            CommandKind.SCRIPT,
            "PostgreSQL backup script",
            "Create a timestamped SQL dump of a PostgreSQL database. Usage: [database] [user].",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            db="${'$'}{1:-mydb}"
            user="${'$'}{2:-postgres}"
            out="postgres_${'$'}{db}_$(date +%Y%m%d_%H%M%S).sql"
            pg_dump -U "${'$'}user" "${'$'}db" > "${'$'}out"
            echo "Backup written: ${'$'}out"
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Linux Ops
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-docker-containers",
            "linux-ops",
            CommandKind.COMMAND,
            "Docker containers",
            "List running containers with image and status columns.",
            """docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}'""",
        ),
        BuiltInCommand(
            "builtin-linux-service-status",
            "linux-ops",
            CommandKind.COMMAND,
            "Service status",
            "Inspect a systemd unit without opening a pager.",
            "systemctl status nginx --no-pager",
        ),
        BuiltInCommand(
            "builtin-linux-follow-journal",
            "linux-ops",
            CommandKind.COMMAND,
            "Follow system journal",
            "Stream the latest system log messages.",
            "journalctl -f -n 50",
        ),
        BuiltInCommand(
            "builtin-linux-process-overview",
            "linux-ops",
            CommandKind.COMMAND,
            "Process overview",
            "Print a one-shot snapshot of active processes.",
            "top -b -n 1 | head -n 20",
        ),
        BuiltInCommand(
            "builtin-linux-certificate-check",
            "linux-ops",
            CommandKind.SCRIPT,
            "TLS certificate check script",
            "Check expiry dates for one or more HTTPS hosts. Usage: [host[:port] ...] [threshold_days].",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            threshold=30
            targets=()
            for arg in "${'$'}@"; do
                if [[ "${'$'}arg" =~ ^[0-9]+${'$'} ]]; then
                    threshold="${'$'}arg"
                else
                    targets+=("${'$'}arg")
                fi
            done
            if [ "${'$'}{#targets[@]}" -eq 0 ]; then
                targets=("example.com")
            fi

            echo "===== TLS certificate check $(date '+%F %T') (threshold: ${'$'}{threshold} days) ====="
            failed=0
            for target in "${'$'}{targets[@]}"; do
                host="${'$'}{target%%:*}"
                port="${'$'}{target##*:}"
                [ "${'$'}port" = "${'$'}host" ] && port=443
                expiry=$(echo | timeout 10 openssl s_client -servername "${'$'}host" -connect "${'$'}host:${'$'}port" 2>/dev/null \
                    | openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2)
                if [ -z "${'$'}expiry" ]; then
                    echo "  [FAIL] ${'$'}target - unable to read certificate"
                    failed=$((failed + 1))
                    continue
                fi
                exp_ts=$(date -d "${'$'}expiry" +%s 2>/dev/null || date -j -f "%b %d %T %Y %Z" "${'$'}expiry" +%s 2>/dev/null || echo 0)
                now_ts=$(date +%s)
                days=$(( (exp_ts - now_ts) / 86400 ))
                if [ "${'$'}days" -lt 0 ]; then
                    echo "  [EXPIRED] ${'$'}target - expired on ${'$'}expiry"
                    failed=$((failed + 1))
                elif [ "${'$'}days" -lt "${'$'}threshold" ]; then
                    echo "  [WARNING] ${'$'}target - expires in ${'$'}days days (${'$'}expiry)"
                    failed=$((failed + 1))
                else
                    echo "  [OK]      ${'$'}target - expires in ${'$'}days days"
                fi
            done
            exit $([ "${'$'}failed" -gt 0 ] && echo 1 || echo 0)
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-docker-cleanup",
            "linux-ops",
            CommandKind.SCRIPT,
            "Docker cleanup script",
            "Interactively prune stopped containers, dangling images, unused networks, and build cache. Usage: [-y].",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            command -v docker >/dev/null 2>&1 || { echo "Docker is not installed."; exit 1; }
            yes=false
            [ "${'$'}{1:-}" = "-y" ] && yes=true
            confirm() {
                if ${'$'}yes; then return 0; fi
                read -r -p "${'$'}1 [y/N] " ans
                [[ "${'$'}ans" =~ ^[Yy]${'$'} ]]
            }

            echo "===== Docker disk usage before cleanup ====="
            docker system df

            if confirm "Remove stopped containers?"; then docker container prune -f; fi
            if confirm "Remove dangling images?"; then docker image prune -f; fi
            if confirm "Remove unused networks?"; then docker network prune -f; fi
            if confirm "Remove build cache?"; then docker builder prune -f; fi

            echo ""
            echo "===== Docker disk usage after cleanup ====="
            docker system df
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Linux Users
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-logged-in-users",
            "linux-users",
            CommandKind.COMMAND,
            "Logged-in users",
            "Show who is logged in and what they are running.",
            "w",
        ),
        BuiltInCommand(
            "builtin-linux-current-identity",
            "linux-users",
            CommandKind.COMMAND,
            "Current identity",
            "Display the current user and group IDs.",
            "id",
        ),
        BuiltInCommand(
            "builtin-linux-sudo-permissions",
            "linux-users",
            CommandKind.COMMAND,
            "Sudo permissions",
            "List commands allowed for the current user via sudo.",
            "sudo -l",
        ),
        BuiltInCommand(
            "builtin-linux-user-audit",
            "linux-users",
            CommandKind.SCRIPT,
            "User audit script",
            "Summarize login users, recent logins, and sudo group membership.",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            echo "===== User audit $(date '+%F %T') ====="
            echo "-- Normal login accounts --"
            awk -F: '((${'$'}3 >= 1000 || ${'$'}1 == "root") && ${'$'}7 !~ /(nologin|false)/) {print ${'$'}1 " (UID=" ${'$'}3 ", shell=" ${'$'}7 ")"}' /etc/passwd
            echo ""
            echo "-- Recent logins --"
            lastlog 2>/dev/null | head -n 20 || true
            echo ""
            echo "-- Sudo group --"
            getent group sudo 2>/dev/null || getent group wheel 2>/dev/null || true
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Linux Logs
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-system-errors",
            "linux-logs",
            CommandKind.COMMAND,
            "System error logs",
            "Show the latest systemd error-level messages.",
            "journalctl -p err -n 50 --no-pager",
        ),
        BuiltInCommand(
            "builtin-linux-nginx-top-paths",
            "linux-logs",
            CommandKind.COMMAND,
            "Nginx top paths",
            "Count the most requested paths in an Nginx access log.",
            "awk '{print ${'$'}7}' /var/log/nginx/access.log | sort | uniq -c | sort -nr | head -n 20",
        ),
        BuiltInCommand(
            "builtin-linux-nginx-status-codes",
            "linux-logs",
            CommandKind.COMMAND,
            "Nginx status codes",
            "Count HTTP status codes in an Nginx access log.",
            "awk '{print ${'$'}9}' /var/log/nginx/access.log | sort | uniq -c | sort -nr",
        ),
        BuiltInCommand(
            "builtin-linux-watch-log",
            "linux-logs",
            CommandKind.COMMAND,
            "Follow log file",
            "Stream new lines appended to a log file.",
            "tail -f /var/log/syslog",
        ),
        BuiltInCommand(
            "builtin-linux-nginx-log-analysis",
            "linux-logs",
            CommandKind.SCRIPT,
            "Nginx log analysis script",
            "Summarize top paths, client addresses, and HTTP status codes. Usage: [log_file].",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            log="${'$'}{1:-/var/log/nginx/access.log}"
            [ -r "${'$'}log" ] || { echo "Log file is not readable: ${'$'}log"; exit 1; }

            echo "===== Nginx log analysis: ${'$'}log ====="
            echo "-- Top 10 paths --"
            awk '{print ${'$'}7}' "${'$'}log" | sort | uniq -c | sort -nr | head -n 10
            echo ""
            echo "-- Top 10 client addresses --"
            awk '{print ${'$'}1}' "${'$'}log" | sort | uniq -c | sort -nr | head -n 10
            echo ""
            echo "-- HTTP status code summary --"
            awk '{print ${'$'}9}' "${'$'}log" | sort | uniq -c | sort -nr
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-error-log-alert",
            "linux-logs",
            CommandKind.SCRIPT,
            "Error log alert script",
            "Count recent matches for a keyword in a log file. Usage: [log_file] [keyword].",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            log="${'$'}{1:-/var/log/nginx/error.log}"
            keyword="${'$'}{2:-error}"
            [ -r "${'$'}log" ] || { echo "Log file is not readable: ${'$'}log"; exit 1; }

            count=$(grep -ciE -- "${'$'}keyword" "${'$'}log" 2>/dev/null || true)
            echo "Log: ${'$'}log"
            echo "Matches for '${'$'}keyword': ${'$'}{count:-0}"
            echo "-- Latest matches --"
            grep -iE -- "${'$'}keyword" "${'$'}log" 2>/dev/null | tail -n 10 || true
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Windows
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-windows-system-info",
            "windows",
            CommandKind.COMMAND,
            "System information",
            "Display detailed Windows system information.",
            "systeminfo",
        ),
        BuiltInCommand(
            "builtin-windows-network-config",
            "windows",
            CommandKind.COMMAND,
            "Network configuration",
            "Show adapter addresses, gateways, and DNS servers.",
            "ipconfig /all",
        ),
        BuiltInCommand(
            "builtin-windows-listening-ports",
            "windows",
            CommandKind.COMMAND,
            "Listening ports",
            "List listening TCP ports and owning process IDs.",
            "netstat -ano | findstr LISTENING",
        ),
        BuiltInCommand(
            "builtin-windows-running-services",
            "windows",
            CommandKind.COMMAND,
            "Running services",
            "List currently running Windows services.",
            "Get-Service | Where-Object Status -eq 'Running' | Select-Object Name, DisplayName",
        ),
        BuiltInCommand(
            "builtin-windows-system-report",
            "windows",
            CommandKind.SCRIPT,
            "PowerShell system report script",
            "Collect Windows version, architecture, uptime, CPU, memory, and disk information.",
            """
            ${'$'}ErrorActionPreference = 'SilentlyContinue'

            Write-Host "========== System report =========="
            ${'$'}os = Get-CimInstance Win32_OperatingSystem
            ${'$'}cs = Get-CimInstance Win32_ComputerSystem
            ${'$'}cpu = Get-CimInstance Win32_Processor | Select-Object -First 1

            Write-Host ("Hostname:       {0}" -f ${'$'}env:COMPUTERNAME)
            Write-Host ("OS:             {0} {1}" -f ${'$'}os.Caption, ${'$'}os.Version)
            Write-Host ("Architecture:   {0}" -f ${'$'}os.OSArchitecture)
            Write-Host ("Uptime:         {0}" -f (New-TimeSpan -Start ${'$'}os.LastBootUpTime).ToString())
            Write-Host ("CPU:            {0}" -f ${'$'}cpu.Name.Trim())
            Write-Host ("Cores/Threads:  {0} / {1}" -f ${'$'}cpu.NumberOfCores, ${'$'}cpu.NumberOfLogicalProcessors)

            ${'$'}totalGB = [math]::Round(${'$'}cs.TotalPhysicalMemory / 1GB, 2)
            ${'$'}freeGB = [math]::Round(${'$'}os.FreePhysicalMemory * 1KB / 1GB, 2)
            Write-Host ("Memory:         {0} GB total, {1} GB free" -f ${'$'}totalGB, ${'$'}freeGB)

            Write-Host ""
            Write-Host "========== Disks =========="
            Get-CimInstance Win32_LogicalDisk -Filter "DriveType=3" | ForEach-Object {
                ${'$'}total = [math]::Round(${'$'}_.Size / 1GB, 2)
                ${'$'}free = [math]::Round(${'$'}_.FreeSpace / 1GB, 2)
                Write-Host ("{0} total {1} GB, free {2} GB" -f ${'$'}_.DeviceID, ${'$'}total, ${'$'}free)
            }
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-windows-ping-check",
            "windows",
            CommandKind.SCRIPT,
            "PowerShell batch ping script",
            "Ping one or more hosts and print an up/down summary. Usage: host1 host2 ...",
            """
            param(
                [Parameter(ValueFromRemainingArguments = ${'$'}true)][string[]]${'$'}Hosts
            )

            if (-not ${'$'}Hosts) { ${'$'}Hosts = @("1.1.1.1", "8.8.8.8") }
            ${'$'}up = 0
            ${'$'}down = 0

            Write-Host "===== Batch ping $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') ====="
            foreach (${'$'}h in ${'$'}Hosts) {
                if (Test-Connection -ComputerName ${'$'}h -Count 2 -Quiet -TimeoutSeconds 2 -ErrorAction SilentlyContinue) {
                    Write-Host ("  [UP]   {0}" -f ${'$'}h)
                    ${'$'}up++
                } else {
                    Write-Host ("  [DOWN] {0}" -f ${'$'}h)
                    ${'$'}down++
                }
            }
            Write-Host ("Result: {0} up / {1} down" -f ${'$'}up, ${'$'}down)
            if (${'$'}down -gt 0) { exit 1 }
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-windows-disk-check",
            "windows",
            CommandKind.SCRIPT,
            "PowerShell disk check script",
            "Report free space for local drives and flag drives below 10 percent free.",
            """
            ${'$'}drives = Get-CimInstance Win32_LogicalDisk -Filter "DriveType=3"
            Write-Host "===== Disk check ====="
            ${'$'}warn = 0
            foreach (${'$'}d in ${'$'}drives) {
                ${'$'}total = [math]::Round(${'$'}d.Size / 1GB, 2)
                ${'$'}free = [math]::Round(${'$'}d.FreeSpace / 1GB, 2)
                if (${'$'}total -gt 0) {
                    ${'$'}pct = [math]::Round(${'$'}free / ${'$'}total * 100, 1)
                } else {
                    ${'$'}pct = 0
                }
                if (${'$'}pct -lt 10) {
                    ${'$'}status = "LOW"
                    ${'$'}warn++
                } else {
                    ${'$'}status = "OK"
                }
                Write-Host ("{0} free {1} GB / {2} GB ({3}%) [{4}]" -f ${'$'}d.DeviceID, ${'$'}free, ${'$'}total, ${'$'}pct, ${'$'}status)
            }
            if (${'$'}warn -gt 0) { Write-Host ("{0} drive(s) below 10% free space." -f ${'$'}warn) }
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-windows-service-check",
            "windows",
            CommandKind.SCRIPT,
            "PowerShell service check script",
            "List running Windows services and their display names.",
            """
            ${'$'}services = Get-Service | Where-Object { ${'$'}_.Status -eq 'Running' }
            Write-Host ("Running services: {0}" -f ${'$'}services.Count)
            ${'$'}services |
                Sort-Object DisplayName |
                Select-Object -First 30 Name, DisplayName, Status |
                Format-Table -AutoSize
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-windows-find-large-files",
            "windows",
            CommandKind.SCRIPT,
            "PowerShell find large files script",
            "List the 20 largest files under the current directory with sizes in MB.",
            """
            Get-ChildItem -Path . -Recurse -File -ErrorAction SilentlyContinue |
                Sort-Object Length -Descending |
                Select-Object -First 20 FullName, @{n='MB';e={[math]::Round(${'$'}_.Length/1MB,1)}} |
                Format-Table -AutoSize
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // macOS
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-macos-version",
            "macos",
            CommandKind.COMMAND,
            "macOS version",
            "Show the macOS version and CPU architecture.",
            "sw_vers && uname -m",
        ),
        BuiltInCommand(
            "builtin-macos-disk-usage",
            "macos",
            CommandKind.COMMAND,
            "Disk usage",
            "Show mounted filesystem capacity.",
            "df -h",
        ),
        BuiltInCommand(
            "builtin-macos-listening-ports",
            "macos",
            CommandKind.COMMAND,
            "Listening ports",
            "List TCP ports listening on the local machine.",
            "lsof -nP -iTCP -sTCP:LISTEN",
        ),
        BuiltInCommand(
            "builtin-macos-brew-upgrade",
            "macos",
            CommandKind.COMMAND,
            "Update Homebrew",
            "Refresh package metadata and upgrade installed formulae.",
            "brew update && brew upgrade",
        ),
        BuiltInCommand(
            "builtin-macos-network-services",
            "macos",
            CommandKind.COMMAND,
            "Network services list",
            "List all configured macOS network services.",
            "networksetup -listallnetworkservices",
        ),
        BuiltInCommand(
            "builtin-macos-system-report",
            "macos",
            CommandKind.SCRIPT,
            "macOS system report script",
            "Collect macOS version, hardware model, memory, disk, and interface details.",
            """
            #!/usr/bin/env bash
            set -euo pipefail

            echo "========== macOS system report =========="
            echo "Hostname:     $(hostname)"
            echo "System:       macOS $(sw_vers -productVersion) ($(sw_vers -buildVersion))"
            echo "Kernel:       $(uname -r)"
            echo "Architecture: $(uname -m)"
            echo "Model:        $(sysctl -n hw.model 2>/dev/null || true)"
            echo "Cores:        $(sysctl -n hw.ncpu)"
            echo "Memory:       $(sysctl -n hw.memsize | awk '{printf "%.2f GB\n", ${'$'}1/1073741824}')"
            echo ""
            echo "========== Disk =========="
            df -h
            echo ""
            echo "========== Network interfaces =========="
            ifconfig -l 2>/dev/null || true
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-macos-cleanup",
            "macos",
            CommandKind.SCRIPT,
            "macOS cleanup script",
            "Prune Homebrew cache, old user caches/logs, and Trash with confirmation. Usage: [-y].",
            """
            #!/usr/bin/env bash
            set -uo pipefail

            yes=false
            [ "${'$'}{1:-}" = "-y" ] && yes=true
            run() {
                echo ">>> $*"
                if ${'$'}yes; then
                    "$@"
                else
                    read -r -p "Run this? [y/N] " ans
                    [[ "${'$'}ans" =~ ^[Yy]${'$'} ]] && "$@"
                fi
            }

            echo "===== macOS cleanup $(date '+%F %T') ====="
            if command -v brew >/dev/null 2>&1; then
                run brew cleanup -s
                run rm -rf "$(brew --cache)"
            fi
            run find "${'$'}HOME/Library/Caches" -type f -atime +30 -delete 2>/dev/null || true
            run find "${'$'}HOME/Library/Logs" -type f -mtime +30 -delete 2>/dev/null || true
            if [ -d "${'$'}HOME/.Trash" ]; then
                run find "${'$'}HOME/.Trash" -mindepth 1 -delete 2>/dev/null || true
            fi
            echo ""
            echo "Cleanup finished. Disk status:"
            df -h /
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-macos-service-check",
            "macos",
            CommandKind.SCRIPT,
            "macOS service check script",
            "List loaded launchd services from the current user domain.",
            """
            #!/usr/bin/env bash
            echo "===== Loaded launchd services ====="
            launchctl list | awk 'NR == 1 || ${'$'}1 != "-" { print }' | head -n 40
            """.trimIndent(),
        ),
    )

    /** Returns built-in entries in catalog order using the shared [CommandEntry] model. */
    fun builtInEntries(): List<CommandEntry> = builtIns.map { item ->
        CommandEntry(
            id = item.id,
            name = item.name,
            content = item.content,
            categoryId = item.categoryId,
            kind = item.kind,
            builtIn = true,
            description = item.description,
        )
    }

    /** Looks up built-in content by identifier for startup-script resolution. */
    fun builtInContent(id: String): String? = builtIns.firstOrNull { it.id == id }?.content

    /** Orders arbitrary category identifiers according to the catalog, unknown IDs last. */
    fun categoryOrder(id: String, customCategories: List<CommandCategory> = emptyList()): Int =
        displayCategories(customCategories).indexOfFirst { it.id == id }.let { if (it >= 0) it else Int.MAX_VALUE }
}