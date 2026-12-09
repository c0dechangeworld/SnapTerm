package talkingshell.ide.ssh

import talkingshell.core.model.Connection
import talkingshell.core.telemetry.SnapshotParser
import talkingshell.core.telemetry.SystemSnapshot
import talkingshell.core.telemetry.TelemetrySource

/**
 * 基于 SSH 的真实遥测采集。
 *
 * 内部持有一条 [SshSession]，多次采样复用同一条连接（不再每次轮询都重新握手）；
 * 面板关闭时调用 [close] 释放连接。阻塞调用，必须在后台线程执行。
 */
internal class SshTelemetrySource(
    connection: Connection,
    password: String,
) : TelemetrySource {

    private val session = SshSession(connection, password)

    override fun sample(): SystemSnapshot {
        val output = StringBuilder()
        val startedAt = System.currentTimeMillis()

        val exit = session.exec(COLLECT_SCRIPT) { chunk -> output.append(chunk) }
        val raw = output.toString()
        // grep -c 无匹配会返回 1，所以 exit != 0 本身不代表失败；
        // 只有「非 0 退出码 + 完全没有输出」才是脚本整体没跑起来。
        if (exit != 0 && raw.isBlank()) {
            throw IllegalStateException("ssh telemetry collection failed (exit=$exit): empty output")
        }

        return SnapshotParser.parse(
            raw = raw,
            sampledAtMillis = System.currentTimeMillis(),
            latencyMillis = (System.currentTimeMillis() - startedAt).toInt(),
        )
    }

    override fun close() = session.close()

    private companion object {
        /**
         * 一次连接批量取数：每段用 `###KEY` 标记，core 的 SnapshotParser 按标记切分。
         * 全部命令都带 `2>/dev/null` 兜底，缺命令时该段为空而不是失败。
         */
        val COLLECT_SCRIPT: String = """
            echo '###HOSTNAME'; hostname 2>/dev/null
            echo '###OS'; grep -E '^PRETTY_NAME=' /etc/os-release 2>/dev/null
            echo '###UNAME'; uname -srm 2>/dev/null
            echo '###CPUINFO'; grep -m1 'model name' /proc/cpuinfo 2>/dev/null
            echo '###NPROC'; nproc 2>/dev/null
            echo '###LOAD'; cat /proc/loadavg 2>/dev/null
            echo '###UPTIME'; cat /proc/uptime 2>/dev/null
            echo '###MEM'; grep -E '^(MemTotal|MemFree|MemAvailable|Cached|SwapTotal|SwapFree):' /proc/meminfo 2>/dev/null
            echo '###DF'; df -kP 2>/dev/null
            echo '###TOP'; ps -eo pid=,pcpu=,pmem=,comm= --sort=-pcpu 2>/dev/null | head -8
            echo '###NET'; cat /proc/net/dev 2>/dev/null
            echo '###SS'; (ss -lntH 2>/dev/null || netstat -lnt 2>/dev/null) | head -16
            echo '###FAILED'; systemctl --failed --no-legend 2>/dev/null | head -8
            echo '###DOCKER'; docker ps --format '{{.Names}}|{{.Image}}|{{.Status}}|{{.Ports}}|{{.Label "com.docker.compose.service"}}' 2>/dev/null | head -10
            echo '###LAST'; last -n 5 2>/dev/null
            echo '###SSHFAIL'; journalctl -u sshd -n 200 2>/dev/null | grep -c 'Failed password'
        """.trimIndent()
    }
}
