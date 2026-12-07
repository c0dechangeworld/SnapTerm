package com.example.snapterm.toolwindow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.platform.compose.JBComposePanel
import com.intellij.ui.content.ContentFactory
import org.jetbrains.jewel.bridge.theme.SwingBridgeTheme
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text

/**
 * 工具窗口内容改为 Compose 实现：
 * JBComposePanel 把 Compose 内容包装成 JComponent 塞进 SimpleToolWindowPanel，
 * SwingBridgeTheme 让 Compose 控件沿用 IDE 当前 LAF 的颜色与字体。
 */
@OptIn(ExperimentalJewelApi::class)
class SnapTermToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = SimpleToolWindowPanel(true, true)
        val actionManager = ActionManager.getInstance()
        val runCommandAction = actionManager.getAction(RUN_COMMAND_ACTION_ID)

        if (runCommandAction != null) {
            val toolbar = actionManager.createActionToolbar(
                "SnapTerm.Toolbar",
                DefaultActionGroup(runCommandAction),
                true
            )
            toolbar.targetComponent = panel
            panel.toolbar = toolbar.component
        }

        panel.setContent(JBComposePanel {
            SwingBridgeTheme {
                SnapTermDescription()
            }
        })

        val content = ContentFactory.getInstance().createContent(panel, null, false)
        toolWindow.contentManager.addContent(content)
    }

    @Composable
    private fun SnapTermDescription() {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("SnapTerm", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("在内置终端的新标签页中执行预设命令。\n点击上方工具栏的“执行命令”开始。")
        }
    }

    private companion object {
        const val RUN_COMMAND_ACTION_ID = "SnapTerm.RunCommand"
    }
}
