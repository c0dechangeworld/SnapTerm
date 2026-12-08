package talkingshell.ide.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * 连接管理弹窗：Compose 内容挂在 DialogWrapper 上，视觉与工具窗口共用终端风格。
 *
 * 数据来自 [ConnectionsUiState]（core 仓储的适配层），本类只负责渲染与交互。
 */
@OptIn(ExperimentalJewelApi::class)
class ConnectionManagerDialog(project: Project) : DialogWrapper(project) {

    private val ownerProject = project

    init {
        title = "连接管理"
        init()
    }

    /** 不用平台自带的蓝色圆角按钮：关闭动作放在内容底部的 [ CLOSE ] 上。 */
    override fun createActions(): Array<Action> = emptyArray()

    override fun createCenterPanel(): JComponent = JewelToolWindowComposePanel {
        ConnectionManagerContent(
            onNewLink = { NewLinkDialog(ownerProject).show() },
            onClose = { doOKAction() }
        )
    }.apply {
        preferredSize = Dimension(620, 430)
    }
}

@Composable
private fun ConnectionManagerContent(onNewLink: () -> Unit, onClose: () -> Unit) {
    val style = terminalStyle()
    val connections = ConnectionsUiState.connections

    Column(
        modifier = Modifier
            .fillMaxSize()
            .terminalBackdrop(style)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PromptBadge(style, size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "[ CONNECTION MANAGER ]",
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = style.primary
                    )
                    Spacer(Modifier.width(5.dp))
                    BlinkingCursor(style)
                }
                Text(
                    "registry · ${connections.count { it.online }}/${connections.size} up",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
            }
            ActionText("+ NEW LINK", style, onClick = onNewLink)
        }

        TerminalRule(style)

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (connections.isEmpty()) {
                EmptyTerminal(style, 130.dp)
            } else {
                connections.toList().forEachIndexed { index, connection ->
                    ConnectionRow(
                        index = index + 1,
                        connection = connection,
                        style = style,
                        onDelete = { ConnectionsUiState.remove(connection) }
                    )
                }
            }
        }

        TerminalRule(style)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "> total: ${connections.size}",
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted
            )
            ActionText("+ NEW LINK", style, onClick = onNewLink)
            Spacer(Modifier.width(8.dp))
            ActionText("CLOSE", style, onClick = onClose)
        }
    }
}
