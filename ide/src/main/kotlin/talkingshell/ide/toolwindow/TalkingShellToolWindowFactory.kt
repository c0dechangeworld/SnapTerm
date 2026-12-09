package talkingshell.ide.toolwindow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.agent.AgentStep
import talkingshell.core.agent.AgentStepKind
import talkingshell.core.model.ComposePreset
import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol
import talkingshell.core.skill.SkillCatalog
import talkingshell.ide.actions.OpenSettingsAction
import talkingshell.ide.agent.AgentAskResult
import talkingshell.ide.agent.AgentConsole
import talkingshell.ide.agent.AgentPanelOpener
import talkingshell.ide.agent.AgentRunHub
import talkingshell.ide.agent.AgentRunListener
import talkingshell.ide.agent.AgentRunSummary
import talkingshell.ide.agent.AgentRunner
import talkingshell.ide.ops.OpsPanelOpener
import talkingshell.ide.terminal.TerminalSessionRunner
import talkingshell.ide.ui.ActionText
import talkingshell.ide.ui.BlinkingCursor
import talkingshell.ide.ui.CollapsibleLabel
import talkingshell.ide.ui.ComposePresetRow
import talkingshell.ide.ui.ComposeSaveResult
import talkingshell.ide.ui.ConnectionManagerDialog
import talkingshell.ide.ui.ConnectionRow
import talkingshell.ide.ui.ConnectionsUiState
import talkingshell.ide.ui.EmptyTerminal
import talkingshell.ide.ui.FieldLabel
import talkingshell.ide.ui.ModelActionRow
import talkingshell.ide.ui.NewLinkDialog
import talkingshell.ide.ui.PasswordPromptDialog
import talkingshell.ide.ui.PromptBadge
import talkingshell.ide.ui.SectionLabel
import talkingshell.ide.ui.SkillRow
import talkingshell.ide.ui.Style
import talkingshell.ide.ui.TerminalInputField
import talkingshell.ide.ui.TerminalRule
import talkingshell.ide.ui.TalkingShellSettings
import talkingshell.ide.ui.terminalBackdrop
import talkingshell.ide.ui.terminalStyle

/**
 * 工具窗口内容用 Compose 实现：
 * JewelToolWindowComposePanel 把 Compose 内容包装成 JComponent 塞进 SimpleToolWindowPanel，
 * 内部已套用 SwingBridgeTheme，Compose 控件沿用 IDE 当前 LAF 的颜色与字体。
 *
 * 布局是“目标 → 操作”的两段式输入：两处都只支持单选，点击列表项选中、再次点击取消；
 * 回车把当前动作投递到当前目标。
 *
 * 选了模型就换一种形态：target / action / compose 三块折叠成标题行，
 * 腾出的空间变成模型交互区，直接显示思考、命令、目标机器输出与最终回答。
 */
@OptIn(ExperimentalJewelApi::class)
class TalkingShellToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = SimpleToolWindowPanel(false, false)

        panel.setContent(JewelToolWindowComposePanel {
            TalkingShellContent(
                project = project,
                onOpenLinks = { ConnectionManagerDialog(project).show() },
                onNewLink = { NewLinkDialog(project).show() },
                onRunAction = { connection, command ->
                    dispatch(project, connection, command)
                }
            )
        })

        // 平台标题栏（含 options 按钮的那一行）右侧的设置按钮
        toolWindow.setTitleActions(listOf(OpenSettingsAction()))

        val content = ContentFactory.getInstance().createContent(panel, null, false)
        toolWindow.contentManager.addContent(content)
    }

    private fun connectionFor(target: String): Connection =
        ConnectionsUiState.findByTarget(target)
            ?: Connection(
                id = "adhoc-${target.hashCode()}",
                name = target,
                user = "",
                host = target,
                port = TalkingShellSettings.defaultPort,
                // 手写的未保存目标仍是 SSH 主机；降级成 LOCAL 会在本机执行却显示成远端目标
                protocol = ConnectionProtocol.SSH
            )

    /** 返回是否真正投递成功：Busy/Closed 时提交方要保留用户刚输入的问题。 */
    private fun dispatch(project: Project, connection: Connection, action: String): Boolean {
        val target = connection.name
        val agent = AgentRunner.resolveActionToken(action)
        return when {
            agent != null -> {
                val (profile, question) = agent
                // 点 RUN 先备好登录态：凭据库里已存的密码自动填充，没有才问一次并记住。
                val ready = ensurePassword(project, connection)
                // 这一轮在左边编辑区的同一个终端标签页里跑：命令与输出都在那条 shell 上，
                // 模型的深度思考与正文通过 AgentRunHub 回到右边工具窗口。
                // 问题留空也放行：只打开/激活终端，用户可以自己敲命令，之后再接着提问。
                when (AgentPanelOpener.open(project, target, ready, profile, question)) {
                    AgentAskResult.Busy -> {
                        notifyProblem(project, "上一轮还在跑，等它结束再提问。")
                        false
                    }

                    AgentAskResult.Closed -> {
                        notifyProblem(project, "终端会话已断开，请关闭该标签页后重新 RUN。")
                        false
                    }

                    AgentAskResult.Accepted -> true
                }
            }
            action.trim().startsWith("@") -> {
                notifyProblem(project, "未找到 action 中的模型，请从 actions 区点击模型行填入。")
                false
            }
            SkillCatalog.resolve(action)?.id == SkillCatalog.ID_OPS_PANEL -> {
                OpsPanelOpener.open(project, target)
                true
            }
            else -> {
                TerminalSessionRunner.open(project, connection, target, action)
                true
            }
        }
    }

    /** 已保存的密码直接自动填充；否则弹一次并落到凭据库，之后不再打扰。 */
    private fun ensurePassword(project: Project, connection: Connection): Connection {
        if (connection.protocol != ConnectionProtocol.SSH || connection.password.isNotBlank()) return connection
        val dialog = PasswordPromptDialog(project, connection)
        if (!dialog.showAndGet()) return connection
        val entered = dialog.password()
        if (entered.isBlank()) return connection
        ConnectionsUiState.savePassword(connection, entered)
        return connection.copy(password = entered)
    }

    private fun notifyProblem(project: Project, message: String) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("TalkingShell")
            .createNotification(message, NotificationType.WARNING)
            .notify(project)
    }

    @Composable
    private fun TalkingShellContent(
        project: Project,
        onOpenLinks: () -> Unit,
        onNewLink: () -> Unit,
        onRunAction: (target: Connection, action: String) -> Boolean,
    ) {
        val style = terminalStyle()
        val connections = ConnectionsUiState.connections
        val modelProfiles = TalkingShellSettings.modelProfiles
        val composePresets = TalkingShellSettings.composePresets
        val composeListState = rememberLazyListState()
        var composeNotice by remember { mutableStateOf<String?>(null) }
        var composeActionTick by remember { mutableStateOf(0) }
        var targetToken by remember { mutableStateOf<String?>(null) }
        var target by remember { mutableStateOf("") }
        var actionToken by remember { mutableStateOf<String?>(null) }
        var action by remember { mutableStateOf("") }
        // 三块列表的过滤条件：条目超过阈值才出现过滤框，清空即还原
        var linkFilter by remember { mutableStateOf("") }
        var actionFilter by remember { mutableStateOf("") }
        var composeFilter by remember { mutableStateOf("") }
        val actionFocusRequester = remember { FocusRequester() }
        // target 必填：为空时点 RUN 只提示，不打开会话
        var targetMissing by remember { mutableStateOf(false) }

        // actions / links / compose 三块列表的整体折叠状态
        var listsExpanded by remember { mutableStateOf(true) }

        // 模型交互区：订阅左边编辑区那一轮运行，显示模型的思考与正文
        var agentRunning by remember { mutableStateOf(false) }
        var currentRunId by remember { mutableStateOf(0L) }
        // 上一轮结束时的 token 用量与耗时，显示在对话底部
        var runSummary by remember { mutableStateOf<AgentRunSummary?>(null) }
        // 运行中的瞬时状态提示（等待模型响应 / 命令执行中），随下一条实体步骤清掉
        var agentStatus by remember { mutableStateOf<String?>(null) }
        val agentSteps = remember { mutableStateListOf<AgentStep>() }

        // target / action 各只有一个选中项：列表选中用 token 表示，输入框只保留用户后续输入的部分。
        val selectedConnection = (targetToken ?: target.trim().takeIf { it.isNotEmpty() })?.let(::connectionFor)
        val actionValue = actionToken?.let { token ->
            val rest = action.trim()
            if (rest.isEmpty()) token else "$token $rest"
        } ?: action.trim()
        val canRun = selectedConnection != null
        // 存满后 SAVE 变暗：还能点，但只会提示先删一条
        val canSave = (targetToken != null || target.isNotBlank() ||
            actionToken != null || action.isNotBlank()) &&
            composePresets.size < TalkingShellSettings.COMPOSE_PRESET_LIMIT

        // action 里选中的是模型 → 进入模型交互模式
        val selectedModel = modelProfiles.firstOrNull { "@${it.name}" == actionToken }
        val agentMode = selectedModel != null

        // 折叠标题上留下的当前状态摘要：按 links / actions / compose 的顺序给状态
        val listSummary = buildString {
            append("${connections.count { it.online }}/${connections.size} up")
            selectedModel?.let { append(" · @${it.name}") }
            append(" · ${composePresets.size} saved")
        }

        // 保存 / 删除 / 回填后把 compose 列表滚回顶部（新组合置顶时否则看不到变化），
        // 并让一次性提示在短时间后自动消失；连续操作会取消上一段计时。
        LaunchedEffect(composeActionTick) {
            if (composeActionTick == 0) return@LaunchedEffect
            composeListState.scrollToItem(0)
            kotlinx.coroutines.delay(1800)
            composeNotice = null
        }

        // 进入模型模式：三块列表整体折叠，空间让给模型交互区
        LaunchedEffect(agentMode) {
            listsExpanded = !agentMode
        }

        // 订阅左边编辑区那一轮运行：整条轨迹（深度思考、正文、命令、输出）都会过来，
        // 这里只显示深度思考与正文，两者都按流式增量追加。运行事件按项目隔离。
        val hub = remember(project) { project.getService(AgentRunHub::class.java) }
        LaunchedEffect(agentMode, hub) {
            if (!agentMode) return@LaunchedEffect
            val listener = object : AgentRunListener {
                override fun onRunStarted(runId: Long) {
                    currentRunId = runId
                    agentSteps.clear()
                    runSummary = null
                    agentStatus = null
                    agentRunning = true
                }

                override fun onStep(runId: Long, step: AgentStep) {
                    if (runId != currentRunId) return
                    if (step.kind == AgentStepKind.STATUS) {
                        agentStatus = step.text
                        return
                    }
                    // 来了实体步骤：状态提示让位给真实内容
                    agentStatus = null
                    // 流式增量接到同类上一步的尾部：只替换一条状态，不新增块
                    val last = agentSteps.lastOrNull()
                    if (step.append && last != null && last.kind == step.kind) {
                        agentSteps[agentSteps.lastIndex] = last.copy(text = last.text + step.text)
                    } else {
                        agentSteps += step.copy(append = false)
                    }
                }

                override fun onRunFinished(runId: Long, summary: AgentRunSummary) {
                    if (runId != currentRunId) return
                    agentRunning = false
                    agentStatus = null
                    runSummary = summary
                }
            }
            val snapshot = hub.subscribe(listener)
            currentRunId = snapshot.runId
            runSummary = snapshot.summary
            agentRunning = snapshot.running
            agentSteps.clear()
            agentSteps += snapshot.steps
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                hub.unsubscribe(listener)
            }
        }

        fun selectTarget(name: String) {
            targetToken = if (targetToken == name) null else name
            // 列表选中与手工输入互斥：取消选中后不留会继续点亮列表行的文本
            target = ""
            targetMissing = false
        }

        fun selectAction(token: String) {
            actionToken = if (actionToken == token) null else token
        }

        // compose 分区：把当前选中的 target / action 存起来，点已存组合时原样回填
        fun saveCurrent() {
            val result = TalkingShellSettings.saveComposePreset(
                listOfNotNull(targetToken), target, listOfNotNull(actionToken), action
            )
            composeNotice = when (result) {
                ComposeSaveResult.Saved -> "// saved"
                ComposeSaveResult.Blank -> "// nothing to save"
                ComposeSaveResult.Duplicate -> "// duplicate"
                ComposeSaveResult.Full -> "// full · ${TalkingShellSettings.COMPOSE_PRESET_LIMIT} max, delete one"
                ComposeSaveResult.Failed -> "// save failed · see idea.log"
            }
            composeActionTick++
        }

        fun restore(preset: ComposePreset) {
            val savedTargetToken = preset.targetTokens.firstOrNull()
            // 存的是连接名 / 模型名，链接或模型被删改后 token 会失效：
            // 失效的连接名降级为手工输入文本，失效的模型给出提示，避免静默跑错目标。
            val staleTarget = savedTargetToken != null &&
                ConnectionsUiState.findByTarget(savedTargetToken) == null
            targetToken = if (staleTarget) null else savedTargetToken
            // 单选：回填 token 后不再保留另一段目标文本，避免输入框看起来像两个目标
            target = when {
                targetToken != null -> ""
                staleTarget -> savedTargetToken.orEmpty()
                else -> preset.target
            }
            actionToken = preset.actionTokens.firstOrNull()
            action = preset.action
            targetMissing = false

            val staleModel = actionToken?.startsWith("@") == true &&
                modelProfiles.none { "@${it.name}".equals(actionToken, ignoreCase = true) }
            composeNotice = when {
                staleTarget -> "// link missing"
                staleModel -> "// model missing"
                else -> "// restored"
            }
            composeActionTick++
        }

        val focusManager = LocalFocusManager.current
        // 显式标注：分支里 invokeLater 的返回值会让 Kotlin 把 lambda 推断成 () -> Any
        val submit: () -> Unit = {
            val connection = selectedConnection
            if (connection == null) {
                targetMissing = true
            } else {
                val actionSnapshot = actionValue
                // 问题留空也照常提交：打开/复用 Agent 终端，用户可以先自己敲命令。
                targetMissing = false

                // 先交出焦点，再等一个事件循环去开标签页：
                // macOS 输入法在焦点切换的同时还会向旧组件查询文本，顺序颠倒会触发 JDK 的 CInputMethod NPE。
                focusManager.clearFocus()
                ApplicationManager.getApplication().invokeLater {
                    // 只有真正投递成功才清空；Busy / Closed 时保留用户刚输入的问题
                    if (onRunAction(connection, actionSnapshot)) action = ""
                    actionFocusRequester.requestFocus()
                }
            }
        }

        // 目标输入行
        val targetRow: @Composable () -> Unit = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                FieldLabel("target", style)
                TerminalInputField(
                    value = target,
                    onValueChange = {
                        target = it
                        // 手工输入目标时清掉列表选中，避免两处状态同时生效
                        if (it.isNotBlank()) targetToken = null
                        targetMissing = false
                    },
                    onSubmit = { submit() },
                    style = style,
                    modifier = Modifier.weight(1f),
                    tokens = listOfNotNull(targetToken),
                    onRemoveToken = { targetToken = null },
                    placeholder = if (targetToken == null) "必填 · 目标连接，如 prod-web-01"
                    else "点列表切换目标，点 × 取消选中",
                    maxHeight = 64.dp
                )
                if (targetMissing && selectedConnection == null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "! target required",
                        modifier = Modifier.align(Alignment.CenterVertically),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.danger
                    )
                }
            }
        }

        // 动作输入行
        val actionRow: @Composable () -> Unit = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                FieldLabel("action", style)
                TerminalInputField(
                    value = action,
                    onValueChange = { action = it },
                    onSubmit = { submit() },
                    style = style,
                    modifier = Modifier.weight(1f),
                    fieldModifier = Modifier.focusRequester(actionFocusRequester),
                    tokens = listOfNotNull(actionToken),
                    onRemoveToken = { actionToken = null },
                    placeholder = when {
                        actionToken == null -> "命令 / /ops / @模型名（留空则只打开 Agent 终端）"
                        actionToken?.startsWith("@") == true -> "输入问题回车；留空则复用已有终端，自己敲命令"
                        else -> "接着输入问题，回车执行所选动作"
                    },
                    maxHeight = 120.dp
                )
                Spacer(Modifier.width(6.dp))
                // 按钮贴住输入框底边：输入框长高时按钮跟着下移，而不是悬在顶部
                ActionText(
                    "RUN",
                    style,
                    onClick = submit,
                    modifier = Modifier.align(Alignment.Bottom).padding(bottom = 6.dp),
                    color = if (canRun) style.accent else style.muted.copy(alpha = 0.55f)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .terminalBackdrop(style)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PromptBadge(style)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "TALKINGSHELL",
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = style.primary
                        )
                        Spacer(Modifier.width(5.dp))
                        BlinkingCursor(style, width = 6.dp, height = 12.dp)
                    }
                    Text(
                        "terminal link workbench",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.muted
                    )
                }
                ActionText(
                    "LINKS",
                    style,
                    onClick = {
                        focusManager.clearFocus()
                        onOpenLinks()
                    }
                )
            }

            TerminalRule(style)

            // 模型模式：links / actions / compose 三块列表整体折叠成一行标题
            if (agentMode) {
                CollapsibleLabel(
                    text = "links / actions / compose",
                    style = style,
                    expanded = listsExpanded,
                    onToggle = { listsExpanded = !listsExpanded },
                    summary = listSummary,
                )
            }
            if (!agentMode || listsExpanded) {
                // 过滤结果先算好：过滤框只在条目超过阈值时出现，但过滤条件始终生效（清空即还原）
                val shownConnections = connections.filter {
                    matchesFilter(linkFilter, it.name, it.endpoint, it.protocol.name)
                }
                val shownSkills = SkillCatalog.skills.filter {
                    matchesFilter(actionFilter, it.name, it.command)
                }
                val shownProfiles = modelProfiles.filter {
                    matchesFilter(actionFilter, it.name, it.library, it.model)
                }
                val shownPresets = composePresets.filter {
                    matchesFilter(composeFilter, it.targetLabel, it.actionLabel)
                }
                val actionTotal = SkillCatalog.skills.size + modelProfiles.size
                val actionShown = shownSkills.size + shownProfiles.size

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    // 三块列表按可用高度分档限高：窗口变矮时一起收缩，底部输入框不会被挤出；
                    // 绝对上限避免高窗口下列表无限拉长、把交互区挤到屏幕外
                    val budget = maxHeight * 0.55f
                    val linkMax = minOf(budget * 0.45f, 380.dp)
                    val actionMax = minOf(budget * 0.32f, 300.dp)
                    val composeMax = minOf(budget * 0.23f, 220.dp)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 连接列表：点击切换单选，再次点击取消
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionLabel("links", style)
                            Spacer(Modifier.width(8.dp))
                            if (connections.size > FILTER_THRESHOLD) {
                                SectionFilter(linkFilter, { linkFilter = it }, style, Modifier.weight(1f))
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (linkFilter.isBlank()) {
                                    "${connections.count { it.online }}/${connections.size} up"
                                } else {
                                    "${shownConnections.count { it.online }}/${shownConnections.size} up"
                                },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = style.accent
                            )
                        }

                        // links 列表惰性组合并限高：几百条连接也只渲染可见的那几行
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = linkMax),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when {
                                connections.isEmpty() -> item {
                                    // 没有连接时，占位框就是“新建连接”入口
                                    EmptyTerminal(
                                        style,
                                        96.dp,
                                        onClick = {
                                            focusManager.clearFocus()
                                            onNewLink()
                                        },
                                        hint = "// click to create a new link"
                                    )
                                }

                                shownConnections.isEmpty() -> item { NoMatch(style, linkFilter) }

                                else -> items(shownConnections.size) { index ->
                                    val connection = shownConnections[index]
                                    ConnectionRow(
                                        index = index + 1,
                                        connection = connection,
                                        style = style,
                                        selected = targetToken == connection.name,
                                        onClick = { selectTarget(connection.name) }
                                    )
                                }
                            }
                        }

                        TerminalRule(style)

                        // 动作区：技能与模型共用同一个选中位，点击切换、再次点击取消；@模型名 + 问题触发 ReAct Agent
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionLabel("actions", style)
                            Spacer(Modifier.width(8.dp))
                            if (actionTotal > FILTER_THRESHOLD) {
                                SectionFilter(actionFilter, { actionFilter = it }, style, Modifier.weight(1f))
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (actionFilter.isBlank()) "$actionTotal available"
                                else "$actionShown/$actionTotal",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = style.muted
                            )
                        }

                        // 限高并惰性组合：模型配置多时既不会把 compose 区与底部输入框挤出窗口，也不一次性渲染全部行
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = actionMax),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (actionShown == 0 && actionFilter.isNotBlank()) {
                                item { NoMatch(style, actionFilter) }
                            }
                            items(shownSkills.size) { index ->
                                val skill = shownSkills[index]
                                SkillRow(
                                    index = index + 1,
                                    skill = skill,
                                    style = style,
                                    selected = actionToken == skill.command,
                                    onClick = { selectAction(skill.command) }
                                )
                            }
                            items(shownProfiles.size) { index ->
                                val profile = shownProfiles[index]
                                ModelActionRow(
                                    // 编号接着技能往下排，过滤后也保持连续的显示序号
                                    index = shownSkills.size + index + 1,
                                    profile = profile,
                                    style = style,
                                    selected = actionToken == "@${profile.name}",
                                    active = profile.id == TalkingShellSettings.activeModelId,
                                    ready = TalkingShellSettings.isModelConfigured(
                                        profile,
                                        TalkingShellSettings.apiKeyFor(profile.id)
                                    ),
                                    onClick = {
                                        if (profile.name.isNotBlank()) {
                                            selectAction("@${profile.name}")
                                        }
                                        TalkingShellSettings.setActiveModelProfile(profile.id)
                                    }
                                )
                            }
                        }

                        TerminalRule(style)

                        // compose 紧贴 actions 列表下方：保存已选的 target + action 组合，点击某条原样回填到输入框
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionLabel("compose", style)
                            Spacer(Modifier.width(8.dp))
                            if (composePresets.size > FILTER_THRESHOLD) {
                                SectionFilter(composeFilter, { composeFilter = it }, style, Modifier.weight(1f))
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            if (composeFilter.isNotBlank()) {
                                Text(
                                    "${shownPresets.size}/${composePresets.size}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = style.muted
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            composeNotice?.let { notice ->
                                Text(
                                    notice,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = style.muted.copy(alpha = 0.9f)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            ActionText(
                                "+ SAVE",
                                style,
                                onClick = {
                                    focusManager.clearFocus()
                                    saveCurrent()
                                },
                                color = if (canSave) style.accent else style.muted.copy(alpha = 0.55f)
                            )
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = composeMax),
                            state = composeListState,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when {
                                composePresets.isEmpty() -> item {
                                    EmptyTerminal(
                                        style,
                                        48.dp,
                                        hint = "// pick link + action, then [ + SAVE ]",
                                        mainText = "> no compose saved"
                                    )
                                }

                                shownPresets.isEmpty() -> item { NoMatch(style, composeFilter) }

                                else -> items(shownPresets.size) { index ->
                                    val preset = shownPresets[index]
                                    ComposePresetRow(
                                        index = index + 1,
                                        preset = preset,
                                        style = style,
                                        onClick = {
                                            focusManager.clearFocus()
                                            restore(preset)
                                        },
                                        onDelete = {
                                            composeNotice = if (TalkingShellSettings.removeComposePreset(preset.id)) {
                                                "// removed"
                                            } else {
                                                "// remove failed · see idea.log"
                                            }
                                            composeActionTick++
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (agentMode) {
                // 模型模式：中间是模型交互区，命令与执行结果在左边编辑区的 Agent 标签页
                AgentConsole(
                    modelName = selectedModel.name,
                    target = selectedConnection?.name.orEmpty(),
                    running = agentRunning,
                    steps = agentSteps,
                    status = agentStatus,
                    summary = runSummary,
                    style = style,
                    modifier = Modifier.weight(1f),
                )

                TerminalRule(style)

                // 底部输入区：target 与 action（问题）都贴着内容区底部
                targetRow()
                actionRow()
            } else {
                // 余量空间放在 compose 与底部输入区之间：links 与 compose 保持紧邻，输入框仍贴底
                Spacer(Modifier.weight(1f))

                // 底部输入区：两个输入框都贴着内容区底部
                TerminalRule(style)

                targetRow()
                actionRow()
            }
        }
    }
}

/** 条目数量超过这个值才在区块标题行里显示过滤框，避免列表很短时也多一个输入位。 */
private const val FILTER_THRESHOLD = 8

/**
 * 区块标题行里的过滤框：`/ filter________`。
 *
 * 回车不提交任何动作（只是过滤），空内容即不过滤。
 */
@Composable
private fun SectionFilter(
    value: String,
    onValueChange: (String) -> Unit,
    style: Style,
    modifier: Modifier = Modifier,
) {
    TerminalInputField(
        value = value,
        onValueChange = onValueChange,
        onSubmit = {},
        style = style,
        modifier = modifier,
        prefix = "/",
        placeholder = "filter",
        singleLine = true,
    )
}

/** 列表被过滤空时的占位行：`// no match for "xxx"`。 */
@Composable
private fun NoMatch(style: Style, query: String) {
    Text(
        "// no match for \"${query.trim()}\"",
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted.copy(alpha = 0.8f),
    )
}

/** 大小写不敏感的字段包含判断；[query] 为空视为不过滤。 */
private fun matchesFilter(query: String, vararg fields: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return fields.any { it.contains(needle, ignoreCase = true) }
}
