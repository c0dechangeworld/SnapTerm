package talkingshell.ide.ops

import talkingshell.core.telemetry.SnapshotParser
import talkingshell.core.telemetry.SystemSnapshot
import talkingshell.core.telemetry.TelemetrySource
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 本机遥测采集：在本地执行命令，拼出和 SSH 采集相同的 `###KEY` 分段，
 * 再交给 core 的 [SnapshotParser] 解析。远程与本地因此共用一套快照结构与界面。
 *
 * Linux 优先读 `/proc`；macOS 用 `sysctl` / `vm_stat` / `netstat` / `lsof` 还原成解析器认识的格式。
 */
internal class LocalTelemetrySource : TelemetrySource {

    override fun sample(): SystemSnapshot {
        val startedAt = System.currentTimeMillis()
        val raw = collectRaw()
        return SnapshotParser.parse(
            raw = raw,
            sampledAtMillis = System.currentTimeMillis(),
            latencyMillis = (System.currentTimeMillis() - startedAt).toInt(),
        )
    }

    private fun collectRaw(): String {
        val mac = System.getProperty("os.name").contains("mac", ignoreCase = true)
        return buildString {
            section("HOSTNAME") { exec("hostname") }
            section("OS") {
                if (mac) {
                    "PRETTY_NAME=\"${exec("sw_vers -productName")} ${exec("sw_vers -productVersion")}\""
                } else {
                    exec("grep -E '^PRETTY_NAME=' /etc/os-release")
                }
            }
            section("UNAME") { exec("uname -srm") }
            section("CPUINFO") {
                if (mac) "model name: ${exec("sysctl -n machdep.cpu.brand_string")}"
                else exec("grep -m1 'model name' /proc/cpuinfo")
            }
            section("NPROC") { exec("getconf _NPROCESSORS_ONLN").ifBlank { exec("nproc") } }
            section("LOAD") { if (mac) macLoad() else exec("cat /proc/loadavg") }
            section("UPTIME") { if (mac) macUptime() else exec("cat /proc/uptime") }
            section("MEM") {
                if (mac) macMemory()
                else exec("grep -E '^(MemTotal|MemFree|MemAvailable|Cached|SwapTotal|SwapFree):' /proc/meminfo")
            }
            section("DF") { exec("df -kP") }
            section("TOP") {
                exec(
                    if (mac) "ps -eo pid,pcpu,pmem,comm -r | head -8"
                    else "ps -eo pid=,pcpu=,pmem=,comm= --sort=-pcpu | head -8"
                )
            }
            section("NET") { if (mac) macNetwork() else exec("cat /proc/net/dev") }
            section("SS") {
                exec(
                    if (mac) "lsof -nP -iTCP -sTCP:LISTEN | head -16"
                    else "(ss -lntH 2>/dev/null || netstat -lnt 2>/dev/null) | head -16"
                )
            }
            section("FAILED") { if (mac) "" else exec("systemctl --failed --no-legend 2>/dev/null | head -8") }
            section("DOCKER") {
                exec(
                    "docker ps --format '{{.Names}}|{{.Image}}|{{.Status}}|{{.Ports}}|" +
                        "{{.Label \"com.docker.compose.service\"}}' 2>/dev/null | head -10"
                )
            }
            section("LAST") { exec(if (mac) "last -5" else "last -n 5") }
            section("SSHFAIL") {
                if (mac) "0"
                else exec("journalctl -u sshd -n 200 2>/dev/null | grep -c 'Failed password'")
            }
        }
    }

    private fun StringBuilder.section(key: String, body: () -> String) {
        append("###").append(key).append('\n').append(body()).append('\n')
    }

    private fun macLoad(): String {
        val average = exec("sysctl -n vm.loadavg").removePrefix("{").removeSuffix("}").trim()
        val running = exec("ps -eo state=").lineSequence().count { it.trim().startsWith("R") }
        val total = exec("ps -eo pid=").lineSequence().count { it.isNotBlank() }
        return "$average $running/$total"
    }

    private fun macUptime(): String {
        val boot = Regex("sec = (\\d+)")
            .find(exec("sysctl -n kern.boottime"))?.groupValues?.get(1)?.toLongOrNull()
        val seconds = boot?.let { System.currentTimeMillis() / 1000 - it } ?: 0L
        return "$seconds 0"
    }

    private fun macMemory(): String {
        val vmStat = exec("vm_stat")
        val pageSize = Regex("page size of (\\d+) bytes")
            .find(vmStat)?.groupValues?.get(1)?.toLongOrNull() ?: 4096L

        fun pages(label: String): Long = vmStat.lineSequence()
            .firstOrNull { it.trimStart().startsWith(label) }
            ?.substringAfter(':')
            ?.let { Regex("\\d+").find(it)?.value?.toLongOrNull() ?: 0L }
            ?: 0L

        val free = pages("Pages free:")
        val inactive = pages("Pages inactive:")
        val speculative = pages("Pages speculative:")
        val purgeable = pages("Pages purgeable:")
        val totalKb = exec("sysctl -n hw.memsize").toLongOrNull()?.div(1024) ?: 0L
        val availableKb = (free + inactive + speculative + purgeable) * pageSize / 1024
        val cachedKb = (inactive + purgeable) * pageSize / 1024

        val swap = exec("sysctl -n vm.swapusage")
        fun swapKb(key: String): Long {
            val megabytes = Regex("$key = ([0-9.]+)M")
                .find(swap)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            return (megabytes * 1024).toLong()
        }

        return listOf(
            "MemTotal: $totalKb kB",
            "MemFree: $availableKb kB",
            "MemAvailable: $availableKb kB",
            "Cached: $cachedKb kB",
            "SwapTotal: ${swapKb("total")} kB",
            "SwapFree: ${swapKb("free")} kB",
        ).joinToString("\n")
    }

    /** 把 `netstat -ib` 的列转成解析器认识的 `iface: rx ... tx` 格式（第 9 个数字是 tx）。 */
    private fun macNetwork(): String {
        val lines = exec("netstat -ib").lineSequence().toList()
        val header = lines.firstOrNull().orEmpty().trim().split(Regex("\\s+"))
        val rxIndex = header.indexOf("Ibytes")
        val txIndex = header.indexOf("Obytes")
        if (rxIndex < 0 || txIndex < 0) return ""
        return lines.drop(1).mapNotNull { line ->
            val columns = line.trim().split(Regex("\\s+"))
            if (columns.size <= maxOf(rxIndex, txIndex) || columns[0].startsWith("lo")) null
            else "${columns[0]}: ${columns[rxIndex]} 0 0 0 0 0 0 0 ${columns[txIndex]}"
        }.joinToString("\n")
    }

    private fun exec(command: String): String {
        val process = ProcessBuilder("/bin/sh", "-c", command)
            .redirectErrorStream(true)
            .start()
        val future = EXECUTOR.submit<String> {
            process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        }
        return try {
            future.get(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS).trim()
        } catch (_: TimeoutException) {
            process.destroyForcibly()
            ""
        } catch (_: Exception) {
            ""
        } finally {
            runCatching { process.destroy() }
        }
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 5_000L
        val EXECUTOR = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "TalkingShell-local-telemetry").apply { isDaemon = true }
        }
    }
}
