package talkingshell.ide.ssh

import com.intellij.openapi.diagnostic.Logger
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.channel.ClientChannelEvent
import org.apache.sshd.client.session.ClientSession
import talkingshell.core.model.Connection
import java.io.IOException
import java.io.OutputStream
import java.time.Duration
import java.util.EnumSet

/**
 * 复用的 SSH 会话：连接/认证只做一次，后续多条命令共用同一条连接。
 *
 * 适用于轮询采集（运维面板）；一次性命令仍可用 [SshExecutor]。
 * 会话可能被服务端断开，所以 [exec] 失败时会自动重连一次再试。
 */
internal class SshSession(
    private val connection: Connection,
    private val password: String,
) : AutoCloseable {

    private val lock = Any()
    private val log = Logger.getInstance(SshSession::class.java)

    private var client: SshClient? = null
    private var session: ClientSession? = null

    /** 在复用的会话上执行一条命令；返回远端退出码。 */
    fun exec(command: String, sink: (String) -> Unit): Int = synchronized(lock) {
        try {
            doExec(command, sink)
        } catch (first: Exception) {
            // 会话失效（服务端超时/网络抖动）：丢弃旧连接，重连一次
            log.info("TalkingShell: ssh session dropped, reconnecting ${connection.endpoint}", first)
            closeSession()
            doExec(command, sink)
        }
    }

    private fun doExec(command: String, sink: (String) -> Unit): Int {
        val activeSession = ensureSession()
        val channel = activeSession.createExecChannel(command)
        channel.setOut(SinkOutputStream(sink))
        channel.setErr(SinkOutputStream(sink))

        try {
            channel.open().verify(TIMEOUT)
            val events = channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), TIMEOUT.toMillis())
            if (ClientChannelEvent.CLOSED !in events) {
                // 有限超时：命令挂起时不能无限持有 lock，否则 close() 会死锁
                throw IOException("ssh command timed out: $command")
            }
            return channel.exitStatus ?: -1
        } finally {
            runCatching { channel.close(true) }
        }
    }

    private fun ensureSession(): ClientSession {
        session?.let { return it }

        val newClient = SshClientFactory.createClient()
        newClient.start()
        client = newClient

        val user = connection.user.ifBlank { "root" }
        val newSession = newClient
            .connect(user, connection.host, connection.port)
            .verify(TIMEOUT)
            .session

        if (password.isNotBlank()) newSession.addPasswordIdentity(password)
        newSession.auth().verify(TIMEOUT)

        session = newSession
        return newSession
    }

    override fun close() = synchronized(lock) { closeSession() }

    private fun closeSession() {
        runCatching { session?.close() }
        runCatching { client?.stop() }
        session = null
        client = null
    }

    private class SinkOutputStream(private val sink: (String) -> Unit) : OutputStream() {

        /** 未凑成完整 UTF-8 字符的字节；跨 write 调用保留，避免多字节字符被拆开解码。 */
        private var pending = ByteArray(0)

        override fun write(b: Int) {
            append(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            append(b, off, len)
        }

        /** 两种 write 都走这里，保证累积缓冲与整块写入的顺序一致。 */
        private fun append(bytes: ByteArray, off: Int, len: Int) {
            val merged = ByteArray(pending.size + len)
            System.arraycopy(pending, 0, merged, 0, pending.size)
            System.arraycopy(bytes, off, merged, pending.size, len)

            // 找出前缀中完整 UTF-8 字符的边界；不足一个字符的尾巴留到下次
            var complete = 0
            while (complete < merged.size) {
                val first = merged[complete].toInt() and 0xFF
                val charLen = when {
                    first < 0x80 -> 1
                    first in 0xC2..0xDF -> 2
                    first in 0xE0..0xEF -> 3
                    first in 0xF0..0xF4 -> 4
                    else -> 1 // 非法前导字节：按 1 字节推进，避免卡住后续输出
                }
                if (complete + charLen > merged.size) break
                complete += charLen
            }

            if (complete > 0) {
                sink(String(merged, 0, complete, Charsets.UTF_8))
                pending = merged.copyOfRange(complete, merged.size)
            } else {
                pending = merged
            }
        }
    }

    private companion object {
        private const val TIMEOUT_SECONDS = 20L
        private val TIMEOUT: Duration = Duration.ofSeconds(TIMEOUT_SECONDS)
    }
}
