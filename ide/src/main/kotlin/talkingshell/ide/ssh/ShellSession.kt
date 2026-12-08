package talkingshell.ide.ssh

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import talkingshell.core.model.Connection
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一路交互式 shell 会话：本地 shell 或系统 `ssh` 进程，外面都套一个 pty4j 的 PTY。
 *
 * 输入输出直接接到 JediTerm，交互行为和你平时在终端里敲命令完全一致：
 * 读写走的是同一套经过高度优化的原生实现，而不是 Java 侧的协议栈。
 *
 * 除了给人用，也提供 [execInTerminal]：把一条命令写进**同一个** shell 再取回输出。
 * Agent 的 `terminal_exec` 因此和用户手输共用一条会话，`cd` / 环境变量 / 临时文件都保持状态。
 *
 * ssh 认证交给系统 ssh：配好公钥/keychain 就是免密；纯密码时若连接里保存了密码，
 * 检测到 ssh 的 password 提示就自动写进 PTY，不必每次手输；没保存则留在终端里输入。
 */
internal class ShellSession(
    private val connection: Connection?,
    val name: String,
    private val password: String,
    private val local: Boolean = false,
) : AutoCloseable {

    private val log = Logger.getInstance(ShellSession::class.java)

    private var process: PtyProcess? = null
    private var reader: InputStreamReader? = null
    private var readerThread: Thread? = null
    private var lastColumns = DEFAULT_COLUMNS
    private var lastRows = DEFAULT_ROWS

    /** 键盘输入先入队，专用线程写本地 PTY，避免 EDT 被任何阻塞卡住。 */
    private val writeQueue = LinkedBlockingQueue<ByteArray>()

    private val closed = AtomicBoolean(false)

    /** 最近一次按键的时刻（纳秒），用于统计“按键 → 首个回显”的往返。 */
    @Volatile
    private var keySentAt = 0L

    /** 最近一次收到输出的时刻（毫秒），用于判断登录横幅 / 提示符是否已经画完。 */
    @Volatile
    private var lastOutputAt = 0L

    /** 自动应答状态：只在认证阶段盯 password 提示，且最多填两次，避免密码错误时无限重试。 */
    private val promptLock = Any()
    private val promptBuffer = StringBuilder()
    @Volatile
    private var authDeadline = 0L

    @Volatile
    private var passwordAttempts = 0

    /** 自动填密码的时刻：用来判断 ssh 是否已经给出后续输出（登录成功或再次要密码）。 */
    @Volatile
    private var authAnsweredAt = 0L

    /** 认证阶段的旁白（自动填密码等）：界面可以在对话里显示一行说明。 */
    @Volatile
    var authNotice: ((String) -> Unit)? = null

    /** 自动填密码后要显示在终端里的一行说明，避免从密码提示直接跳到登录横幅太突兀。 */
    private var pendingNotice: String? = null

    /** 命令执行期间的输出旁路：终端读线程把新数据同时投进这个缓冲。 */
    private val captureLock = Any()
    private var captureBuffer: StringBuilder? = null

    private val writer = Thread {
        try {
            while (!Thread.currentThread().isInterrupted) {
                val data = writeQueue.take()
                val stream = process?.outputStream ?: continue
                runCatching {
                    stream.write(data)
                    stream.flush()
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

        val command = buildCommand()
        val env = HashMap(System.getenv()).apply { put("TERM", "xterm-256color") }

        val started = PtyProcessBuilder(command)
            .setEnvironment(env)
            .setInitialColumns(DEFAULT_COLUMNS)
            .setInitialRows(DEFAULT_ROWS)
            .setRedirectErrorStream(true)
            .start()

        process = started
        reader = InputStreamReader(
            BufferedInputStream(started.inputStream, 64 * 1024),
            StandardCharsets.UTF_8,
        )
        if (password.isNotBlank()) {
            authDeadline = System.currentTimeMillis() + AUTH_WINDOW_MS
        }

        log.info("TalkingShell: shell pty ready in ${System.currentTimeMillis() - startedAt}ms, $name")
    }

    private fun buildCommand(): Array<String> = if (local) localCommand() else sshCommand()

    /** 本地 shell 同样用 PTY 起来，Agent 的命令与手输共用这一个 shell。 */
    private fun localCommand(): Array<String> {
        val shell = System.getenv("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/sh"
        return arrayOf(shell)
    }

    private fun sshCommand(): Array<String> {
        val target = connection ?: error("未指定目标连接")
        val command = mutableListOf<String>(sshExecutable(), "-tt")
        if (target.port != DEFAULT_PORT) {
            command += listOf("-p", target.port.toString())
        }
        // 首次连接自动接受新主机密钥；行为与之前的 JSch StrictHostKeyChecking=no 一致
        command += listOf("-o", "StrictHostKeyChecking=accept-new")

        val user = target.user.ifBlank { null }
        command += if (user == null) target.host else "$user@${target.host}"
        return command.toTypedArray()
    }

    private fun sshExecutable(): String =
        listOf("/usr/bin/ssh", "/bin/ssh").firstOrNull { File(it).canExecute() } ?: "ssh"

    /** 供 JediTerm 读取远端输出；阻塞直到有数据或 EOF。 */
    fun read(chars: CharArray, offset: Int, length: Int): Int {
        // 自动填密码的提示优先输出，让终端里能看到“发生了什么”
        pendingNotice?.let { notice ->
            val count = minOf(notice.length, length)
            notice.toCharArray().copyInto(chars, offset, 0, count)
            pendingNotice = if (count < notice.length) notice.substring(count) else null
            return count
        }

        val read = reader?.read(chars, offset, length) ?: -1
        if (read > 0) {
            lastOutputAt = System.currentTimeMillis()
            captureChars(chars, offset, read)
            if (authDeadline > System.currentTimeMillis()) {
                watchPasswordPrompt(chars, offset, read)
            }
            val sentAt = keySentAt
            if (sentAt != 0L) {
                keySentAt = 0L
                val latencyMs = (System.nanoTime() - sentAt) / 1_000_000
                if (latencyMs >= 30) {
                    log.info("TalkingShell: echo latency ${latencyMs}ms")
                }
            }
        }
        return read
    }

    private fun captureChars(chars: CharArray, offset: Int, length: Int) {
        synchronized(captureLock) { captureBuffer?.append(chars, offset, length) }
    }

    private fun captureText(text: String) {
        synchronized(captureLock) { captureBuffer?.append(text) }
    }

    /**
     * 没有终端渲染组件（聊天式标签页）时自己读 PTY。
     *
     * 交互式标签页靠 JediTerm 的读线程调 [read]；没有终端组件时没人读，
     * 采集缓冲永远是空的，命令就会一路超时。这里起一个后台线程把数据喂进同一套缓冲。
     */
    fun startReading() {
        if (readerThread != null) return
        readerThread = Thread {
            val buffer = CharArray(8192)
            while (!closed.get() && !Thread.currentThread().isInterrupted) {
                val read = runCatching { reader?.read(buffer, 0, buffer.size) ?: -1 }.getOrDefault(-1)
                if (read < 0) break
                if (read == 0) continue
                lastOutputAt = System.currentTimeMillis()
                captureText(String(buffer, 0, read))
                if (authDeadline > System.currentTimeMillis()) {
                    watchPasswordPrompt(buffer, 0, read)
                }
            }
        }.apply {
            isDaemon = true
            name = "Talkingshell-reader"
            start()
        }
    }

    /**
     * 终端当前是否停在密码提示上：此时写命令会被 ssh 当成密码，必须先等登录完成。
     *
     * 只有连接里保存了密码时才会跟踪密码提示（[watchPasswordPrompt]），
     * 公钥 / keychain 免密登录时这里始终为 false。
     */
    fun isAwaitingPassword(): Boolean =
        synchronized(promptLock) { looksLikePasswordPrompt(promptBuffer) } || awaitingAuthResult()

    /** 认证过程中是否自动填过密码：界面据此解释“为什么没弹密码框”。 */
    fun autoFilledPassword(): Boolean = passwordAttempts > 0

    /** 刚填完密码、ssh 还没吐出任何后续输出：此时仍算“认证中”，不能往里写命令。 */
    private fun awaitingAuthResult(): Boolean {
        val answeredAt = authAnsweredAt
        return answeredAt > 0L && lastOutputAt <= answeredAt
    }

    /**
     * 等会话可用：已连上、当前不在密码提示上、且输出安静了一小会儿。
     *
     * Agent 的第一条命令据此判断可以安全写入。不看固定的认证窗口：
     * 免密登录时 ssh 很快就能用，不该为了可能出现的密码提示白等十几秒。
     */
    fun awaitReady(timeoutMillis: Long = READY_TIMEOUT_MS): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            val idle = System.currentTimeMillis() - lastOutputAt
            if (isConnected() && lastOutputAt > 0 && !isAwaitingPassword() && idle >= READY_IDLE_MS) {
                return true
            }
            Thread.sleep(POLL_MS)
        }
        return false
    }

    /**
     * 在当前 shell 里执行一条命令，取回输出；[onDelta] 非空时边执行边把新输出推给界面。
     *
     * 命令包一层哨兵：`printf '\n__tsb_<nonce>__\n'; <cmd>; printf '\n__tse_<nonce>__<exit>\n'`。
     * 哨兵用 printf 的 `%s` 现拼，回显里只有 `%s` 不会出现真实哨兵串，据此定位输出区间而不被回显干扰。
     *
     * - [timeoutMillis] <= 0 表示不限时（给 `tail -f` 这类持续输出的命令用），靠 [isStopped] 收尾；
     * - [onDelta] 只推**完整行**，半行留到下一个换行再发，避免把 ANSI 序列或多字节字符截断。
     *
     * 调用方在后台线程；返回带 `exit=<code>` 前缀的清洗后文本（ANSI 转义与 `\r` 已去掉）。
     */
    fun execInTerminal(
        command: String,
        timeoutMillis: Long,
        onDelta: ((String) -> Unit)? = null,
        isStopped: () -> Boolean = { false },
    ): String {
        if (!isConnected()) return "ERROR: 终端会话已断开"

        val nonce = java.lang.Long.toHexString(System.nanoTime() and 0xFFFFFFFL)
        val begin = "__tsb_${nonce}__"
        val endPrefix = "__tse_${nonce}__"
        val buffer = StringBuilder()
        synchronized(captureLock) { captureBuffer = buffer }

        // 已经推给界面的原始字符数：增量只从这里往后取，避免重复发
        var emittedRaw = 0

        fun pushCompleteLines(region: String, flushTail: Boolean) {
            if (onDelta == null) return
            val boundary = if (flushTail) {
                region.length
            } else {
                region.lastIndexOf('\n').let { if (it < 0) 0 else it + 1 }
            }
            if (boundary <= emittedRaw) return
            // 原样下发：VT 解析需要保留 \r（进度条回到行首重绘），
            // 界面渲染负责把控制序列转成样式，模型那一侧仍用清洗后的完整文本
            val fresh = region.substring(emittedRaw, boundary)
            emittedRaw = boundary
            if (fresh.isNotEmpty()) onDelta(fresh)
        }

        try {
            // 命令原样写进这个 PTY：stdin 默认就是真实终端，
            // 所以 `stty` / `tput` 拿到的是真尺寸，脚本读输入、`sudo` 要密码都和手输一致。
            val body = command.trim().removeSuffix(";").trim()
            // 只有会接管键盘的程序（分页器/编辑器）才切到 /dev/null：它们读到 EOF 立刻退出，
            // 不会把 shell 占住直到超时、也不至于让后续命令全被它们吃掉。
            val redirect = if (hijacksKeyboard(body)) " </dev/null" else ""
            write(
                "printf '\\n__tsb_%s__\\n' $nonce; { $body ; }$redirect; " +
                    "printf '\\n__tse_%s__%s\\n' $nonce \$?\n"
            )

            val deadline = if (timeoutMillis > 0) System.currentTimeMillis() + timeoutMillis else Long.MAX_VALUE
            while (true) {
                val text = synchronized(captureLock) { buffer.toString() }
                val endIndex = text.indexOf(endPrefix)
                val beginIndex = text.indexOf(begin)
                val bodyStart = if (beginIndex < 0) {
                    -1
                } else {
                    val newline = text.indexOf('\n', beginIndex + begin.length)
                    if (newline < 0) -1 else newline + 1
                }
                val regionEnd = if (endIndex >= 0) endIndex else text.length
                val region = if (bodyStart >= 0) text.substring(bodyStart, regionEnd) else ""

                if (bodyStart >= 0) {
                    pushCompleteLines(region, flushTail = endIndex >= 0)
                }

                if (endIndex >= 0) {
                    val exit = text.substring(endIndex + endPrefix.length)
                        .takeWhile { it.isDigit() }
                        .ifBlank { "?" }
                    val output = sanitize(region)
                    return "exit=$exit\n${output.ifBlank { "(no output)" }}"
                }
                if (isStopped()) {
                    val partial = sanitize(region)
                    return "${partial.ifBlank { "(no output)" }}\n\n（已停止）"
                }
                if (System.currentTimeMillis() > deadline) {
                    // 超时补一个 Ctrl-C：不打断的话前台命令会一直占着 shell，用户也输不进去
                    write("\u0003")
                    val partial = sanitize(region).takeLast(TIMEOUT_TAIL_CHARS)
                    return "TIMEOUT: 命令超过 ${timeoutMillis / 1000}s 未结束\n" +
                        partial.ifBlank { "(no output)" }
                }
                Thread.sleep(if (onDelta != null) STREAM_POLL_MS else POLL_MS)
            }
        } finally {
            synchronized(captureLock) { captureBuffer = null }
        }
    }

    /** 主动打断当前前台命令（相当于在终端里按 Ctrl-C）。 */
    fun interruptCurrent() {
        write("\u0003")
    }



    /** 命令里是否含会接管键盘、需要独占 TTY 的程序（分页器、全屏编辑器、监视器）。 */
    private fun hijacksKeyboard(command: String): Boolean =
        command.split(Regex("""[;&|\n]"""))
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.split(Regex("""\s+"""), limit = 2).first().substringAfterLast('/').lowercase() }
            .any { it in KEYBOARD_PROGRAMS }

    /** 交互终端的输出带颜色与 `\r`，喂给模型前先清成纯文本。 */
    private fun sanitize(raw: String): String =
        raw.replace("\r\n", "\n")
            .replace("\r", "")
            .replace(escapeSequence, "")
            .trim('\n')

    /**
     * 盯 ssh 的密码提示（`user@host's password:` / `Password for ...:` 等）。
     * 只在认证窗口内、最多 [MAX_PASSWORD_ATTEMPTS] 次自动填入保存的密码。
     * 密码错误时 ssh 会再提示一次，第二次仍失败就停下让用户自己处理，避免触发账号锁定。
     */
    private fun watchPasswordPrompt(chars: CharArray, offset: Int, read: Int) {
        // 与 isAwaitingPassword() 共用同一把锁：命令线程会读这个缓冲判断能否开始执行
        synchronized(promptLock) {
            for (i in offset until offset + read) {
                val c = chars[i]
                if (c == '\n' || c == '\r') {
                    promptBuffer.setLength(0)
                    continue
                }
                if (promptBuffer.length >= 256) {
                    promptBuffer.delete(0, promptBuffer.length - 128)
                }
                promptBuffer.append(c)

                if (passwordAttempts >= MAX_PASSWORD_ATTEMPTS) {
                    authDeadline = 0L
                    return
                }
                if (looksLikePasswordPrompt(promptBuffer)) {
                    promptBuffer.setLength(0)
                    passwordAttempts++
                    authAnsweredAt = System.currentTimeMillis()
                    write(password + "\n")
                    // 自动填的不是真按键，别让它污染 echo latency 统计
                    keySentAt = 0L
                    // 终端里的密码提示本身不换行，前面加个回车另起一行再显示说明
                    pendingNotice = "\r\n\u001B[38;5;244m  // 已自动填充密码\u001B[0m\r\n"
                    log.info("TalkingShell: auto-filled ssh password, $name")
                    authNotice?.invoke("已自动填充密码，等待登录完成…")
                }
            }
        }
    }

    private fun looksLikePasswordPrompt(buffer: CharSequence): Boolean {
        val text = buffer.toString()
        return text.contains("password:", ignoreCase = true) ||
            text.contains("password for", ignoreCase = true) ||
            text.contains("口令:", ignoreCase = true)
    }

    fun write(text: String) {
        write(text.toByteArray(StandardCharsets.UTF_8))
    }

    /** 只入队，不阻塞调用方（通常是 EDT）。 */
    fun write(bytes: ByteArray) {
        if (closed.get() || process == null) return
        if (bytes.any { it == 0x0d.toByte() || it in 0x20..0x7e }) {
            keySentAt = System.nanoTime()
        }
        writeQueue.offer(bytes)
    }

    fun resize(columns: Int, rows: Int) {
        // 布局抖动时 JediTerm 会反复回调；尺寸没变就不发窗口变更，省一次往返
        if (columns == lastColumns && rows == lastRows) return
        lastColumns = columns
        lastRows = rows
        runCatching { process?.setWinSize(WinSize(columns, rows)) }
    }

    fun resizeFromPixels(width: Int, height: Int) {
        resize((width / CELL_W).coerceAtLeast(20), (height / CELL_H).coerceAtLeast(5))
    }

    fun isConnected(): Boolean = process?.isAlive == true

    fun waitFor(): Int = runCatching { process?.waitFor() }.getOrNull() ?: -1

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        writeQueue.clear()
        writer.interrupt()

        // 先销毁进程：PTY 关闭后 JediTerm 后台读线程阻塞的 read() 才会立刻拿到 EOF 退出。
        // 不能先 reader.close()：InputStreamReader 的 read()/close() 共用一把锁，
        // 在 EDT 上 close 会和仍阻塞的读线程抢锁，直接把关闭标签页卡死。
        val active = process
        runCatching { active?.destroy() }
        readerThread?.let { runCatching { it.interrupt() } }
        readerThread = null

        // reader 是最后才关的收尾动作，放到后台线程，彻底不占 EDT。
        val toClose = reader
        ApplicationManager.getApplication().executeOnPooledThread {
            runCatching { toClose?.close() }
        }
        reader = null
        process = null
        log.info("TalkingShell: shell pty closed, $name")
    }

    private companion object {
        const val AUTH_WINDOW_MS = 30_000L
        const val MAX_PASSWORD_ATTEMPTS = 2
        const val DEFAULT_PORT = 22
        const val DEFAULT_COLUMNS = 120
        const val DEFAULT_ROWS = 32
        const val CELL_W = 8
        const val CELL_H = 16

        /** 判定“登录完成、提示符已画完”的静默时长。 */
        const val READY_IDLE_MS = 400L
        const val READY_TIMEOUT_MS = 20_000L

        /** 命令执行的轮询间隔与超时残留输出长度。 */
        const val POLL_MS = 20L
        const val TIMEOUT_TAIL_CHARS = 1000

        /** 流式输出的轮询间隔：比采集稍慢，避免每帧都重组列表。 */
        const val STREAM_POLL_MS = 80L

        /** 会接管键盘的程序：给它们接 /dev/null，避免占住 shell 或吃掉后续命令。 */
        val KEYBOARD_PROGRAMS = setOf("less", "more", "most", "man", "top", "htop", "vim", "vi", "nvim", "nano", "watch")

        /** CSI（颜色/光标）、OSC（标题）、字符集与单字符转义。 */
        val escapeSequence = Regex(
            """\u001B\][^\u0007]*\u0007|\u001B\[[0-9;?]*[ -/]*[@-~]|\u001B[()#][A-Za-z0-9]|\u001B[=>]"""
        )
    }
}
