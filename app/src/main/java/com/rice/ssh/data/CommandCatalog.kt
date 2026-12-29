package com.rice.ssh.data

/** Stable identifier used for commands and scripts that have no category assigned. */
const val UNCATEGORIZED_COMMAND_CATEGORY_ID = ""

/** Sync collection key for user-created command categories. */
const val COL_COMMAND_CATEGORIES = "command_categories"

/** Maximum number of characters allowed in a custom command or script description. */
const val MAX_COMMAND_DESCRIPTION_LENGTH = 100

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
 * environments. Linux entries are limited to broadly available, read-only information commands
 * and scripts that need no manual arguments.
 *
 * @property id Stable built-in identifier used when running or duplicating the entry.
 * @property categoryId Identifier of the owning category.
 * @property name English display name.
 * @property description Short English explanation of what the command or script does.
 * @property content Shell, Bash, or PowerShell command or script body.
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
 * @property categoryId Owning category identifier, or blank when uncategorized.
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

    /**
     * Returns whether this entry is a script, detected by any content line beginning with `#`.
     * Scripts are executed in one batch and omit inline previews in lists.
     */
    val isScript: Boolean
        get() = ScriptExecution.isScript(content)
}

/**
 * Built-in command and script catalog.
 *
 * Categories cover Linux, Windows, and macOS. Each category contains concise, read-only
 * commands and a few common multi-line diagnostic scripts. Users can disable a category
 * globally, assign specific categories to each connection, and create additional categories of
 * their own. Commands without a category live directly at the top level of the terminal
 * long-press menu and are not a separate selectable category.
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
        CommandCategory("linux", "Linux", "Linux"),
        CommandCategory("windows", "Windows", "Windows"),
        CommandCategory("macos", "macOS", "macOS"),
    )

    private val legacyLinuxCategoryIds = setOf(
        "linux-system",
        "linux-network",
        "linux-files",
        "linux-ops",
        "linux-users",
        "linux-logs",
    )

    /**
     * Maps retired category identifiers to their current equivalent.
     *
     * The six former Linux domain categories collapse into the single `linux` category, while the
     * retired `linux-backup` category becomes uncategorized.
     */
    fun normalizeCategoryId(id: String): String {
        val clean = id.trim()
        return when (clean) {
            "custom", "linux-backup" -> UNCATEGORIZED_COMMAND_CATEGORY_ID
            in legacyLinuxCategoryIds -> "linux"
            else -> clean
        }
    }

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
        // Linux
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-linux-system-info",
            "linux",
            "System information",
            "Show kernel, architecture, and distribution information.",
            "uname -a && cat /etc/os-release",
        ),
        BuiltInCommand(
            "builtin-linux-cpu-info",
            "linux",
            "CPU information",
            "Display processor model, core count, and cache details.",
            "lscpu",
        ),
        BuiltInCommand(
            "builtin-linux-memory-usage",
            "linux",
            "Memory usage",
            "Display total, used, and available memory.",
            "free -h",
        ),
        BuiltInCommand(
            "builtin-linux-disk-usage",
            "linux",
            "Disk usage",
            "Show filesystem capacity and mount points.",
            "df -h",
        ),
        BuiltInCommand(
            "builtin-linux-uptime",
            "linux",
            "System load",
            "Show uptime and one, five, and fifteen minute load averages.",
            "uptime",
        ),
        BuiltInCommand(
            "builtin-linux-top-memory",
            "linux",
            "Top memory processes",
            "List the ten processes using the most memory.",
            "ps -eo pid,user,%mem,%cpu,comm --sort=-%mem | head -n 11",
        ),
        BuiltInCommand(
            "builtin-linux-process-overview",
            "linux",
            "Running processes",
            "List the twenty processes using the most CPU.",
            "ps -eo pid,user,%cpu,%mem,comm --sort=-%cpu | head -n 21",
        ),
        BuiltInCommand(
            "builtin-linux-ip-addresses",
            "linux",
            "Show IP addresses",
            "List network interfaces and their addresses.",
            "ip -br addr 2>/dev/null || ifconfig",
        ),
        BuiltInCommand(
            "builtin-linux-routing-table",
            "linux",
            "Routing table",
            "Display the current kernel routing table.",
            "ip route",
        ),
        BuiltInCommand(
            "builtin-linux-listening-ports",
            "linux",
            "Listening ports",
            "List TCP and UDP sockets listening for connections.",
            "ss -tulpn",
        ),
        BuiltInCommand(
            "builtin-linux-ping-test",
            "linux",
            "Ping test",
            "Send four ICMP echo requests to a public resolver.",
            "ping -c 4 1.1.1.1",
        ),
        BuiltInCommand(
            "builtin-linux-public-ip",
            "linux",
            "Public IP address",
            "Query the current outbound public IP address.",
            "curl -fsS --max-time 5 https://ifconfig.me 2>/dev/null || wget -qO- --timeout=5 https://ifconfig.me 2>/dev/null; echo",
        ),
        BuiltInCommand(
            "builtin-linux-dns-lookup",
            "linux",
            "DNS lookup",
            "Resolve a hostname using system and DNS lookup tools.",
            "getent hosts example.com || nslookup example.com",
        ),
        BuiltInCommand(
            "builtin-linux-directory-sizes",
            "linux",
            "Directory sizes",
            "Show sizes of entries in the current directory, sorted.",
            "du -sh * .[!.]* 2>/dev/null | sort -h",
        ),
        BuiltInCommand(
            "builtin-linux-find-large-files",
            "linux",
            "Find large files",
            "Find files larger than 100 MB in the current tree.",
            "find . -type f -size +100M -exec ls -lh {} + 2>/dev/null",
        ),
        BuiltInCommand(
            "builtin-linux-directory-listing",
            "linux",
            "Detailed directory listing",
            "List all entries with permissions, sizes, and timestamps.",
            "ls -lah",
        ),
        BuiltInCommand(
            "builtin-linux-logged-in-users",
            "linux",
            "Logged-in users",
            "Show who is logged in and what they are running.",
            "w",
        ),
        BuiltInCommand(
            "builtin-linux-current-identity",
            "linux",
            "Current identity",
            "Display the current user and group IDs.",
            "id",
        ),
        BuiltInCommand(
            "builtin-linux-system-report",
            "linux",
            "System report script",
            "Collect hostname, OS, kernel, uptime, CPU, memory, disk, and network details.",
            """
            #!/usr/bin/env bash
            # Collect a one-shot Linux system report.
            set -uo pipefail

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
            free -h 2>/dev/null || true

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
            "linux",
            "CPU monitor script",
            "Print a one-shot snapshot of CPU usage and the top processes.",
            """
            #!/usr/bin/env bash
            # Print a one-shot CPU usage snapshot.
            set -uo pipefail

            echo "===== CPU monitor $(date '+%F %T') ====="
            top -bn1 2>/dev/null | grep "Cpu(s)" | head -n 1 || true
            echo ""
            echo "-- Top processes by CPU --"
            ps -eo pid,ppid,user,pcpu,pmem,etime,comm --sort=-pcpu 2>/dev/null | head -n 11
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-memory-monitor",
            "linux",
            "Memory monitor script",
            "Show memory usage, top consumers, and warn when usage reaches 80%.",
            """
            #!/usr/bin/env bash
            # Show memory usage and warn when it reaches 80%.
            set -uo pipefail

            threshold=80
            echo "===== Memory monitor $(date '+%F %T') ====="
            free -h 2>/dev/null || true

            used_pct=$(free -m 2>/dev/null | awk '/Mem:/{printf "%.0f", ${'$'}3/${'$'}2*100}')
            echo ""
            echo "Usage: ${'$'}{used_pct:-unknown}% (warn at ${'$'}{threshold}%)"
            echo ""
            echo "----- Top 10 memory processes -----"
            ps -eo pid,user,rss,pmem,comm --sort=-rss 2>/dev/null | head -n 11

            if [ -n "${'$'}{used_pct:-}" ] && [ "${'$'}used_pct" -ge "${'$'}threshold" ]; then
                echo ""
                echo "[WARNING] Memory usage ${'$'}{used_pct}% reached ${'$'}{threshold}%"
            fi
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-disk-check",
            "linux",
            "Disk threshold check script",
            "Report filesystem usage and flag mounts at or above 80% utilization.",
            """
            #!/usr/bin/env bash
            # Report filesystem usage and flag mounts at or above 80%.
            set -uo pipefail

            threshold=80
            echo "===== Disk usage check $(date '+%F %T') ====="
            echo ""
            df -hP 2>/dev/null | awk -v threshold="${'$'}threshold" 'NR==1 {print; next} /tmpfs|devtmpfs|overlay|squashfs|loop/ {next} {
                usage = ${'$'}5
                gsub("%", "", usage)
                flag = (usage + 0 >= threshold + 0) ? "  [WARNING]" : ""
                printf "%-32s %7s %7s %5s %s%s\n", ${'$'}1, ${'$'}2, ${'$'}3, ${'$'}5, ${'$'}6, flag
            }'
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-port-check",
            "linux",
            "Port connectivity check script",
            "Probe common local TCP ports (22, 80, 443) and show whether they are open.",
            """
            #!/usr/bin/env bash
            # Probe common local ports.
            set -uo pipefail

            host=127.0.0.1
            ports=(22 80 443)

            echo "===== Local port check $(date '+%F %T') ====="
            for port in "${'$'}{ports[@]}"; do
                if timeout 3 bash -c "echo >/dev/tcp/${'$'}host/${'$'}port" 2>/dev/null; then
                    echo "  [OPEN]             ${'$'}{host}:${'$'}{port}"
                else
                    echo "  [CLOSED/FILTERED]  ${'$'}{host}:${'$'}{port}"
                fi
            done
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-batch-ping",
            "linux",
            "Batch ping script",
            "Ping public DNS hosts (1.1.1.1, 8.8.8.8, 9.9.9.9) and print an up/down summary.",
            """
            #!/usr/bin/env bash
            # Ping public DNS hosts and summarize reachability.
            set -uo pipefail

            hosts=(1.1.1.1 8.8.8.8 9.9.9.9)
            up=0
            down=0
            echo "===== Public DNS ping $(date '+%F %T') ====="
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
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-linux-bandwidth-monitor",
            "linux",
            "Bandwidth monitor script",
            "Take a two-second throughput sample on the primary network interface.",
            """
            #!/usr/bin/env bash
            # Sample network throughput for two seconds from /proc/net/dev.
            set -uo pipefail

            interval=2
            iface=$(ls /sys/class/net 2>/dev/null | grep -v "^lo${'$'}" | head -n 1)
            [ -n "${'$'}iface" ] || { echo "No network interface found."; exit 0; }
            [ -r /proc/net/dev ] || { echo "/proc/net/dev is not available."; exit 0; }

            read_bytes() {
                awk -v iface="${'$'}1" '${'$'}1 == iface":" {print ${'$'}2, ${'$'}10}' /proc/net/dev
            }

            echo "===== Bandwidth sample: ${'$'}iface (${'$'}{interval}s) ====="
            printf "%-20s %12s %12s\n" "Time" "Receive" "Transmit"
            read -r rx1 tx1 < <(read_bytes "${'$'}iface")
            sleep "${'$'}interval"
            read -r rx2 tx2 < <(read_bytes "${'$'}iface")
            drx=$((rx2 - rx1))
            dtx=$((tx2 - tx1))

            fmt() {
                awk -v bytes="${'$'}1" -v secs="${'$'}interval" 'BEGIN {
                    rate = bytes / secs
                    if (rate > 1073741824) printf "%.2f GB/s", rate / 1073741824
                    else if (rate > 1048576) printf "%.2f MB/s", rate / 1048576
                    else if (rate > 1024) printf "%.2f KB/s", rate / 1024
                    else printf "%.0f B/s", rate
                }'
            }
            printf "%-20s %12s %12s\n" "$(date '+%F %T')" "$(fmt "${'$'}drx")" "$(fmt "${'$'}dtx")"
            """.trimIndent(),
        ),

        // ---------------------------------------------------------------------------------------
        // Windows
        // ---------------------------------------------------------------------------------------
        BuiltInCommand(
            "builtin-windows-system-info",
            "windows",
            "System information",
            "Display detailed Windows system information.",
            "systeminfo",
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
            "builtin-windows-running-services",
            "windows",
            "Running services",
            "List currently running Windows services.",
            "Get-Service | Where-Object Status -eq 'Running' | Select-Object Name, DisplayName",
        ),
        BuiltInCommand(
            "builtin-windows-system-report",
            "windows",
            "PowerShell system report script",
            "Collect Windows version, architecture, uptime, CPU, memory, and disk information.",
            """
            # PowerShell system report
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
            "PowerShell batch ping script",
            "Ping public DNS hosts (1.1.1.1, 8.8.8.8, 9.9.9.9) and print an up/down summary.",
            """
            # PowerShell public DNS ping
            ${'$'}Hosts = @("1.1.1.1", "8.8.8.8", "9.9.9.9")
            ${'$'}up = 0
            ${'$'}down = 0

            Write-Host "===== Public DNS ping $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') ====="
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
            """.trimIndent(),
        ),
        BuiltInCommand(
            "builtin-windows-disk-check",
            "windows",
            "PowerShell disk check script",
            "Report free space for local drives and flag drives below 10 percent free.",
            """
            # PowerShell disk report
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
            "PowerShell service check script",
            "List running Windows services and their display names.",
            """
            # PowerShell service check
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
            "PowerShell find large files script",
            "List the 20 largest files under the current directory with sizes in MB.",
            """
            # PowerShell find large files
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
            "builtin-macos-network-services",
            "macos",
            "Network services list",
            "List all configured macOS network services.",
            "networksetup -listallnetworkservices",
        ),
        BuiltInCommand(
            "builtin-macos-system-report",
            "macos",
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
            "builtin-macos-service-check",
            "macos",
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
            builtIn = true,
            description = item.description,
        )
    }

    /** Converts a persisted custom command into the shared runtime entry model. */
    fun entryFromSnippet(snippet: Snippet): CommandEntry = CommandEntry(
        id = snippet.id,
        name = snippet.name,
        content = snippet.content,
        categoryId = normalizeCategoryId(snippet.categoryId),
        builtIn = false,
        description = snippet.description.ifBlank { null },
    )

    /** Returns built-in entries followed by converted [customSnippets]. */
    fun allEntries(customSnippets: List<Snippet>): List<CommandEntry> =
        builtInEntries() + customSnippets.map(::entryFromSnippet)

    /** Menu categories and entries available for one connection's assigned category set. */
    data class MenuSelection(
        val categories: List<CommandCategory>,
        val entries: List<CommandEntry>,
    )

    /**
     * Resolves the commands shown by the terminal menu for a connection.
     *
     * Uncategorized entries are always available at the top level. Categorized entries require
     * both an assignment to the connection and an enabled category in settings.
     */
    fun menuSelection(
        customSnippets: List<Snippet>,
        customCategories: List<CommandCategory>,
        assignedCategoryIds: Set<String>,
        disabledCategoryIds: Set<String>,
    ): MenuSelection {
        val availableCategories = combinedCategories(customCategories)
        val knownCategoryIds = availableCategories.mapTo(HashSet()) { it.id }
        val categories = availableCategories.filter {
            it.id in assignedCategoryIds && it.id !in disabledCategoryIds
        }
        val entries = allEntries(customSnippets).filter { entry ->
            val categoryId = normalizeCategoryId(entry.categoryId)
            categoryId.isBlank() ||
                (categoryId in knownCategoryIds &&
                    categoryId !in disabledCategoryIds &&
                    categoryId in assignedCategoryIds)
        }
        return MenuSelection(categories, entries)
    }

    /** Looks up built-in content by identifier for startup-script resolution. */
    fun builtInContent(id: String): String? = builtIns.firstOrNull { it.id == id }?.content

    /** Orders arbitrary category identifiers according to the catalog, unknown IDs last. */
    fun categoryOrder(id: String, customCategories: List<CommandCategory> = emptyList()): Int =
        displayCategories(customCategories).indexOfFirst { it.id == id }.let { if (it >= 0) it else Int.MAX_VALUE }
}
