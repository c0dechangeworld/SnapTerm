package talkingshell.core.telemetry

/**
 * 遥测数据源：一次 [sample] 返回一帧系统快照。
 *
 * ide 层提供基于 SSH 的实现；测试或离线场景可以给假实现。
 */
fun interface TelemetrySource {
    fun sample(): SystemSnapshot
}
