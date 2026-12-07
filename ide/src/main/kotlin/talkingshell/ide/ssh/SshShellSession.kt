package talkingshell.ide.ssh

import com.intellij.openapi.diagnostic.Logger
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.Session
import talkingshell.core.model.Connection
import java.io.BufferedInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue

/**
 * 一路交互式 SSH shell 会话（PTY 模式）。
 *
 * 连接来自 [SshSessionPool]：同一主机只握手一次，多个标签页共享同一条 SSH 连接。
 * 键盘输入不直接在调用线程（EDT）里写 JSch 流，而是进队列由专用写线程发送，
 * 这样网络抖动时不会把编辑器卡住。
 */
internal class SshShellSession(
    private val connection: Connection,
    val name: String,
    private val password: String,
) : AutoCloseable {

    private val log = Logger.getInstance(SshShellSession::class.java)

    private var channel: ChannelShell? = null
    private var reader: InputStreamReader? = null
    private var lastColumns = 0
    private var lastRows = 0

    /** 队列里带进入时刻，用于区分“发送慢”还是“网络慢”。 */
    private val writeQueue = LinkedBlockingQueue<Pair<ByteArray, Long>>()

    @Volatile
    private var closed = false

    /** 最近一次按键的时刻（纳秒），用于统计“按键 → 首个回显”的往返。 */
    @Volatile
    private var keySentAt = 0L

    private val writer = Thread {
        try {
            while (!Thread.currentThread().isInterrupted) {
                val (data, enqueuedAt) = writeQueue.take()
                val stream = channel?.outputStream ?: continue
                runCatching {
                    stream.write(data)
                    stream.flush()
                    // 入队到真正写完的耗时；远小于 echo latency 说明慢在网络，反之说明写阻塞
                    val sendMs = (System.nanoTime() - enqueuedAt) / 1_000_000
                    if (sendMs >= 20) {
                        log.info("TalkingShell: send latency ${sendMs}ms")
                    }
                }
            }
        } catch (_: InterruptedException) {
            // 关闭时被中断，正常退出
        }
    }.apply {
        isDaemon = true
        start()
    }

    fun connect() {
        val startedAt = System.currentTimeMillis()
        var attempts = 0

        while (true) {
            val session: Session = SshSessionPool.acquire(connection, password)
            try {
                val newChannel = session.openChannel("shell") as ChannelShell
                newChannel.setPtyType("xterm-256color")
                lastColumns = DEFAULT_COLUMNS
                lastRows = DEFAULT_ROWS
                newChannel.setPtySize(DEFAULT_COLUMNS, DEFAULT_ROWS, DEFAULT_COLUMNS * CELL_W, DEFAULT_ROWS * CELL_H)

                // JSch 官方顺序：先拿流，再 connect；外层加缓冲，减少底层读取次数
                val input = BufferedInputStream(newChannel.inputStream, 64 * 1024)
                reader = InputStreamReader(input, StandardCharsets.UTF_8)
                newChannel.connect(TIMEOUT_MS)
                channel = newChannel

                log.info("TalkingShell: shell ready in ${System.currentTimeMillis() - startedAt}ms, $name")
                return
            } catch (ex: Exception) {
                SshSessionPool.release(connection)
                if (++attempts >= 2) throw ex
                log.info("TalkingShell: shell open failed, retrying once, $name", ex)
            }
        }
    }

    /** 供 JediTerm 读取远端输出；阻塞直到有数据或 EOF。 */
    fun read(chars: CharArray, offset: Int, length: Int): Int {
        val read = reader?.read(chars, offset, length) ?: -1
        if (read > 0) {
            val sentAt = keySentAt
            if (sentAt != 0L) {
                keySentAt = 0L
                val latencyMs = (System.nanoTime() - sentAt) / 1_000_000
                // 只报告能感知到的那部分，避免每次按键都刷日志
                if (latencyMs >= 30) {
                    log.info("TalkingShell: echo latency ${latencyMs}ms")
                }
            }
        }
        return read
    }

    fun write(text: String) {
        write(text.toByteArray(StandardCharsets.UTF_8))
    }

    /** 只入队，不阻塞调用方（通常是 EDT）。 */
    fun write(bytes: ByteArray) {
        if (closed || channel == null) return
        // 记录按键时刻，用来量“按键 → 首个回显”的往返耗时
        if (bytes.any { it == 0x0d.toByte() || it in 0x20..0x7e }) {
            keySentAt = System.nanoTime()
        }
        writeQueue.offer(bytes to System.nanoTime())
    }

    fun resize(columns: Int, rows: Int) {
        // 布局抖动时 JediTerm 会反复回调；尺寸没变就不发窗口变更包，省一次 SSH 往返
        if (columns == lastColumns && rows == lastRows) return
        lastColumns = columns
        lastRows = rows
        runCatching {
            channel?.setPtySize(columns, rows, columns * CELL_W, rows * CELL_H)
        }
    }

    fun resizeFromPixels(width: Int, height: Int) {
        resize((width / CELL_W).coerceAtLeast(20), (height / CELL_H).coerceAtLeast(5))
    }

    fun isConnected(): Boolean = channel?.isConnected == true

    fun waitFor(): Int {
        val active = channel ?: return -1
        val deadline = System.currentTimeMillis() + 5_000
        while (!active.isClosed && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        return runCatching { active.exitStatus }.getOrDefault(-1)
    }

    override fun close() {
        closed = true
        writeQueue.clear()
        writer.interrupt()

        runCatching { reader?.close() }
        runCatching { channel?.disconnect() }
        reader = null
        channel = null

        // 连接本身回池，留给同一主机的下一个标签页复用
        SshSessionPool.release(connection)
        log.info("TalkingShell: shell closed, $name")
    }

    private companion object {
        const val TIMEOUT_MS = 12_000
        const val DEFAULT_COLUMNS = 120
        const val DEFAULT_ROWS = 32
        const val CELL_W = 8
        const val CELL_H = 16
    }
}
