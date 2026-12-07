package talkingshell.ide.ssh

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import talkingshell.core.model.Connection
import java.util.concurrent.ConcurrentHashMap

/**
 * 复用的 SSH 连接池。
 *
 * 一条 SSH `Session` 可以开多个 `shell` 通道，所以同一台主机的第二个标签页
 * 不必重新握手：直接复用已认证的连接开新通道（几十毫秒）。
 *
 * 空闲超过 [IDLE_TIMEOUT_MS] 且没有活跃通道的连接会被回收；断连的会在下次取用时重建。
 */
internal object SshSessionPool {

    private const val TIMEOUT_MS = 12_000
    private const val IDLE_TIMEOUT_MS = 5 * 60 * 1000L

    private val LOG = Logger.getInstance(SshSessionPool::class.java)

    private class Entry(val session: Session) {
        var lastUsedAt: Long = System.currentTimeMillis()
        var activeChannels: Int = 0
    }

    private val entries = ConcurrentHashMap<String, Entry>()

    /** 取一条可用连接（复用或新建），调用方用完后必须 [release]。 */
    fun acquire(connection: Connection, password: String): Session {
        ensureShutdownHook()
        sweep()

        val key = keyOf(connection)
        entries[key]?.let { entry ->
            if (entry.session.isConnected) {
                entry.lastUsedAt = System.currentTimeMillis()
                entry.activeChannels++
                return entry.session
            }
            // 服务端断开/网络抖动：丢掉旧连接，下面重建
            entries.remove(key)
            runCatching { entry.session.disconnect() }
        }

        val session = connect(connection, password)
        entries[key] = Entry(session).also { it.activeChannels = 1 }
        return session
    }

    /** 通道关闭时调用：连接回池，留待下一标签页复用。 */
    fun release(connection: Connection) {
        entries[keyOf(connection)]?.let { entry ->
            entry.activeChannels = (entry.activeChannels - 1).coerceAtLeast(0)
            entry.lastUsedAt = System.currentTimeMillis()
        }
    }

    fun closeAll() {
        entries.values.forEach { runCatching { it.session.disconnect() } }
        entries.clear()
    }

    private fun connect(connection: Connection, password: String): Session {
        val user = connection.user.ifBlank { "root" }
        val session = JSch().getSession(user, connection.host, connection.port)

        if (password.isNotBlank()) {
            session.setPassword(password)
            // 有密码时只走密码认证：默认会先逐个探测本地公钥，全部失败后才用密码
            session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        }
        // 首次连接不做 known_hosts 校验（后续可接入指纹确认）
        session.setConfig("StrictHostKeyChecking", "no")
        session.connect(TIMEOUT_MS)

        enableTcpNoDelay(session)
        LOG.info("TalkingShell: ssh session opened, ${connection.endpoint}")
        return session
    }

    /**
     * 关掉 Nagle：交互式终端每次按键只发一两个字节，
     * 开启 Nagle 时这些小包会被合并，回显延迟直接多出 40~200ms。
     *
     * JSch 没有公开这个开关，只能反射它内部的 socket 字段。
     */
    private fun enableTcpNoDelay(session: Session) {
        runCatching {
            val field = session.javaClass.getDeclaredField("socket").apply { isAccessible = true }
            val socket = field.get(session) as? java.net.Socket ?: return@runCatching
            if (!socket.tcpNoDelay) socket.tcpNoDelay = true
            LOG.info("TalkingShell: tcp no-delay enabled")
        }.onFailure { LOG.info("TalkingShell: cannot enable tcp no-delay", it) }
    }

    /** 回收空闲且无活跃通道的连接；只在取用时顺带执行，不需要后台定时器。 */
    private fun sweep() {
        val now = System.currentTimeMillis()
        entries.entries.removeIf { (_, entry) ->
            val idle = entry.activeChannels <= 0 && now - entry.lastUsedAt > IDLE_TIMEOUT_MS
            if (idle) {
                runCatching { entry.session.disconnect() }
                LOG.info("TalkingShell: ssh session idle, closed")
            }
            idle
        }
    }

    /** IDE 退出时统一断开；首次取用时注册，避免在类初始化阶段访问服务。 */
    @Volatile
    private var shutdownHookRegistered = false

    private fun ensureShutdownHook() {
        if (shutdownHookRegistered) return
        shutdownHookRegistered = true
        runCatching {
            Disposer.register(ApplicationManager.getApplication()) { closeAll() }
        }
    }

    private fun keyOf(connection: Connection): String =
        "${connection.user.ifBlank { "root" }}@${connection.host}:${connection.port}"
}
