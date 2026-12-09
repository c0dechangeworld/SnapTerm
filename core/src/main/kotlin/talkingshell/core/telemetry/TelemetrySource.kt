package talkingshell.core.telemetry

/**
 * 遥测数据源：一次 [sample] 返回一帧系统快照。
 *
 * ide 层提供 SSH 与本机两种实现；测试或离线场景可以给假实现。
 * 默认 [close] 为空操作，只有持有连接/进程的实现才需要覆写。
 */
fun interface TelemetrySource : AutoCloseable {
    fun sample(): SystemSnapshot

    override fun close() = Unit
}
