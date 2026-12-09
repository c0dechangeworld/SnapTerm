package talkingshell.core.telemetry

/**
 * 把一次批量采集的原始输出解析成 [SystemSnapshot]。
 *
 * 采集脚本用 `###KEY` 作为分段标记（见 ide 层的 `SshTelemetrySource`），
 * 这里只做纯文本解析，方便脱离 SSH 用真实样本做单元测试。
 */
object SnapshotParser {

    private const val MARK = "###"

    private val SKIPPED_FILESYSTEMS = setOf(
        "tmpfs", "devtmpfs", "overlay", "shm", "udev", "squashfs", "none"
    )

    fun parse(raw: String, sampledAtMillis: Long, latencyMillis: Int? = null): SystemSnapshot {
        val sections = split(raw)
        return SystemSnapshot(
            host = hostInfo(sections),
            load = loadInfo(sections),
            memory = memoryInfo(sections),
            disks = disks(sections),
            processes = processes(sections),
            network = networkInfo(sections),
            services = serviceInfo(sections),
            sampledAtMillis = sampledAtMillis,
            latencyMillis = latencyMillis,
        )
    }

    // ---- 分段 ----

    private fun split(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var key: String? = null
        val buffer = StringBuilder()

        raw.lineSequence().forEach { line ->
            if (line.startsWith(MARK)) {
                key?.let { result[it] = buffer.toString() }
                buffer.setLength(0)
                key = line.removePrefix(MARK).trim().uppercase()
            } else if (key != null) {
                buffer.append(line).append('\n')
            }
        }
        key?.let { result[it] = buffer.toString() }
        return result
    }

    private fun lines(section: String?): List<String> =
        section.orEmpty().lineSequence().map(String::trim).filter(String::isNotEmpty).toList()

    // ---- 各段解析 ----

    private fun hostInfo(sections: Map<String, String>): HostInfo {
        val uname = lines(sections["UNAME"]).firstOrNull().orEmpty().split(Regex("\\s+"))
        val pretty = lines(sections["OS"])
            .firstOrNull { it.startsWith("PRETTY_NAME=") }
            ?.removePrefix("PRETTY_NAME=")
            ?.trim('"')
            .orEmpty()

        return HostInfo(
            hostname = lines(sections["HOSTNAME"]).firstOrNull().orEmpty().ifBlank { "unknown" },
            os = pretty.ifBlank { uname.firstOrNull().orEmpty() },
            kernel = uname.getOrNull(1).orEmpty(),
            arch = uname.getOrNull(2).orEmpty(),
            cpuModel = lines(sections["CPUINFO"]).firstOrNull()
                ?.substringAfter(':', "")
                ?.trim()
                .orEmpty(),
            cores = lines(sections["NPROC"]).firstOrNull()?.toIntOrNull() ?: 0,
        )
    }

    private fun loadInfo(sections: Map<String, String>): LoadInfo {
        val tokens = lines(sections["LOAD"]).firstOrNull().orEmpty().split(Regex("\\s+"))
        val taskTokens = tokens.getOrNull(3).orEmpty().split('/')
        return LoadInfo(
            one = tokens.getOrNull(0)?.toDoubleOrNull() ?: 0.0,
            five = tokens.getOrNull(1)?.toDoubleOrNull() ?: 0.0,
            fifteen = tokens.getOrNull(2)?.toDoubleOrNull() ?: 0.0,
            runningTasks = taskTokens.getOrNull(0)?.toIntOrNull() ?: 0,
            totalTasks = taskTokens.getOrNull(1)?.toIntOrNull() ?: 0,
            uptimeSeconds = lines(sections["UPTIME"]).firstOrNull()
                ?.substringBefore(' ')
                ?.toDoubleOrNull()
                ?.toLong()
                ?: 0L,
        )
    }

    private fun memoryInfo(sections: Map<String, String>): MemoryInfo {
        val values = lines(sections["MEM"]).mapNotNull { line ->
            val parts = line.split(Regex("\\s+"))
            val value = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            parts[0].removeSuffix(":") to value
        }.toMap()

        val total = values["MemTotal"] ?: 0L
        val available = values["MemAvailable"] ?: values["MemFree"] ?: 0L
        val swapTotal = values["SwapTotal"] ?: 0L
        val swapFree = values["SwapFree"] ?: 0L

        return MemoryInfo(
            totalKb = total,
            availableKb = available,
            usedKb = (total - available).coerceAtLeast(0),
            cachedKb = values["Cached"] ?: 0L,
            swapTotalKb = swapTotal,
            swapUsedKb = (swapTotal - swapFree).coerceAtLeast(0),
        )
    }

    private fun disks(sections: Map<String, String>): List<DiskInfo> =
        lines(sections["DF"]).mapNotNull { line ->
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 6 || parts[0] == "Filesystem") return@mapNotNull null
            if (parts[0] in SKIPPED_FILESYSTEMS) return@mapNotNull null

            val total = parts[1].toLongOrNull() ?: return@mapNotNull null
            val used = parts[2].toLongOrNull() ?: return@mapNotNull null
            val available = parts[3].toLongOrNull() ?: return@mapNotNull null
            DiskInfo(
                mount = parts.drop(5).joinToString(" "),
                totalKb = total,
                usedKb = used,
                availableKb = available
            )
        }

    private fun processes(sections: Map<String, String>): List<ProcessInfo> =
        lines(sections["TOP"]).mapNotNull { line ->
            val parts = line.split(Regex("\\s+"), limit = 4)
            if (parts.size < 4) return@mapNotNull null
            val pid = parts[0].toIntOrNull() ?: return@mapNotNull null
            ProcessInfo(
                pid = pid,
                cpuPercent = parts[1].toDoubleOrNull() ?: 0.0,
                memoryPercent = parts[2].toDoubleOrNull() ?: 0.0,
                command = parts[3].trim(),
            )
        }

    private fun networkInfo(sections: Map<String, String>): NetworkInfo {
        val counters = lines(sections["NET"]).mapNotNull { line ->
            val separator = line.indexOf(':')
            if (separator <= 0) return@mapNotNull null
            val name = line.substring(0, separator).trim()
            val numbers = line.substring(separator + 1).trim().split(Regex("\\s+"))
            if (numbers.size < 9) return@mapNotNull null
            NetworkInterfaceInfo(
                name = name,
                rxBytes = numbers[0].toLongOrNull() ?: 0L,
                txBytes = numbers[8].toLongOrNull() ?: 0L,
            )
        }.filter { it.name != "lo" }

        val ports = lines(sections["SS"])
            .dropWhile { it.startsWith("State") || it.startsWith("Active") }
            .mapNotNull { line ->
                line.split(Regex("\\s+"))
                    .firstOrNull { token -> token.matches(Regex(".*:\\d+$")) }
                    ?.let { it.substringAfterLast(':') }
            }
            .distinct()

        return NetworkInfo(interfaces = counters, listeningPorts = ports)
    }

    private fun serviceInfo(sections: Map<String, String>): ServiceInfo = ServiceInfo(
        failedUnits = lines(sections["FAILED"]).mapNotNull { it.split(Regex("\\s+")).firstOrNull() },
        containers = containers(sections),
        lastLogins = lines(sections["LAST"]).filterNot { it.startsWith("wtmp begins") },
        sshFailureCount = lines(sections["SSHFAIL"]).firstOrNull()?.toIntOrNull() ?: 0,
    )

    /** `NAME|IMAGE|STATUS|PORTS|SERVICE`，由采集脚本用 `--format` 拼出。 */
    private fun containers(sections: Map<String, String>): List<ContainerInfo> =
        lines(sections["DOCKER"]).mapNotNull { line ->
            val fields = line.split('|', limit = 5)
            if (fields.size < 4) return@mapNotNull null
            ContainerInfo(
                name = fields[0].trim(),
                image = fields[1].trim(),
                status = fields[2].trim(),
                ports = fields[3].trim(),
                service = fields.getOrNull(4)?.trim().orEmpty(),
            )
        }
}
