package talkingshell.ide.ssh

import com.intellij.openapi.diagnostic.Logger
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.channel.ClientChannelEvent
import org.apache.sshd.client.session.ClientSession
import talkingshell.core.model.Connection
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
            channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), Long.MAX_VALUE)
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

        override fun write(b: Int) {
            sink(String(byteArrayOf(b.toByte()), Charsets.UTF_8))
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            sink(String(b, off, len, Charsets.UTF_8))
        }
    }

    private companion object {
        private const val TIMEOUT_SECONDS = 20L
        private val TIMEOUT: Duration = Duration.ofSeconds(TIMEOUT_SECONDS)
    }
}
