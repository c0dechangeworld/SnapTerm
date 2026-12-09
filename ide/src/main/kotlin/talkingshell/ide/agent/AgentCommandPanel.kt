package talkingshell.ide.agent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.agent.AgentStep
import talkingshell.core.agent.AgentStepKind
import talkingshell.core.agent.LlmUsage
import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol
import talkingshell.core.model.ModelProfile
import talkingshell.core.vt.VtAttr
import talkingshell.core.vt.VtLine
import talkingshell.core.vt.VtScreen
import talkingshell.ide.ssh.ShellSession
import talkingshell.ide.ui.ActionText
import talkingshell.ide.ui.SectionLabel
import talkingshell.ide.ui.ansiAnnotated
import talkingshell.ide.ui.Style
import talkingshell.ide.ui.TerminalRule
import talkingshell.ide.ui.currentStyle
import talkingshell.ide.ui.terminalBackdrop
import talkingshell.ide.ui.terminalStyle
import talkingshell.ide.ui.toAwt
import java.awt.BorderLayout
import java.awt.Font
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/** 往已打开的会话里投递问题的结果；[Busy] / [Closed] 由调用方提示用户。 */
internal enum class AgentAskResult { Accepted, Busy, Closed }

/**
 * 编辑区里的一条命令及其输出。
 *
 * [fromModel] 只记录来源，不再影响命令行的位置；模型命令与手输命令共用同一
 * `$` 提示符列。[output] 为 null 表示还在执行。[version] 每次追加输出都自增：
 * 屏幕模型不是 Compose 状态，靠它触发重组并让渲染侧重新取快照。
 */
private data class CommandLine(
    val id: Long,
    val text: String,
    val fromModel: Boolean,
    val output: String? = null,
    val version: Int = 0,
)

/**
 * Agent 标签页：只列命令与命令输出。
 *
 * 中间是一条命令清单（模型下发的 + 用户手输的按时间排列），列表末尾 `$` 输入框只用于
 * 用户手输命令；模型下发的命令只出现在清单里，不会预填到输入框造成重复。
 * 清单里的命令也共用同一 `$` 起始列。顶部/底部保留目标、端点与运行状态。
 *
 * 一个目标只对应一个面板：后续提问复用同一条 shell、同一个标签页，
 * `cd` / 导出的变量 / 写过的临时文件都还在。
 */
@OptIn(ExperimentalJewelApi::class)
internal class AgentCommandPanel(
    private val project: Project,
    private val target: String,
    private var connection: Connection?,
    private var password: String,
) : JPanel(BorderLayout()) {

    /** 承载本面板的虚拟文件；复用标签页时由 opener 再次打开（等于激活）。 */
    val file: AgentCommandFile = AgentCommandFile(nameFor(target), target, this)

    private val style: Style = currentStyle()
    private val status = JLabel()

    /** 标题副行：登录完成后会从「复用同一会话」变成「已登录（密码自动填充）」之类的说明。 */
    private val subtitleLabel = JLabel()
    private val sessionParent = Disposer.newDisposable("TalkingShell agent commands")

    /** 命令清单：模型下发的与人手输的按时间排列。 */
    private val commands = mutableStateListOf<CommandLine>()

    /** 是否有一轮推理或一条手输命令在跑；输入框据此禁用。 */
    private val busyState = mutableStateOf(false)

    /** 手输命令还在跑时的「停止」入口（发 Ctrl-C）；null 表示没有可停止的命令。 */
    private val stopHandler = mutableStateOf<(() -> Unit)?>(null)

    /** 每条命令一个 VT 屏幕：输出按终端语义落格（光标、擦除、滚动、颜色），渲染只读快照。 */
    private val screens = mutableMapOf<Long, VtScreen>()

    /** 命令 id 自增：屏幕模型用 id 关联，列表里不靠下标。 */
    private var seq = 0L

    private fun nextId(): Long = ++seq

    /**
     * 远端路径补全：在目标机上跑一次 `compgen -f` 取候选。
     *
     * 只在空闲时发起（`busy` 期间采集缓冲被占用，插一条查询会跟正在跑的命令抢区间），
     * 命令本身也用哨兵包一层、带 3 秒超时；结果回主线程再交给输入气泡。
     */
    private fun requestPathCompletion(prefix: String, onResult: (List<String>) -> Unit) {
        val opened = shell ?: return
        if (busyState.value || closed) return

        ApplicationManager.getApplication().executeOnPooledThread {
            val quoted = prefix.replace("'", "'\\''")
            val output = opened.execInTerminal(
                command = "compgen -f -- '$quoted' | head -40",
                timeoutMillis = PATH_COMPLETION_TIMEOUT_MS,
            )
            val candidates = output.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("exit=") }
                .filter { !it.startsWith("TIMEOUT") && !it.startsWith("ERROR") }
                .distinct()
                .toList()
            post { if (!closed) onResult(candidates) }
        }
    }

    private var pane: JComponent? = null
    private var shell: ShellSession? = null
    private var scheduled: AgentRunRequest? = null

    @Volatile
    private var closed = false

    /** 连接流程是否已经结束（成功或失败）：用来区分“还在连”与“连过又断了”。 */
    @Volatile
    private var connectFinished = false

    /** 连接代次：凭据刷新会发起新连接，旧连接的迟到回调必须丢弃。 */
    @Volatile
    private var connectGeneration = 0

    init {
        background = style.background.toAwt()
        add(buildHeader(), BorderLayout.NORTH)
        add(buildList(), BorderLayout.CENTER)
        add(buildFooter(), BorderLayout.SOUTH)
        connect()
    }

    /** 取焦点组件（命令清单面板），便于平台在打开标签页时聚焦。 */
    fun focusComponent(): JComponent? = pane

    /**
     * 在这个会话上跑一轮 Agent；[question] 为空时只准备会话，不调模型。
     *
     * 正在跑上一轮时返回 [Busy]，不排队也不打断——由调用方提示用户稍等。
     */
    fun ask(profile: ModelProfile, question: String): AgentAskResult {
        if (closed) return AgentAskResult.Closed

        val opened = shell
        // 连上过又断了（比如在终端里 exit）：让用户关标签页重开，别把问题默默丢掉
        if (connectFinished && (opened == null || !opened.isConnected())) return AgentAskResult.Closed

        val request = buildRequest(profile, question)
        if (request.question.isBlank()) {
            if (opened != null) setStatus("ready · 可手输命令")
            return AgentAskResult.Accepted
        }
        if (busyState.value || scheduled != null) return AgentAskResult.Busy

        if (opened == null || !opened.isConnected()) {
            scheduled = request
            setStatus("connecting · ${endpoint()}")
            return AgentAskResult.Accepted
        }
        startRun(opened, request)
        return AgentAskResult.Accepted
    }

    /**
     * 复用面板时同步最新凭据（工具窗口 RUN 时可能刚补录过密码）。
     *
     * 已经登录的会话不受影响；还没连上 / 连接失败的会用新凭据重连一次。
     */
    fun refreshCredentials(connection: Connection?, password: String) {
        if (connection == this.connection && password == this.password) return
        this.connection = connection
        this.password = password
        if (shell?.isConnected() == true || closed) return

        shell?.close()
        shell = null
        connectFinished = false
        setStatus("reconnecting · ${endpoint()}")
        connect()
    }

    fun dispose() {
        // 先撤掉正在跑的推理，再关会话：否则工具线程还会往已经关掉的 PTY 里写
        closed = true
        setBusy(false)
        scheduled = null
        shell?.close()
        shell = null
        screens.clear()
        pane?.let { disposeCompose(it) }
        pane = null
        runCatching { Disposer.dispose(sessionParent) }
    }

    private fun buildRequest(profile: ModelProfile, question: String): AgentRunRequest = AgentRunRequest(
        // 每次提问一个新 runId：右侧控制台据此清空并显示这一轮的轨迹
        runId = System.nanoTime(),
        target = target,
        connection = connection,
        profile = profile,
        question = question.trim(),
        password = password,
    )

    private fun connect() {
        // 凭据先取快照：connection / password 是可变的，后台线程直接读会读到中途改过的值
        val activeConnection = connection
        val activePassword = password
        val generation = ++connectGeneration

        ApplicationManager.getApplication().executeOnPooledThread {
            val connected = runCatching {
                ShellSession(
                    connection = activeConnection,
                    name = target.ifBlank { "local" },
                    password = activePassword,
                    local = activeConnection == null ||
                        activeConnection.protocol == ConnectionProtocol.LOCAL,
                ).also { it.connect() }
            }

            ApplicationManager.getApplication().invokeLater {
                connected.fold(
                    onSuccess = { opened ->
                        if (closed || generation != connectGeneration) {
                            // 面板已关或凭据已刷新：旧会话直接丢弃，不能覆盖新连接
                            opened.close()
                            return@fold
                        }
                        shell = opened
                        // 没有终端组件，自己把 PTY 读起来，命令采集才有数据
                        opened.startReading()
                        opened.authNotice = { text -> post { setStatus(text) } }
                        connectFinished = true
                        setStatus("waiting login · ${endpoint()}")
                        watchLogin(opened)

                        val pending = scheduled
                        scheduled = null
                        if (pending != null) startRun(opened, pending)
                    },
                    onFailure = { error ->
                        if (closed || generation != connectGeneration) return@fold
                        LOG.info("TalkingShell: agent shell connect failed", error)
                        connectFinished = true
                        // 连不上就不要把问题留在 scheduled 里等下次意外重连时执行
                        scheduled = null
                        setStatus("failed · ${error.message ?: error.javaClass.simpleName}")
                    }
                )
            }
        }
    }

    /**
     * 后台确认登录状态，并把结果写进标题副行与状态栏。
     *
     * 没有终端可视化的标签页里，登录是静默发生的（密码从凭据库自动填进 ssh 提示），
     * 不显式说明的话用户会以为“没登录、也没让输密码”。
     */
    private fun watchLogin(opened: ShellSession) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val ready = opened.awaitReady()
            if (closed) return@executeOnPooledThread
            val autoFilled = opened.autoFilledPassword()
            val awaiting = !ready && opened.isAwaitingPassword()

            post {
                if (closed) return@post
                subtitleLabel.text = when {
                    ready && autoFilled -> "agent · ${endpoint()} · ${loginWord()}（密码自动填充）"
                    ready -> "agent · ${endpoint()} · ${loginWord()}"
                    awaiting -> "agent · ${endpoint()} · 等待登录"
                    else -> "agent · ${endpoint()} · 复用同一会话"
                }
                if (busyState.value) return@post

                when {
                    ready -> setStatus("ready · ${loginWord()} · 可手输命令")
                    awaiting && password.isBlank() ->
                        setStatus("failed · 没有可用密码，请在 links 补录后重新 RUN")

                    awaiting -> setStatus("failed · 密码可能不正确，检查后重新 RUN")
                    else -> setStatus("failed · 登录未完成")
                }
            }
        }
    }

    /** 本地会话说「已连接」，远端才说「已登录」。 */
    private fun loginWord(): String {
        val active = connection
        return if (active == null || active.protocol == ConnectionProtocol.LOCAL) "已连接" else "已登录"
    }

    /** 在后台线程跑完一轮 ReAct；命令同时进清单与右侧工具窗口。 */
    private fun startRun(opened: ShellSession, request: AgentRunRequest) {
        setBusy(true)
        setStatus("waiting login · ${endpoint()}")

        val hub = project.getService(AgentRunHub::class.java)
        val runId = request.runId
        val startedAt = System.nanoTime()

        ApplicationManager.getApplication().executeOnPooledThread {
            if (!opened.isConnected()) {
                failRun(hub, runId, startedAt, request.question, "终端会话已断开，请关闭该标签页后重新 RUN。", "failed · 会话已断开")
                return@executeOnPooledThread
            }
            // 等登录完成、提示符画完再写命令：否则第一条命令会被 ssh 的密码提示吃掉
            val ready = opened.awaitReady()
            if (closed) {
                setBusy(false)
                return@executeOnPooledThread
            }
            // 仍在密码提示上说明登录没完成：此时写命令会被 ssh 当成密码，直接失败并提示用户
            if (!ready && opened.isAwaitingPassword()) {
                val reason = if (password.isBlank()) {
                    "登录没有完成：这条连接没有保存密码，请在 links 里补录密码后重新 RUN。"
                } else {
                    "登录没有完成：保存的密码可能不正确，或目标机只允许密钥登录。检查后重新 RUN。"
                }
                failRun(hub, runId, startedAt, request.question, reason, "failed · 登录未完成")
                return@executeOnPooledThread
            }
            hub.publishStarted(runId)
            // 用户这一轮的问题也进轨迹：工具窗口要把「问了什么」和模型回复放在一起
            hub.publishStep(runId, AgentStep(AgentStepKind.USER, request.question))
            post { if (!closed) setStatus("running · ${request.profile.name}") }

            var usage = LlmUsage()
            val failure = runCatching {
                AgentRunner.run(
                    request = request,
                    tool = ShellCommandTool(opened),
                    onStep = { step ->
                        hub.publishStep(runId, step)
                        appendStep(step)
                    },
                    isCancelled = { closed || !opened.isConnected() },
                    confirm = { command ->
                        var approved: String? = null
                        ApplicationManager.getApplication().invokeAndWait {
                            val dialog = AgentCommandConfirmDialog(project, command)
                            approved = if (dialog.showAndGet()) dialog.command().ifBlank { null } else null
                        }
                        approved
                    },
                )
            }.onSuccess { usage = it.usage }.exceptionOrNull()

            failure?.let { error ->
                hub.publishStep(runId, AgentStep(AgentStepKind.ERROR, error.message.orEmpty()))
            }
            hub.publishFinished(
                runId,
                AgentRunSummary(usage, (System.nanoTime() - startedAt) / 1_000_000),
            )

            post {
                setBusy(false)
                if (!closed) {
                    setStatus(
                        if (failure == null) "ready · 可继续提问或手输命令"
                        else "failed · ${failure.message.orEmpty()}"
                    )
                }
            }
        }
    }

    /** 把命令与它的输出搬进清单：模型那一轮给出什么、机器回了什么，都在这里成对出现。 */
    private fun appendStep(step: AgentStep) {
        when (step.kind) {
            AgentStepKind.ACTION -> {
                val command = step.text.substringAfter(" :: ", step.text)
                post {
                    val id = nextId()
                    screens[id] = VtScreen(cols = vtColumns(), rows = VT_ROWS)
                    commands += CommandLine(id, command, fromModel = true)
                }
            }

            AgentStepKind.OBSERVATION -> post { completeCommand(step.text) }

            else -> Unit
        }
    }

    /** 模型命令的输出到达：落进这块屏幕，补到最近一条还在跑的命令上。 */
    private fun completeCommand(output: String) {
        val index = commands.indexOfLast { it.output == null }
        if (index < 0) return
        val line = commands[index]
        val shown = displayOutput(output)
        screens[line.id]?.writePlain(shown)
        commands[index] = line.copy(output = shown, version = line.version + 1)
    }

    /**
     * 展示用文本：剥掉模型链路需要的 `exit=<code>` 前缀。
     *
     * 退出码是给模型判断成败用的，界面上只显示命令真正打印出来的内容；
     * 没有输出时留一行提示，避免输出块只剩一条边框、看起来像命令没跑完。
     */
    private fun displayOutput(raw: String): String {
        val lines = raw.replace("\r\n", "\n").lines()
        val body = if (lines.firstOrNull()?.startsWith("exit=") == true) lines.drop(1) else lines
        val text = body.joinToString("\n").trim()
        return if (text.isEmpty() || text == "(no output)") "（无输出）" else text
    }

    /**
     * 清洗过的纯文本用 `\n` 分行，但 VT 里 LF 只下移不归零列，
     * 直接喂会变成阶梯状，所以先补成 `\r\n`。
     */
    private fun VtScreen.writePlain(text: String) {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        write(normalized.replace("\n", "\r\n"))
    }

    /**
     * 按面板宽度估算终端列数，并把 PTY 尺寸改成一致。
     *
     * 远端程序按这个宽度排版（`ls` 多列、`df` 截断），列数对不上就会出现错位；
     * 面板还没布局时给一个保守的默认值。
     */
    private fun vtColumns(): Int {
        val width = pane?.width ?: 0
        val usable = (if (width > 0) width - PADDING_PX else DEFAULT_WIDTH_PX).coerceAtLeast(240)
        return (usable / CHAR_WIDTH_PX).coerceIn(40, 200)
    }

    /**
     * 手输命令：在这条会话里执行，输出边跑边追加到这条命令下面。
     *
     * 不限时（`timeoutMillis = 0`），所以 `tail -f`、`ping` 这类持续输出的命令会一直刷新，
     * 由界面上的 `[ stop ]`（发 Ctrl-C）收尾；否则只能等满 30 秒超时。
     */
    private fun submitCommand(text: String) {
        val line = text.trim()
        if (line.isEmpty() || closed || busyState.value) return
        val opened = shell
        if (opened == null) {
            setStatus("failed · 会话还没连上")
            return
        }

        val index = commands.size
        val id = nextId()
        val cols = vtColumns()
        val screen = VtScreen(cols = cols, rows = VT_ROWS)
        screens[id] = screen
        // 让远端按面板实际宽度排版，光标定位行（top、进度条）才对得上
        opened.resize(cols, VT_ROWS)

        commands += CommandLine(id, line, fromModel = false)
        val stopped = AtomicBoolean(false)
        val finished = AtomicBoolean(false)
        stopHandler.value = {
            stopped.set(true)
            opened.interruptCurrent()
        }
        setBusy(true)
        setStatus("running · $line")

        ApplicationManager.getApplication().executeOnPooledThread {
            val output = opened.execInTerminal(
                command = line,
                timeoutMillis = 0,
                onDelta = { delta ->
                    post {
                        if (!finished.get()) {
                            commands.getOrNull(index)?.let { current ->
                                // 原始字节喂给屏幕模型：光标、擦除、\r 重绘都在这里生效
                                screen.write(delta)
                                commands[index] = current.copy(
                                    output = (current.output ?: "") + delta,
                                    version = current.version + 1,
                                )
                            }
                        }
                    }
                },
                isStopped = { stopped.get() },
            )
            post {
                finished.set(true)
                commands.getOrNull(index)?.let { current ->
                    // 渲染原始输出（含 ANSI），让 ansiAnnotated 解析出颜色；无分片时用清洗文本/提示
                    val accumulated = current.output.orEmpty()
                    val finalText = displayOutput(output)
                    val shown = if (accumulated.isBlank()) finalText else accumulated
                    commands[index] = current.copy(
                        output = shown,
                        version = current.version + 1,
                    )
                }
                stopHandler.value = null
                setBusy(false)
                if (!closed) {
                    setStatus(
                        if (output.startsWith("TIMEOUT") || output.startsWith("ERROR")) {
                            output.lineSequence().first()
                        } else {
                            "ready · 可手输命令"
                        }
                    )
                }
            }
        }
    }

    /** 是否有一轮推理或一条手输命令在跑；同时驱动输入框的可用性。 */
    private fun setBusy(value: Boolean) {
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) {
            busyState.value = value
        } else {
            app.invokeLater { busyState.value = value }
        }
    }

    private fun post(block: () -> Unit) {
        ApplicationManager.getApplication().invokeLater(block)
    }

    /** 这一轮还没开始就失败（会话断开 / 一直等不到登录）：状态栏给出原因。 */
    private fun failRun(
        hub: AgentRunHub,
        runId: Long,
        startedAt: Long,
        question: String,
        message: String,
        status: String,
    ) {
        setBusy(false)
        hub.publishStarted(runId)
        hub.publishStep(runId, AgentStep(AgentStepKind.USER, question))
        hub.publishStep(runId, AgentStep(AgentStepKind.ERROR, message))
        hub.publishFinished(runId, AgentRunSummary(LlmUsage(), (System.nanoTime() - startedAt) / 1_000_000))
        post { if (!closed) setStatus(status) }
    }

    /** Compose 内容需要显式 dispose：ComposePanel 藏在容器里，逐层找出来。 */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun disposeCompose(component: JComponent) {
        if (component is ComposePanel) {
            runCatching { component.dispose() }
            return
        }
        component.components.forEach { child ->
            if (child is JComponent) disposeCompose(child)
        }
    }

    private fun nameFor(target: String): String =
        "agent-" + target.trim().ifBlank { "local" }.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".agent"

    private fun endpoint(): String = connection?.endpoint ?: "local shell"

    private fun buildList(): JComponent {
        val created = JewelToolWindowComposePanel {
            // 回调身份固定：否则每次重组都会换一份 lambda，让列表里的 item 全部失效重建
            val submit = remember { { text: String -> submitCommand(text) } }
            val completePath = remember {
                { prefix: String, done: (List<String>) -> Unit -> requestPathCompletion(prefix, done) }
            }
            CommandList(
                commands = commands,
                screens = screens,
                busy = busyState.value,
                style = terminalStyle(),
                onSubmit = submit,
                onStop = stopHandler.value,
                requestPathCompletion = completePath,
            )
        }
        pane = created
        return created
    }

    private fun buildHeader(): JComponent {
        val badge = JLabel(">_").apply {
            font = mono(Font.BOLD, 12)
            foreground = style.accent.toAwt()
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(style.accent.toAwt(), 1),
                JBUI.Borders.empty(3, 6)
            )
        }
        val title = JLabel("[ ${target.ifBlank { "local" }.uppercase()} ]").apply {
            font = mono(Font.BOLD, 13)
            foreground = style.primary.toAwt()
        }
        subtitleLabel.apply {
            text = "agent · ${endpoint()} · 复用同一会话"
            font = mono(Font.PLAIN, 10)
            foreground = style.muted.toAwt()
        }
        val texts = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(title)
            add(subtitleLabel)
        }
        val protocol = JLabel("#${connection?.protocol?.name ?: "LOCAL"}").apply {
            font = mono(Font.PLAIN, 10)
            foreground = style.accent.toAwt()
        }

        val west = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
            isOpaque = false
            add(badge, BorderLayout.WEST)
            add(texts, BorderLayout.CENTER)
        }

        return JPanel(BorderLayout()).apply {
            background = style.background.toAwt()
            add(
                JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                    isOpaque = false
                    border = JBUI.Borders.empty(10, 14, 8, 14)
                    add(west, BorderLayout.CENTER)
                    add(protocol, BorderLayout.EAST)
                },
                BorderLayout.CENTER
            )
            add(rule(), BorderLayout.SOUTH)
        }
    }

    private fun buildFooter(): JComponent = JPanel(BorderLayout()).apply {
        background = style.background.toAwt()
        add(rule(), BorderLayout.NORTH)
        add(
            JPanel(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.empty(6, 14)
                status.apply {
                    font = mono(Font.PLAIN, 10)
                    foreground = style.muted.toAwt()
                    text = "connecting · ${endpoint()}"
                }
                val hint = JLabel("// 命令与输出 · 底部输入框手输").apply {
                    font = mono(Font.PLAIN, 10)
                    foreground = style.muted.toAwt()
                    horizontalAlignment = JLabel.RIGHT
                }
                add(status, BorderLayout.WEST)
                add(hint, BorderLayout.EAST)
            },
            BorderLayout.CENTER
        )
    }

    private fun rule(): JComponent = JPanel().apply {
        background = style.border.toAwt()
        preferredSize = java.awt.Dimension(0, 1)
        maximumSize = java.awt.Dimension(Int.MAX_VALUE, 1)
    }

    private fun setStatus(text: String) {
        status.text = text
    }

    private fun mono(fontStyle: Int, size: Int): Font = Font(Font.MONOSPACED, fontStyle, size)

    private companion object {
        val LOG = Logger.getInstance(AgentCommandPanel::class.java)
    }
}

/**
 * 命令清单：模型下发的与用户手输的命令按时间排列，底部输入框只用于手输命令。
 *
 * 每条命令下面是它的输出；手输的命令一边跑一边追加输出（`tail -f` 之类会持续刷新），
 * 未结束时右侧给一个 `[ stop ]` 发 Ctrl-C。
 */
@Composable
private fun CommandList(
    commands: List<CommandLine>,
    screens: Map<Long, VtScreen>,
    busy: Boolean,
    style: Style,
    onSubmit: (String) -> Unit,
    onStop: (() -> Unit)?,
    requestPathCompletion: (String, (List<String>) -> Unit) -> Unit,
) {
    val listState = rememberLazyListState()
    // 这两个派生值只在命令内容变化时重算：否则每次无关重组都要把所有输出长度再累加一遍
    val streamedChars by remember {
        derivedStateOf { commands.sumOf { it.text.length + (it.output?.length ?: 0) } }
    }
    // 补全的历史：模型下发与手输过的命令都算
    val history by remember { derivedStateOf { commands.map { it.text } } }
    LaunchedEffect(listState, commands.size, streamedChars) {
        // 只有贴着底部才跟随：用户往上翻历史时不要把人拽回来
        val layout = listState.layoutInfo
        val total = layout.totalItemsCount
        if (total == 0) return@LaunchedEffect
        val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (lastVisible >= total - 2) {
            listState.scrollToItem(total - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .terminalBackdrop(style)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("commands", style)
            Spacer(Modifier.weight(1f))
            Text(
                "${commands.size}",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted,
            )
        }

        TerminalRule(style)

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            state = listState,
            // 对话式排布：每条命令之间留出明显间隔，便于一眼区分“一条命令一段输出”
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (commands.isEmpty()) {
                item {
                    Text(
                        "// 命令与它的输出成对出现；也可以在下面手输命令，输出同样跟在这条命令后面",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.muted.copy(alpha = 0.8f),
                    )
                }
            } else {
                // 用命令 id 做 key：追加输出时不会重建整块 item，只更新受影响的那一条
                items(commands, key = { it.id }) { line ->
                    CommandTurn(line, screens[line.id], style, onStop)
                }
            }

            // 输入区放在列表末尾，与命令共用同一 `$` 起始列
            item(key = "composer") {
                CommandComposer(
                    busy = busy,
                    history = history,
                    style = style,
                    onSubmit = onSubmit,
                    requestPathCompletion = requestPathCompletion,
                )
            }
        }
    }
}

/**
 * 命令行的轻量高亮：`$` 提示符、命令名、选项、路径分色，
 * 让透明气泡里的命令仍有结构感；不做完整 shell 语法解析。
 */
private fun highlightCommand(command: String, style: Style): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = style.accent, fontWeight = FontWeight.Bold)) { append("$ ") }
    val pattern = Regex("""("[^"]*"|'[^']*'|\S+)""")
    var cursor = 0
    pattern.findAll(command).forEachIndexed { index, match ->
        if (match.range.first > cursor) append(command.substring(cursor, match.range.first))
        val token = match.value
        val color = when {
            index == 0 -> style.primary
            token.startsWith('-') -> style.accent
            token.contains('/') || token.startsWith("~") -> style.muted
            else -> style.primary.copy(alpha = 0.88f)
        }
        withStyle(
            SpanStyle(
                color = color,
                fontWeight = if (index == 0) FontWeight.Bold else null,
            )
        ) { append(token) }
        cursor = match.range.last + 1
    }
    if (cursor < command.length) append(command.substring(cursor))
}

/**
 * 一条「命令 + 输出」的呈现。
 *
 * 执行过的命令按对话助手里「用户输入」的样子靠右成块：`$` 提示符 + 等宽命令直接放在
 * 透明无边框的气泡里，模型下发与手输的命令外观一致。命令输出仍靠左成块挂在下面。
 */
@Composable
private fun CommandTurn(line: CommandLine, screen: VtScreen?, style: Style, onStop: (() -> Unit)?) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                highlightCommand(line.text, style),
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                color = style.primary,
            )
        }

        val output = line.output
        when {
            output == null -> if (onStop == null) {
                Text(
                    "…",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted,
                )
            }

            // 没有输出就不画块
            output.isBlank() -> Unit

            else -> OutputBlock(output, screen, line.version, style)
        }

        // 还在跑（输出持续追加）时给一个停止入口：发 Ctrl-C 收尾
        if (output == null && onStop != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ActionText("stop", style, onClick = onStop, color = style.danger)
            }
        }
    }
}


/**
 * 命令输出：左侧一条竖线 + 缩进，和命令分层。
 *
 * 直接渲染命令返回的完整文本，ANSI 颜色由 [ansiAnnotated] 解析。
 * 不再走 VT 快照：分片驱动的快照经常一个可见行都没有，结果只剩这条边框。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
private fun OutputBlock(raw: String, screen: VtScreen?, version: Int, style: Style) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(style.muted.copy(alpha = 0.4f)),
        )
        Spacer(Modifier.width(10.dp))
        // 原始输出尾部带命令回执的 \r\n\r\n，留着会多算两行高度，把左侧竖线撑长
        val formatted = remember(raw, style) { ansiAnnotated(raw.trimEnd(), style) }
        Text(
            formatted,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = style.primary.copy(alpha = 0.82f),
        )
    }
}

/**
 * 一整块快照 → 一个富文本：行之间用 `\n` 连接，空行补一个空格占位。
 *
 * [hiddenLines] > 0 时在开头补一行提示，告诉用户上面还有多少行没渲染
 * （数据仍在屏幕模型里，只是不画出来）。
 */
private fun List<VtLine>.toAnnotatedText(style: Style, hiddenLines: Int = 0): AnnotatedString =
    buildAnnotatedString {
    if (hiddenLines > 0) {
        withStyle(SpanStyle(color = style.muted.copy(alpha = 0.7f))) {
            append("… 前 $hiddenLines 行已省略\n")
        }
    }
    forEachIndexed { index, line ->
        if (index > 0) append('\n')
        if (line.runs.isEmpty()) {
            append(' ')
            return@forEachIndexed
        }
        line.runs.forEach { run ->
            val start = length
            append(run.text)
            val inverse = run.attrs and VtAttr.INVERSE != 0
            val fg = run.fg?.let { Color(it) } ?: style.primary
            val bg = run.bg?.let { Color(it) }
            addStyle(
                SpanStyle(
                    color = if (inverse) bg ?: style.background else {
                        if (run.attrs and VtAttr.DIM != 0) fg.copy(alpha = 0.68f) else fg
                    },
                    background = (if (inverse) fg else bg) ?: Color.Unspecified,
                    fontWeight = if (run.attrs and VtAttr.BOLD != 0) FontWeight.Bold else null,
                    textDecoration = if (run.attrs and VtAttr.UNDERLINE != 0) {
                        TextDecoration.Underline
                    } else {
                        null
                    },
                ),
                start,
                length,
            )
        }
    }
}


/**
 * 输出过长时只留最近若干行（`tail -f` 关心的是最新内容），更早的行折叠成一行说明。
 *
 * 只做换行归一与截断，**不剥 ANSI**：颜色交给 [ansiAnnotated]，截断处补一个复位序列，
 * 避免上一行留下的颜色串到“已省略”提示上。
 */
private fun compactOutput(raw: String): String {
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
    val lines = normalized.lines()
    return if (lines.size <= OUTPUT_LINES) {
        normalized
    } else {
        "\u001B[0m… (前 ${lines.size - OUTPUT_LINES} 行已省略)\n\u001B[0m" +
            lines.takeLast(OUTPUT_LINES).joinToString("\n")
    }
}

private const val OUTPUT_LINES = 12

/** VT 屏幕的视口行数、块内最多渲染行数与实际画出来的行数上限。 */
private const val VT_ROWS = 50
private const val VT_MAX_LINES = 120

/** 每块只画这么多行：超出的部分只留一行提示，压低整屏文本量（打字/流式都更快）。 */
private const val VT_RENDER_LINES = 24

/** 12sp 等宽字符的近似宽度（px）与面板左右留白，用来看出屏幕列数。 */
private const val CHAR_WIDTH_PX = 8
private const val PADDING_PX = 56
private const val DEFAULT_WIDTH_PX = 720

/**
 * 列表末尾的输入区：透明、无边框，只靠 `$` 与光标表示「可写」。
 *
 * 用 state-based 文本字段（`TextFieldState`）：逐键不再让整个组件重组，
 * 文本与光标都由字段内部维护。光标不画在 composition 里，而是在覆盖层 Canvas 的 draw 阶段：
 * - 位置来自 `onTextLayout` 拿到的 getter（布局阶段回调，不参与重组）；
 * - 选区与闪烁开关也在 draw 阶段读，所以打字时只重绘这一小块，不触发重组。
 *
 * Enter 提交、Shift+Enter 换行；Tab 补全（历史 → 内置命令表 → 子命令 → 远端路径）。
 */
@Composable
private fun CommandComposer(
    busy: Boolean,
    history: List<String>,
    style: Style,
    onSubmit: (String) -> Unit,
    requestPathCompletion: (String, (List<String>) -> Unit) -> Unit,
) {
    val state = rememberTextFieldState()
    var candidates by remember { mutableStateOf<List<String>>(emptyList()) }
    var candidateIndex by remember { mutableStateOf(0) }
    var layoutGetter by remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        color = style.primary,
    )

    // 打开标签页就拿到焦点，不用先点一下。
    // 面板要等 Swing 容器真正显示、Compose 场景挂上窗口之后才有焦点可言，所以多试几次。
    LaunchedEffect(Unit) {
        repeat(4) { attempt ->
            kotlinx.coroutines.delay(if (attempt == 0) 120L else 350L)
            if (focused) return@LaunchedEffect
            runCatching { focusRequester.requestFocus() }
        }
    }

    // 内容一变就丢掉旧的补全候选：新 API 没有逐键回调，用快照流监听文本长度即可
    LaunchedEffect(state) {
        snapshotFlow { state.text.length }.collect { candidates = emptyList() }
    }

    // 光标闪烁：低频开关，读在 draw 阶段，不驱动重组
    var caretOn by remember { mutableStateOf(true) }
    LaunchedEffect(focused) {
        if (!focused) {
            caretOn = true
            return@LaunchedEffect
        }
        while (true) {
            kotlinx.coroutines.delay(530)
            caretOn = !caretOn
        }
    }

    // 命令执行期间输入框被禁用会丢焦点；结束后立刻还回去，
    // 否则光标会停在淡色常亮状态，看起来像卡住不动。
    LaunchedEffect(busy) {
        if (!busy) focusRequester.requestFocus()
    }

    fun submit() {
        val line = state.text.toString().trim()
        if (line.isEmpty() || busy) return
        state.edit { replace(0, length, "") }
        candidates = emptyList()
        candidateIndex = 0
        onSubmit(line)
    }

    /** 把候选应用到当前词：单命中直接补进，多命中先补公共前缀再留给 Tab 循环。 */
    fun applyMatches(start: Int, matches: List<String>, appendSpace: Boolean) {
        if (matches.isEmpty()) return
        val current = state.text.toString()
        if (matches.size == 1) {
            val updated = current.substring(0, start) + matches.first() + if (appendSpace) " " else ""
            state.edit {
                replace(0, length, updated)
                placeCursorAfterCharAt((updated.length - 1).coerceAtLeast(-1))
            }
            candidateIndex = 0
            candidates = emptyList()
            return
        }
        val common = matches.reduce { left, right -> left.commonPrefixWith(right) }
        val updated = if (common.length > current.length - start) {
            current.substring(0, start) + common
        } else {
            current
        }
        state.edit {
            replace(0, length, updated)
            placeCursorAfterCharAt((updated.length - 1).coerceAtLeast(-1))
        }
        candidates = matches
        candidateIndex = 0
    }

    fun complete(forward: Boolean) {
        if (busy) return
        val current = state.text.toString()
        val start = current.lastIndexOf(' ') + 1
        val prefix = current.substring(start)

        if (candidates.isNotEmpty()) {
            candidateIndex = if (forward) {
                (candidateIndex + 1) % candidates.size
            } else {
                (candidateIndex - 1 + candidates.size) % candidates.size
            }
            val updated = current.substring(0, start) + candidates[candidateIndex]
            state.edit {
                replace(0, length, updated)
                placeCursorAfterCharAt((updated.length - 1).coerceAtLeast(-1))
            }
            candidates = candidates
            return
        }

        val expectsPath = prefix.contains('/') || prefix.startsWith("~") ||
            (prefix.isEmpty() && current.trimEnd().split(' ').firstOrNull() in PATH_ARG_COMMANDS)
        if (expectsPath) {
            requestPathCompletion(prefix) { matches ->
                val latest = state.text.toString()
                val latestStart = latest.lastIndexOf(' ') + 1
                if (latest.substring(latestStart).startsWith(prefix)) {
                    applyMatches(latestStart, matches, appendSpace = false)
                }
            }
            return
        }

        val words = current.trimEnd().split(' ')
        val argPosition = words.size > 1 || current.endsWith(' ')
        val subcommands = if (argPosition) SUBCOMMANDS[words.firstOrNull().orEmpty()].orEmpty() else emptyList()
        val pool = if (subcommands.isNotEmpty()) subcommands else history + BUILTIN_COMMANDS

        val matches = pool
            .filter { it.length > prefix.length && it.startsWith(prefix, ignoreCase = true) }
            .distinct()
            .sorted()
        applyMatches(start, matches, appendSpace = true)
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                "$",
                modifier = Modifier.padding(top = 1.dp),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = style.accent.copy(alpha = if (busy) 0.45f else 1f),
            )
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                BasicTextField(
                    state = state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.Enter, Key.NumPadEnter -> {
                                    // Shift+Enter 交给字段换行，普通回车提交
                                    if (event.isShiftPressed) {
                                        false
                                    } else {
                                        submit()
                                        true
                                    }
                                }

                                Key.Tab -> {
                                    complete(forward = !event.isShiftPressed)
                                    true
                                }

                                else -> false
                            }
                        },
                    enabled = !busy,
                    textStyle = textStyle,
                    // 原生光标隐藏，改由下面的 Canvas 画粗条
                    cursorBrush = SolidColor(Color.Transparent),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 8),
                    onTextLayout = { getter -> layoutGetter = getter },
                )

                // 光标覆盖层：只画，不吃点击；坐标与闪烁都在 draw 阶段读
                Canvas(modifier = Modifier.matchParentSize()) {
                    if (busy) return@Canvas
                    val layout = layoutGetter?.invoke() ?: return@Canvas
                    val selection = state.selection
                    val offset = selection.end.coerceIn(0, layout.layoutInput.text.length)
                    val rect = runCatching { layout.getCursorRect(offset) }.getOrNull() ?: return@Canvas
                    // 失焦也画一条淡光标：提示这里可以输入，而不是「什么都没有」
                    val alpha = when {
                        !focused -> 0.3f
                        caretOn -> 1f
                        else -> 0.25f
                    }
                    drawRect(
                        color = style.accent.copy(alpha = alpha),
                        topLeft = Offset(rect.left, rect.top),
                        size = Size(3.dp.toPx(), rect.height.coerceAtLeast(14.dp.toPx())),
                    )
                }
            }
        }

        if (candidates.isNotEmpty()) {
            Text(
                "// 补全 " + candidates.joinToString("  "),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted,
            )
        }
    }
}

/** Tab 补全的内置命令表：会话历史之外再给一份常用命令。 */
private val BUILTIN_COMMANDS = listOf(
    "ls", "ll", "cd", "pwd", "cat", "tail", "head", "grep", "find", "less", "more",
    "ps", "top", "htop", "df", "du", "free", "uptime", "uname", "whoami", "date",
    "systemctl", "journalctl", "service", "docker", "kubectl", "git", "make",
    "curl", "wget", "ssh", "scp", "rsync", "tar", "gzip", "zip", "vim", "nano",
    "chmod", "chown", "mkdir", "touch", "rm", "mv", "cp", "ln", "kill", "pkill",
    "netstat", "ss", "ip", "ping", "dig", "nslookup", "nc", "tcpdump", "openssl",
    "crontab", "mount", "lsblk", "iostat", "vmstat", "sar", "env", "export", "source",
    "awk", "sed", "xargs", "watch", "sudo",
)

/** 第一个参数就是路径的命令：补全时空参数也直接去列远端目录。 */
private val PATH_ARG_COMMANDS = setOf(
    "cd", "ls", "ll", "cat", "tail", "head", "less", "more", "vim", "nano",
    "cp", "mv", "rm", "mkdir", "touch", "chmod", "chown", "tar", "scp", "rsync",
    "find", "du", "df", "source", "sh", "bash",
)

/** 常见命令的子命令/常用参数：补第二个词时按这里给候选。 */
private val SUBCOMMANDS = mapOf(
    "docker" to listOf(
        "ps", "images", "logs", "exec", "run", "start", "stop", "restart", "inspect",
        "stats", "compose", "network", "volume", "system", "pull", "push", "rm", "rmi",
    ),
    "kubectl" to listOf(
        "get", "describe", "logs", "exec", "apply", "delete", "create", "edit", "scale",
        "rollout", "top", "config", "version", "port-forward",
    ),
    "systemctl" to listOf(
        "status", "start", "stop", "restart", "reload", "enable", "disable", "is-active",
        "is-enabled", "list-units", "list-unit-files", "daemon-reload", "show",
    ),
    "journalctl" to listOf(
        "-u", "-f", "--since", "--until", "-n", "--no-pager", "-xe", "--disk-usage", "-p",
    ),
    "git" to listOf(
        "status", "log", "diff", "show", "branch", "checkout", "switch", "pull", "push",
        "fetch", "commit", "add", "reset", "stash", "remote", "tag", "merge", "rebase",
    ),
    "ps" to listOf("aux", "-ef", "-efH"),
    "df" to listOf("-h", "-Th", "-i"),
    "du" to listOf("-sh", "-h", "--max-depth=1"),
    "ss" to listOf("-tlnp", "-tulnp", "-anp"),
    "netstat" to listOf("-tlnp", "-tulnp", "-anp"),
    "find" to listOf("-name", "-type", "-mtime", "-size", "-exec"),
    "grep" to listOf("-r", "-n", "-i", "-v", "-E", "--color=auto"),
    "tail" to listOf("-f", "-n", "--lines"),
    "tar" to listOf("-czvf", "-xzvf", "-tzvf"),
)

/** 远端路径补全的采集超时：查询本身很短，超时说明会话有问题。 */
private const val PATH_COMPLETION_TIMEOUT_MS = 3_000L
