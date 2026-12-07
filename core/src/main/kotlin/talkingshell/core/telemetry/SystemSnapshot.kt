package talkingshell.core.telemetry

/** 一次远程采集得到的系统快照；面板只读这个结构，换数据源不影响 UI。 */
data class SystemSnapshot(
    val host: HostInfo,
    val load: LoadInfo,
    val memory: MemoryInfo,
    val disks: List<DiskInfo>,
    val processes: List<ProcessInfo>,
    val network: NetworkInfo,
    val services: ServiceInfo,
    val sampledAtMillis: Long,
    val latencyMillis: Int?,
)

data class HostInfo(
    val hostname: String,
    val os: String,
    val kernel: String,
    val arch: String,
    val cpuModel: String,
    val cores: Int,
)

data class LoadInfo(
    val one: Double,
    val five: Double,
    val fifteen: Double,
    val runningTasks: Int,
    val totalTasks: Int,
    val uptimeSeconds: Long,
)

data class MemoryInfo(
    val totalKb: Long,
    val availableKb: Long,
    val usedKb: Long,
    val cachedKb: Long,
    val swapTotalKb: Long,
    val swapUsedKb: Long,
) {
    val usedPercent: Int = percentOf(usedKb, totalKb)

    val swapUsedPercent: Int = percentOf(swapUsedKb, swapTotalKb)
}

data class DiskInfo(
    val mount: String,
    val totalKb: Long,
    val usedKb: Long,
    val availableKb: Long,
) {
    val usedPercent: Int = percentOf(usedKb, totalKb)
}

data class ProcessInfo(
    val pid: Int,
    val cpuPercent: Double,
    val memoryPercent: Double,
    val command: String,
)

data class NetworkInterfaceInfo(
    val name: String,
    val rxBytes: Long,
    val txBytes: Long,
)

data class NetworkInfo(
    val interfaces: List<NetworkInterfaceInfo>,
    val listeningPorts: List<String>,
)

data class ServiceInfo(
    val failedUnits: List<String>,
    val containers: List<ContainerInfo>,
    val lastLogins: List<String>,
    val sshFailureCount: Int,
)

/** 一个 Docker 容器（`docker ps` 的一行）。 */
data class ContainerInfo(
    val name: String,
    val image: String,
    val status: String,
    val ports: String,
    val service: String,
) {
    /** `Up 14 hours (healthy)` / `Up 3 days` 都算运行中。 */
    val running: Boolean = status.startsWith("Up")

    val healthy: Boolean = status.contains("healthy", ignoreCase = true)
}

/** 0..100 的百分比；总量为 0 时返回 0，避免除零。 */
internal fun percentOf(part: Long, total: Long): Int =
    if (total <= 0) 0 else ((part.toDouble() / total) * 100).toInt().coerceIn(0, 100)
