package talkingshell.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.ide.CopyPasteManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol
import talkingshell.core.telemetry.ContainerInfo
import talkingshell.core.telemetry.DiskInfo
import talkingshell.core.telemetry.SystemSnapshot
import talkingshell.core.telemetry.TelemetrySource
import talkingshell.ide.ops.LocalTelemetrySource
import talkingshell.ide.ssh.HostKeyIssues
import talkingshell.ide.ssh.SshTelemetrySource
import java.awt.datatransfer.StringSelection
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 刷新间隔选项；0 表示暂停轮询。 */
private val REFRESH_OPTIONS = listOf(1_000L to "1s", 5_000L to "5s", 10_000L to "10s", 0L to "PAUSE")
private const val DEFAULT_INTERVAL_MS = 5_000L
private const val HISTORY_SIZE = 40
/** 标签页切走后，空闲超过这个时长就释放数据源（SSH 会话 / 本机采集器）。 */
private const val IDLE_TIMEOUT_MS = 5 * 60 * 1_000L

private val SAMPLED_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

/**
 * 编辑区运维面板：展示真实系统快照，目标可以是 SSH 主机，也可以是本机。
 *
 * 数据链路：`SshTelemetrySource` / `LocalTelemetrySource`（ide）→ `SnapshotParser`（core）→ [SystemSnapshot] → 本组件。
 * 轮询间隔可选 1s / 5s / 10s / 暂停，手动 REFRESH 立即采样一次。
 */
@Composable
internal fun OpsPanelContent(
    connection: Connection?,
    savedPassword: String,
    passwordProvider: () -> String?,
    visible: State<Boolean>,
) {
    val style = terminalStyle()
    val isVisible by visible
    var snapshot by remember { mutableStateOf<SystemSnapshot?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var releasedByIdle by remember(connection?.id) { mutableStateOf(false) }
    var sampling by remember { mutableStateOf(false) }
    var intervalMs by remember { mutableStateOf(DEFAULT_INTERVAL_MS) }
    var credential by remember(connection?.id) { mutableStateOf(savedPassword) }
    // 复用一条数据源：SSH 复用会话，本机复用同一个采集器；关闭面板时释放
    var source by remember(connection?.id) { mutableStateOf<TelemetrySource?>(null) }
    val loadHistory = remember { mutableStateListOf<Double>() }
    val scope = rememberCoroutineScope()

    DisposableEffect(connection?.id) {
        onDispose {
            source?.close()
            source = null
        }
    }

    suspend fun sampleOnce() {
        val target = connection ?: return
        if (sampling) return
        sampling = true
        try {
            var active = source
            if (active == null) {
                active = if (target.protocol == ConnectionProtocol.LOCAL) {
                    LocalTelemetrySource()
                } else {
                    val password = credential
                    if (password.isBlank()) {
                        // 自动轮询不能弹模态框：只提示，等用户在 REFRESH 回调里输入
                        errorText = "需要密码：点 REFRESH 输入，或重新保存连接密码"
                        return
                    }
                    SshTelemetrySource(target, password)
                }
                source = active
            }

            val result = withContext(Dispatchers.IO) {
                runCatching { active.sample() }
            }
            result.fold(
                onSuccess = { sample ->
                    snapshot = sample
                    errorText = null
                    releasedByIdle = false
                    loadHistory.add(sample.load.one)
                    if (loadHistory.size > HISTORY_SIZE) loadHistory.removeAt(0)
                },
                onFailure = { error ->
                    // 会话可能已不可用：丢掉它，下一次采样重新建立
                    runCatching { active.close() }
                    source = null
                    // 主机密钥冲突单独提示，比 MINA 的「Server key rejected」更明确
                    errorText = HostKeyIssues.consume(target.host)
                        ?: error.message
                        ?: error.javaClass.simpleName
                }
            )
        } finally {
            sampling = false
        }
    }

    LaunchedEffect(connection?.id, intervalMs, isVisible) {
        // 标签页切走时停止轮询；5 分钟后由下面的 effect 释放数据源
        if (connection == null || !isVisible) return@LaunchedEffect
        while (true) {
            sampleOnce()
            if (intervalMs <= 0L) break
            delay(intervalMs)
        }
    }

    LaunchedEffect(connection?.id, isVisible) {
        if (connection == null) return@LaunchedEffect
        if (isVisible) {
            releasedByIdle = false
            return@LaunchedEffect
        }
        delay(IDLE_TIMEOUT_MS)
        val active = source ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { active.close() }
        }
        if (source === active) {
            source = null
            releasedByIdle = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .terminalBackdrop(style)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Header(
            subtitle = connection?.let {
                if (it.protocol == ConnectionProtocol.LOCAL) "local · ${it.name}" else "ssh · ${it.endpoint}"
            } ?: "no target selected",
            busy = sampling,
            style = style,
            onRefresh = {
                // 模态框必须在 EDT 上弹，不能在 LaunchedEffect 的协程里同步调用
                if (connection != null && connection.protocol != ConnectionProtocol.LOCAL && credential.isBlank()) {
                    passwordProvider()?.takeIf { it.isNotBlank() }?.let { credential = it }
                }
                scope.launch { sampleOnce() }
            }
        )

        val sourceLabel = if (connection?.protocol == ConnectionProtocol.LOCAL) "local" else "ssh"
        StatusLine(
            sourceLabel = sourceLabel,
            snapshot = snapshot,
            errorText = errorText,
            releasedByIdle = releasedByIdle,
            sampling = sampling,
            style = style,
        )

        TerminalRule(style)

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when {
                connection == null -> Hint("> 在工具窗口选择一个目标连接，再执行 /ops", style)
                snapshot == null && errorText == null -> Hint("> connecting…", style)
                else -> snapshot?.let { SnapshotSections(it, loadHistory.toList(), style) }
            }
        }

        TerminalRule(style)

        Footer(
            intervalMs = intervalMs,
            snapshot = snapshot,
            style = style,
            onIntervalChange = { intervalMs = it },
            onCopy = { snapshot?.let { copyToClipboard(it) } }
        )
    }
}

@Composable
private fun Header(
    subtitle: String,
    busy: Boolean,
    style: Style,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PromptBadge(style, size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "[ OPS PANEL ]",
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = style.primary
                )
                Spacer(Modifier.width(5.dp))
                BlinkingCursor(style)
            }
            Text(subtitle, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = style.muted)
        }
        Text(
            if (busy) "sampling…" else "idle",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = if (busy) style.accent else style.muted
        )
        Spacer(Modifier.width(8.dp))
        ActionText("REFRESH", style, onClick = onRefresh)
    }
}

@Composable
private fun StatusLine(
    sourceLabel: String,
    snapshot: SystemSnapshot?,
    errorText: String?,
    releasedByIdle: Boolean,
    sampling: Boolean,
    style: Style,
) {
    val text = when {
        releasedByIdle -> "source: $sourceLabel · idle session released · 切回后自动重连"
        errorText != null -> "! $errorText"
        snapshot != null -> buildString {
            append("source: $sourceLabel · sampled ")
            append(SAMPLED_FORMAT.format(Instant.ofEpochMilli(snapshot.sampledAtMillis)))
            snapshot.latencyMillis?.let { append(" · latency ${it}ms") }
            if (sampling) append(" · refreshing…")
        }
        else -> "source: $sourceLabel · connecting…"
    }

    Text(
        text,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        color = when {
            errorText != null -> style.danger
            releasedByIdle -> style.accent
            else -> style.muted
        }
    )
}

@Composable
private fun Hint(text: String, style: Style) {
    Text(text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = style.muted)
}

@Composable
private fun SnapshotSections(
    snapshot: SystemSnapshot,
    history: List<Double>,
    style: Style,
) {
    SectionLabel("system", style)
    MetricLine("host", snapshot.host.hostname, style)
    MetricLine("os", snapshot.host.os, style)
    MetricLine("kernel", "${snapshot.host.kernel} ${snapshot.host.arch}".trim(), style)
    MetricLine("cpu", snapshot.host.cpuModel.ifBlank { "-" }, style)
    MetricLine("cores", "${snapshot.host.cores}", style)

    TerminalRule(style)

    SectionLabel("load", style)
    MetricLine(
        "load",
        "%.2f / %.2f / %.2f".format(snapshot.load.one, snapshot.load.five, snapshot.load.fifteen),
        style
    )
    MetricLine(
        "tasks",
        "${snapshot.load.runningTasks} running / ${snapshot.load.totalTasks} total",
        style
    )
    MetricLine("uptime", formatUptime(snapshot.load.uptimeSeconds), style)
    if (history.size > 1) {
        MetricLine("trend", sparkline(history), style, valueColor = style.accent)
    }

    TerminalRule(style)

    SectionLabel("memory", style)
    GaugeLine("used", snapshot.memory.usedPercent, style)
    MetricLine(
        "detail",
        "${kb(snapshot.memory.usedKb)} / ${kb(snapshot.memory.totalKb)} · cached ${kb(snapshot.memory.cachedKb)}",
        style
    )
    if (snapshot.memory.swapTotalKb > 0) {
        GaugeLine("swap", snapshot.memory.swapUsedPercent, style)
    }

    TerminalRule(style)

    SectionLabel("disks", style)
    if (snapshot.disks.isEmpty()) {
        MetricLine("mount", "-", style)
    } else {
        snapshot.disks.take(6).forEach { disk -> DiskLine(disk, style) }
    }

    TerminalRule(style)

    SectionLabel("processes", style)
    if (snapshot.processes.isEmpty()) {
        MetricLine("top", "-", style)
    } else {
        snapshot.processes.take(6).forEach { process ->
            MetricLine(
                "%${process.pid}",
                "%5.1f%% cpu  %4.1f%% mem  ${process.command}".format(
                    process.cpuPercent,
                    process.memoryPercent
                ),
                style
            )
        }
    }

    TerminalRule(style)

    SectionLabel("network", style)
    if (snapshot.network.interfaces.isEmpty()) {
        MetricLine("iface", "-", style)
    } else {
        snapshot.network.interfaces.take(4).forEach { nic ->
            MetricLine(nic.name, "rx ${bytes(nic.rxBytes)}  tx ${bytes(nic.txBytes)}", style)
        }
    }
    MetricLine(
        "listen",
        snapshot.network.listeningPorts.take(12).joinToString(",").ifBlank { "-" },
        style
    )

    TerminalRule(style)

    SectionLabel("services", style)
    MetricLine(
        "failed",
        snapshot.services.failedUnits.joinToString(", ").ifBlank { "none" },
        style,
        valueColor = if (snapshot.services.failedUnits.isEmpty()) style.primary else style.danger
    )
    MetricLine("ssh fail", "${snapshot.services.sshFailureCount} (last 200 lines)", style)
    MetricLine("last", snapshot.services.lastLogins.firstOrNull().orEmpty().ifBlank { "-" }, style)

    TerminalRule(style)

    SectionLabel("containers", style)
    ContainerTable(snapshot.services.containers, style)
}

/** 定宽列：等宽字体下按字符数对齐，超宽内容按列截断。 */
private val CONTAINER_COLUMNS = listOf(
    "NAME" to 14,
    "IMAGE" to 20,
    "STATUS" to 16,
    "PORTS" to 18,
    "SERVICE" to 10,
)

private fun tableRow(cells: List<String>, widths: List<Int>): String =
    cells.zip(widths).joinToString(" ") { (text, width) -> text.take(width).padEnd(width) }

@Composable
private fun ContainerTable(containers: List<ContainerInfo>, style: Style) {
    if (containers.isEmpty()) {
        MetricLine("containers", "-", style)
        return
    }

    val widths = CONTAINER_COLUMNS.map { it.second }
    Text(
        tableRow(CONTAINER_COLUMNS.map { it.first }, widths),
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted
    )
    containers.take(10).forEach { container ->
        Text(
            tableRow(
                listOf(
                    container.name,
                    container.image,
                    container.status,
                    container.ports.ifBlank { "-" },
                    container.service.ifBlank { "-" },
                ),
                widths
            ),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = when {
                !container.running -> style.danger
                container.healthy -> style.accent
                else -> style.primary
            }
        )
    }
}

@Composable
private fun Footer(
    intervalMs: Long,
    snapshot: SystemSnapshot?,
    style: Style,
    onIntervalChange: (Long) -> Unit,
    onCopy: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "> poll",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted
        )
        Spacer(Modifier.width(8.dp))
        REFRESH_OPTIONS.forEach { (value, label) ->
            val selected = value == intervalMs
            Text(
                if (selected) "[ $label ]" else label,
                modifier = Modifier
                    .clickable { onIntervalChange(value) }
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = if (selected) style.accent else style.muted
            )
        }
        Spacer(Modifier.weight(1f))
        ActionText(
            "COPY MD",
            style,
            onClick = onCopy,
            color = if (snapshot == null) style.muted.copy(alpha = 0.5f) else style.accent
        )
    }
}

@Composable
private fun MetricLine(
    label: String,
    value: String,
    style: Style,
    valueColor: Color = style.primary,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FieldLabel(label, style, width = 76.dp)
        Text(value, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = valueColor)
    }
}

/** `used     ███████░░░░░░░░░░░   43%`，超过阈值时整条变红。 */
@Composable
private fun GaugeLine(label: String, percent: Int, style: Style) {
    val color = gaugeColor(percent, style)
    val filled = (percent * BAR_CELLS / 100).coerceIn(0, BAR_CELLS)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FieldLabel(label, style, width = 76.dp)
        Text(
            "█".repeat(filled) + "░".repeat(BAR_CELLS - filled),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = color
        )
        Spacer(Modifier.width(10.dp))
        Text("$percent%", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = color)
    }
}

@Composable
private fun DiskLine(disk: DiskInfo, style: Style) {
    val color = gaugeColor(disk.usedPercent, style)
    val filled = (disk.usedPercent * BAR_CELLS / 100).coerceIn(0, BAR_CELLS)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FieldLabel(disk.mount, style, width = 76.dp)
        Text(
            "█".repeat(filled) + "░".repeat(BAR_CELLS - filled),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = color
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "${disk.usedPercent}% of ${kb(disk.totalKb)}",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted
        )
    }
}

private fun gaugeColor(percent: Int, style: Style): Color = when {
    percent >= 90 -> style.danger
    percent >= 75 -> style.accent.copy(alpha = 0.7f)
    else -> style.accent
}

/** 把最近若干次采样画成字符曲线。 */
private fun sparkline(values: List<Double>): String {
    val blocks = "▁▂▃▄▅▆▇█"
    if (values.isEmpty()) return ""
    val max = values.max().coerceAtLeast(0.01)
    return values.joinToString("") { value ->
        val index = ((value / max) * (blocks.length - 1)).toInt().coerceIn(0, blocks.length - 1)
        blocks[index].toString()
    }
}

private fun formatUptime(seconds: Long): String {
    val days = seconds / 86_400
    val hours = seconds % 86_400 / 3_600
    val minutes = seconds % 3_600 / 60
    return "${days}d ${hours.toString().padStart(2, '0')}:${minutes.toString().padStart(2, '0')}"
}

private fun kb(value: Long): String = when {
    value >= 1_048_576 -> "%.1f GiB".format(value / 1_048_576.0)
    value >= 1_024 -> "%.0f MiB".format(value / 1_024.0)
    else -> "$value KiB"
}

private fun bytes(value: Long): String = when {
    value >= 1_073_741_824 -> "%.1f GiB".format(value / 1_073_741_824.0)
    value >= 1_048_576 -> "%.1f MiB".format(value / 1_048_576.0)
    value >= 1_024 -> "%.0f KiB".format(value / 1_024.0)
    else -> "$value B"
}

/** 复制为 Markdown，方便贴到工单/群聊里。 */
private fun copyToClipboard(snapshot: SystemSnapshot) {
    val text = buildString {
        appendLine("# ${snapshot.host.hostname}")
        appendLine()
        appendLine("| 项 | 值 |")
        appendLine("| --- | --- |")
        appendLine("| OS | ${snapshot.host.os} |")
        appendLine("| Kernel | ${snapshot.host.kernel} (${snapshot.host.arch}) |")
        appendLine("| CPU | ${snapshot.host.cpuModel} × ${snapshot.host.cores} |")
        appendLine(
            "| Load | %.2f / %.2f / %.2f |".format(
                snapshot.load.one, snapshot.load.five, snapshot.load.fifteen
            )
        )
        appendLine("| Uptime | ${formatUptime(snapshot.load.uptimeSeconds)} |")
        appendLine(
            "| Memory | ${kb(snapshot.memory.usedKb)} / ${kb(snapshot.memory.totalKb)} (${snapshot.memory.usedPercent}%) |"
        )
        snapshot.disks.forEach { disk ->
            appendLine("| Disk ${disk.mount} | ${kb(disk.usedKb)} / ${kb(disk.totalKb)} (${disk.usedPercent}%) |")
        }
        appendLine("| Listening | ${snapshot.network.listeningPorts.joinToString(",")} |")
        appendLine("| Failed units | ${snapshot.services.failedUnits.joinToString(", ").ifBlank { "none" }} |")
        appendLine("| SSH failures | ${snapshot.services.sshFailureCount} |")

        if (snapshot.services.containers.isNotEmpty()) {
            appendLine()
            appendLine("## containers")
            appendLine("| name | image | status | ports | service |")
            appendLine("| --- | --- | --- | --- | --- |")
            snapshot.services.containers.forEach { container ->
                appendLine(
                    "| ${container.name} | ${container.image} | ${container.status} | " +
                        "${container.ports} | ${container.service} |"
                )
            }
        }
    }
    CopyPasteManager.getInstance().setContents(StringSelection(text))
}

private const val BAR_CELLS = 18
