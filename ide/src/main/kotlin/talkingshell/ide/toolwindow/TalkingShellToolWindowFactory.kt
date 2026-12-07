package talkingshell.ide.toolwindow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol
import talkingshell.core.skill.SkillCatalog
import talkingshell.ide.actions.OpenSettingsAction
import talkingshell.ide.ops.OpsPanelOpener
import talkingshell.ide.terminal.TerminalSessionRunner
import talkingshell.ide.ui.ActionText
import talkingshell.ide.ui.BlinkingCursor
import talkingshell.ide.ui.ConnectionManagerDialog
import talkingshell.ide.ui.ConnectionRow
import talkingshell.ide.ui.ConnectionsUiState
import talkingshell.ide.ui.EmptyTerminal
import talkingshell.ide.ui.FieldLabel
import talkingshell.ide.ui.NewLinkDialog
import talkingshell.ide.ui.PromptBadge
import talkingshell.ide.ui.SectionLabel
import talkingshell.ide.ui.SkillRow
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
 * 布局是“目标 → 操作”的两段式输入：
 * 上方输入目标连接（也可点列表快速选中），下方输入具体操作（命令、技能或对话内容），
 * 回车即把操作送进对应连接的终端标签页。
 */
@OptIn(ExperimentalJewelApi::class)
class TalkingShellToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = SimpleToolWindowPanel(false, false)

        panel.setContent(JewelToolWindowComposePanel {
            TalkingShellContent(
                onOpenLinks = { ConnectionManagerDialog(project).show() },
                onNewLink = { NewLinkDialog(project).show() },
                onRunAction = { target, action ->
                    val skill = SkillCatalog.resolve(action)
                    if (skill?.id == SkillCatalog.ID_OPS_PANEL) {
                        // 技能：在编辑区打开运维面板，不需要终端会话
                        OpsPanelOpener.open(project, target)
                    } else {
                        // 已存连接按协议登录；手输的未知目标退化成该主机的本地 shell 会话
                        val connection = ConnectionsUiState.findByTarget(target)
                            ?: Connection(
                                id = "adhoc-${target.hashCode()}",
                                name = target,
                                user = "",
                                host = target,
                                port = TalkingShellSettings.defaultPort,
                                protocol = ConnectionProtocol.LOCAL
                            )
                        TerminalSessionRunner.open(project, connection, target.trim(), action)
                    }
                }
            )
        })

        // 平台标题栏（含 options 按钮的那一行）右侧的设置按钮
        toolWindow.setTitleActions(listOf(OpenSettingsAction()))

        val content = ContentFactory.getInstance().createContent(panel, null, false)
        toolWindow.contentManager.addContent(content)
    }

    @Composable
    private fun TalkingShellContent(
        onOpenLinks: () -> Unit,
        onNewLink: () -> Unit,
        onRunAction: (target: String, action: String) -> Unit,
    ) {
        val style = terminalStyle()
        val connections = ConnectionsUiState.connections
        var target by remember { mutableStateOf("") }
        var action by remember { mutableStateOf("") }
        // target 必填：为空时点 RUN 只提示，不打开会话
        var targetMissing by remember { mutableStateOf(false) }
        val canRun = target.isNotBlank()

        val focusManager = LocalFocusManager.current
        val submit = {
            if (canRun) {
                val targetValue = target.trim()
                val actionValue = action.trim()
                action = ""
                targetMissing = false

                // 先交出焦点，再等一个事件循环去开标签页：
                // macOS 输入法在焦点切换的同时还会向旧组件查询文本，顺序颠倒会触发 JDK 的 CInputMethod NPE。
                focusManager.clearFocus()
                ApplicationManager.getApplication().invokeLater {
                    onRunAction(targetValue, actionValue)
                }
            } else {
                targetMissing = true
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
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = style.primary
                        )
                        Spacer(Modifier.width(5.dp))
                        BlinkingCursor(style, width = 6.dp, height = 11.dp)
                    }
                    Text(
                        "terminal link workbench",
                        fontSize = 10.sp,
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

            // 技能区：点击把命令填进底部“操作”输入框
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionLabel("skills", style)
                Spacer(Modifier.weight(1f))
                Text(
                    "${SkillCatalog.skills.size} available",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SkillCatalog.skills.forEachIndexed { index, skill ->
                    SkillRow(
                        index = index + 1,
                        skill = skill,
                        style = style,
                        selected = action.trim().equals(skill.command, ignoreCase = true),
                        onClick = { action = skill.command }
                    )
                }
            }

            TerminalRule(style)

            // 连接列表：点击即填入底部“目标连接”输入框
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionLabel("links", style)
                Spacer(Modifier.weight(1f))
                Text(
                    "${connections.count { it.online }}/${connections.size} up",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.accent
                )
            }

            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (connections.isEmpty()) {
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
                } else {
                    connections.toList().forEachIndexed { index, connection ->
                        val selected = target.trim() == connection.name || target.trim() == connection.endpoint
                        ConnectionRow(
                            index = index + 1,
                            connection = connection,
                            style = style,
                            selected = selected,
                            onClick = {
                                target = connection.name
                                targetMissing = false
                            }
                        )
                    }
                }
            }

            // 底部输入区：两个输入框都贴着内容区底部
            TerminalRule(style)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                FieldLabel("target", style)
                TerminalInputField(
                    value = target,
                    onValueChange = {
                        target = it
                        if (it.isNotBlank()) targetMissing = false
                    },
                    onSubmit = { submit() },
                    style = style,
                    modifier = Modifier.weight(1f),
                    placeholder = "必填 · 目标连接，如 prod-web-01",
                    maxHeight = 64.dp
                )
                if (targetMissing && target.isBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "! target required",
                        modifier = Modifier.align(Alignment.CenterVertically),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.danger
                    )
                }
            }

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
                    placeholder = "可选 · 登录后执行的首条命令，留空则直接进入交互会话",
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
    }
}
