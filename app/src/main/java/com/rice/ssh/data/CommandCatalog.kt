package com.rice.ssh.data

/**
 * Stable identifier of the category used for user-created commands and scripts.
 *
 * Built-in categories are defined by [CommandCatalog] and never persisted; only custom snippets
 * store a category identifier and connection rows store selected category identifiers.
 */
const val CUSTOM_COMMAND_CATEGORY_ID = "custom"

/**
 * A logical group of commands and scripts shown in the command library and terminal menu.
 *
 * Category identifiers are stable strings stored on custom snippets and connections, so they
 * must not change across releases. Display names are localized separately from built-in script
 * content, which is intentionally kept in English.
 *
 * @property id Stable category identifier.
 * @property nameEn English display name.
 * @property nameZh Simplified Chinese display name.
 */
data class CommandCategory(
    val id: String,
    val nameEn: String,
    val nameZh: String,
)

/**
 * A built-in command or script bundled with the application.
 *
 * Built-in content is immutable, ships with every installation, and is intentionally written in
 * English so commands and script names remain recognizable across server environments. Custom
 * snippets can be created by duplicating a built-in entry or from the new-command screen.
 *
 * @property id Stable built-in identifier used when running or duplicating the entry.
 * @property categoryId Identifier of the owning [CommandCategory].
 * @property name English display name.
 * @property description Short English explanation of what the command or script does.
 * @property content Shell command or multi-line script body.
 */
data class BuiltInCommand(
    val id: String,
    val categoryId: String,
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
 * @property categoryId Owning category identifier.
 * @property builtIn Whether this entry comes from the bundled catalog.
 * @property description Optional short explanation shown for built-in entries.
 */
data class CommandEntry(
    val id: String,
    val name: String,
    val content: String,
    val categoryId: String,
    val builtIn: Boolean,
    val description: String? = null,
) {
    /** Returns the display name, falling back to the command body when the name is blank. */
    val displayName: String get() = name.ifBlank { content }
}

/**
 * Built-in command and script catalog.
 *
 * The catalog is organized into operating-system-focused categories inspired by common
 * operational shell collections. Entries favor concise, inspectable commands and scripts; users
 * can disable an entire category globally or assign specific categories to each connection.
 */
object CommandCatalog {

    /** Ordered list of supported categories. */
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
        CommandCategory(CUSTOM_COMMAND_CATEGORY_ID, "Custom", "自定义"),
    )

    /** Ordered built-in commands and scripts, grouped by [categories]. */
    val builtIns: List<BuiltInCommand> = listOf(
        // Linux System
        BuiltInCommand(
            "builtin-linux-system-info",
            "linux-system",
            "System information",
            "Show kernel, architecture, and distribution information.",
            "uname -a && cat /etc/os-release",
        ),
        BuiltInCommand(
            "builtin-linux-cpu-info",
            "linux-system",
            "CPU information",
            "Display processor model, core count, and cache details.",
            "lscpu",
        ),
        BuiltInCommand(
            "builtin-linux-memory-usage",
            "linux-system",
            "Memory usage",
            "Display total, used, and available memory.",
            "free -h",
        ),
        BuiltInCommand(
            "builtin-linux-disk-usage",
            "linux-system",
            "Disk usage",
            "Show filesystem capacity and mount points.",
            "df -h",
        ),
        BuiltInCommand(
            "builtin-linux-uptime",
            "linux-system",
            "System load",
            "Show uptime and one, five, and fifteen minute load averages.",
            "uptime",
        ),
        BuiltInCommand(
            "builtin-linux-top-memory",
            "linux-system",
            "Top memory processes",
            "List the ten processes using the most memory.",
            "ps aux --sort=-%mem | head -n 11",
        ),

        // Linux Network
        BuiltInCommand(
            "builtin-linux-ip-addresses",
            "linux-network",
            "Show IP addresses",
            "List network interfaces and their addresses.",
            "ip -br addr",
        ),
        BuiltInCommand(
            "builtin-linux-routing-table",
            "linux-network",
            "Routing table",
            "Display the current kernel routing table.",
            "ip route",
        ),
        BuiltInCommand(
            "builtin-linux-listening-ports",
            "linux-network",
            "Listening ports",
            "List TCP and UDP sockets listening for connections.",
            "ss -tulpn",
        ),
        BuiltInCommand(
            "builtin-linux-ping-test",
            "linux-network",
            "Ping test",
            "Send four ICMP echo requests to a public resolver.",
            "ping -c 4 1.1.1.1",
        ),
        BuiltInCommand(
            "builtin-linux-public-ip",
            "linux-network",
            "Public IP address",
            "Query the current outbound public IP address.",
            "curl -fsS https://ifconfig.me; echo",
        ),
        BuiltInCommand(
            "builtin-linux-dns-lookup",
            "linux-network",
            "DNS lookup",
            "Resolve a hostname with concise DNS output.",
            "dig +short example.com",
        ),

        // Linux Files
        BuiltInCommand(
            "builtin-linux-directory-sizes",
            "linux-files",
            "Directory sizes",
            "Show sizes of entries in the current directory, sorted.",
            "du -sh * | sort -h",
        ),
        BuiltInCommand(
            "builtin-linux-find-large-files",
            "linux-files",
            "Find large files",
            "Find files larger than 100 MB in the current tree.",
            "find . -type f -size +100M -exec ls -lh {} +",
        ),
        BuiltInCommand(
            "builtin-linux-recent-files",
            "linux-files",
            "Recently modified files",
            "List files modified within the last hour.",
            "find . -type f -mmin -60 -print",
        ),
        BuiltInCommand(
            "builtin-linux-duplicate-files",
            "linux-files",
            "Find duplicate files",
            "Find files with identical content by MD5 checksum.",
            "find . -type f -exec md5sum {} + | sort | uniq -w32 -D",
        ),
        BuiltInCommand(
            "builtin-linux-directory-listing",
            "linux-files",
            "Detailed directory listing",
            "List all entries with permissions, sizes, and timestamps.",
            "ls -lah",
        ),

        // Linux Backup
        BuiltInCommand(
            "builtin-linux-archive-directory",
            "linux-backup",
            "Archive a directory",
            "Create a dated compressed tarball of a directory.",
            """
            tar -czf backup-`date +%F`.tar.gz /path/to/directory
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-sync-directories",
            "linux-backup",
            "Sync directories",
            "Mirror a local directory to a remote host with rsync.",
            "rsync -av --delete /source/ user@host:/backup/",
        ),
        BuiltInCommand(
            "builtin-linux-mysql-backup",
            "linux-backup",
            "MySQL database backup",
            "Create a consistent dated SQL dump of a MySQL database.",
            """
            mysqldump -u root -p --single-transaction --databases mydb > mydb-`date +%F`.sql
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-postgres-backup",
            "linux-backup",
            "PostgreSQL database backup",
            "Create a dated SQL dump of a PostgreSQL database.",
            """
            pg_dump -U postgres mydb > mydb-`date +%F`.sql
            """.trimIndent(),
        ),

        // Linux Ops
        BuiltInCommand(
            "builtin-linux-docker-containers",
            "linux-ops",
            "Docker containers",
            "List running containers with image and status columns.",
            """docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}'""",
        ),
        BuiltInCommand(
            "builtin-linux-docker-prune",
            "linux-ops",
            "Prune Docker cache",
            "Remove stopped containers, unused networks, and dangling images.",
            "docker system prune -f",
        ),
        BuiltInCommand(
            "builtin-linux-service-status",
            "linux-ops",
            "Service status",
            "Inspect a systemd unit without opening a pager.",
            "systemctl status nginx --no-pager",
        ),
        BuiltInCommand(
            "builtin-linux-follow-journal",
            "linux-ops",
            "Follow system journal",
            "Stream the latest system log messages.",
            "journalctl -f -n 50",
        ),
        BuiltInCommand(
            "builtin-linux-certificate-check",
            "linux-ops",
            "Check TLS certificate",
            "Display the validity dates of a remote HTTPS certificate.",
            "echo | openssl s_client -servername example.com -connect example.com:443 2>/dev/null | openssl x509 -noout -dates",
        ),
        BuiltInCommand(
            "builtin-linux-process-overview",
            "linux-ops",
            "Process overview",
            "Print a one-shot snapshot of active processes.",
            "top -b -n 1 | head -n 20",
        ),

        // Linux Users
        BuiltInCommand(
            "builtin-linux-logged-in-users",
            "linux-users",
            "Logged-in users",
            "Show who is logged in and what they are running.",
            "w",
        ),
        BuiltInCommand(
            "builtin-linux-current-identity",
            "linux-users",
            "Current identity",
            "Display the current user and group IDs.",
            "id",
        ),
        BuiltInCommand(
            "builtin-linux-sudo-permissions",
            "linux-users",
            "Sudo permissions",
            "List commands allowed for the current user via sudo.",
            "sudo -l",
        ),

        // Linux Logs
        BuiltInCommand(
            "builtin-linux-system-errors",
            "linux-logs",
            "System error logs",
            "Show the latest systemd error-level messages.",
            "journalctl -p err -n 50 --no-pager",
        ),
        BuiltInCommand(
            "builtin-linux-nginx-top-paths",
            "linux-logs",
            "Nginx top paths",
            "Count the most requested paths in an Nginx access log.",
            "awk '{print ${'$'}7}' /var/log/nginx/access.log | sort | uniq -c | sort -nr | head -n 20",
        ),
        BuiltInCommand(
            "builtin-linux-nginx-status-codes",
            "linux-logs",
            "Nginx status codes",
            "Count HTTP status codes in an Nginx access log.",
            "awk '{print ${'$'}9}' /var/log/nginx/access.log | sort | uniq -c | sort -nr",
        ),
        BuiltInCommand(
            "builtin-linux-watch-log",
            "linux-logs",
            "Follow log file",
            "Stream new lines appended to a log file.",
            "tail -f /var/log/syslog",
        ),

        // Windows
        BuiltInCommand(
            "builtin-windows-system-info",
            "windows",
            "System information",
            "Display detailed Windows system information.",
            "systeminfo",
        ),
        BuiltInCommand(
            "builtin-windows-powershell-overview",
            "windows",
            "PowerShell system overview",
            "Show Windows product name, version, and system architecture.",
            "Get-ComputerInfo | Select-Object WindowsProductName, OsVersion, CsSystemType",
        ),
        BuiltInCommand(
            "builtin-windows-network-config",
            "windows",
            "Network configuration",
            "Show adapter addresses, gateways, and DNS servers.",
            "ipconfig /all",
        ),
        BuiltInCommand(
            "builtin-windows-listening-ports",
            "windows",
            "Listening ports",
            "List listening TCP ports and owning process IDs.",
            "netstat -ano | findstr LISTENING",
        ),
        BuiltInCommand(
            "builtin-windows-disk-usage",
            "windows",
            "Disk usage",
            "Show used and free space for local filesystem drives.",
            "Get-PSDrive -PSProvider FileSystem | Select-Object Name, @{n='UsedGB';e={[math]::Round(${'$'}_.Used/1GB,2)}}, @{n='FreeGB';e={[math]::Round(${'$'}_.Free/1GB,2)}}",
        ),
        BuiltInCommand(
            "builtin-windows-top-memory",
            "windows",
            "Top memory processes",
            "List the ten processes using the most working memory.",
            "Get-Process | Sort-Object WorkingSet64 -Descending | Select-Object -First 10 Name, Id, @{n='MB';e={[math]::Round(${'$'}_.WorkingSet64/1MB,1)}}",
        ),
        BuiltInCommand(
            "builtin-windows-find-large-files",
            "windows",
            "Find large files",
            "List the largest files under the current directory.",
            "Get-ChildItem -Path . -Recurse -File -ErrorAction SilentlyContinue | Sort-Object Length -Descending | Select-Object -First 20 FullName, @{n='MB';e={[math]::Round(${'$'}_.Length/1MB,1)}}",
        ),
        BuiltInCommand(
            "builtin-windows-running-services",
            "windows",
            "Running services",
            "List currently running Windows services.",
            "Get-Service | Where-Object Status -eq 'Running' | Select-Object Name, DisplayName",
        ),

        // macOS
        BuiltInCommand(
            "builtin-macos-version",
            "macos",
            "macOS version",
            "Show the macOS version and CPU architecture.",
            "sw_vers && uname -m",
        ),
        BuiltInCommand(
            "builtin-macos-disk-usage",
            "macos",
            "Disk usage",
            "Show mounted filesystem capacity.",
            "df -h",
        ),
        BuiltInCommand(
            "builtin-macos-listening-ports",
            "macos",
            "Listening ports",
            "List TCP ports listening on the local machine.",
            "lsof -nP -iTCP -sTCP:LISTEN",
        ),
        BuiltInCommand(
            "builtin-macos-brew-upgrade",
            "macos",
            "Update Homebrew",
            "Refresh package metadata and upgrade installed formulae.",
            "brew update && brew upgrade",
        ),
        BuiltInCommand(
            "builtin-macos-brew-cleanup",
            "macos",
            "Cleanup Homebrew",
            "Remove stale downloads and old installed versions.",
            "brew cleanup -s",
        ),
        BuiltInCommand(
            "builtin-macos-network-services",
            "macos",
            "Network services list",
            "List all configured macOS network services.",
            "networksetup -listallnetworkservices",
        ),
    )

    /** Returns the category with [id], or null when the identifier is unknown. */
    fun category(id: String?): CommandCategory? = categories.firstOrNull { it.id == id }

    /** Returns the localized display name for a category, falling back to the raw identifier. */
    fun categoryName(id: String, chinese: Boolean): String {
        val category = category(id) ?: return id
        return if (chinese) category.nameZh else category.nameEn
    }

    /** Returns built-in entries in catalog order using the shared [CommandEntry] model. */
    fun builtInEntries(): List<CommandEntry> = builtIns.map { item ->
        CommandEntry(
            id = item.id,
            name = item.name,
            content = item.content,
            categoryId = item.categoryId,
            builtIn = true,
            description = item.description,
        )
    }

    /** Looks up built-in content by identifier for startup-script resolution. */
    fun builtInContent(id: String): String? = builtIns.firstOrNull { it.id == id }?.content

    /** Orders arbitrary category identifiers according to the catalog, unknown IDs last. */
    fun categoryOrder(id: String): Int = categories.indexOfFirst { it.id == id }.let { if (it >= 0) it else categories.size }
}