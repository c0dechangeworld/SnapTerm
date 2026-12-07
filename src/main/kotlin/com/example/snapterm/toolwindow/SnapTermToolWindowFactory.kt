package com.example.snapterm.toolwindow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.snapterm.actions.OpenSettingsAction
import com.example.snapterm.ui.AccentGreen
import com.example.snapterm.ui.ConnectionStore
import com.example.snapterm.ui.ConnectionManagerDialog
import com.example.snapterm.ui.ConnectionCard
import com.example.snapterm.ui.EmptyConnections
import com.example.snapterm.ui.GradientDivider
import com.example.snapterm.ui.GradientIconBadge
import com.example.snapterm.ui.snapTermPalette
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.IconButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * 工具窗口内容改为 Compose 实现：
 * JewelToolWindowComposePanel 把 Compose 内容包装成 JComponent 塞进 SimpleToolWindowPanel，
 * 内部已套用 SwingBridgeTheme，Compose 控件沿用 IDE 当前 LAF 的颜色与字体。
 *
 * 视觉与连接管理弹窗共用 [com.example.snapterm.ui.SnapTermStyle] 里的调色板与卡片组件。
 */
@OptIn(ExperimentalJewelApi::class)
class SnapTermToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = SimpleToolWindowPanel(false, false)

        panel.setContent(JewelToolWindowComposePanel {
            SnapTermContent(onManageConnections = { ConnectionManagerDialog(project).show() })
        })

        // 平台标题栏（含 options 按钮的那一行）右侧的设置按钮
        toolWindow.setTitleActions(listOf(OpenSettingsAction()))

        val content = ContentFactory.getInstance().createContent(panel, null, false)
        toolWindow.contentManager.addContent(content)
    }

    @Composable
    private fun SnapTermContent(onManageConnections: () -> Unit) {
        val palette = snapTermPalette()
        val connections = ConnectionStore.connections

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 顶部标题区：渐变徽标 + 标题 + 置顶的连接管理入口
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GradientIconBadge(size = 30.dp, radius = 9.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("SnapTerm", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("终端连接工作台", fontSize = 11.sp, color = palette.muted)
                }
                IconButton(onClick = onManageConnections) {
                    Icon(AllIconsKeys.General.Web, contentDescription = "连接管理")
                }
            }

            GradientDivider(palette)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "连接概览",
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    color = palette.muted
                )
                Text(
                    "${connections.count { it.online }} / ${connections.size} 在线",
                    fontSize = 11.sp,
                    color = AccentGreen
                )
            }

            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (connections.isEmpty()) {
                    EmptyConnections(palette, 140.dp)
                } else {
                    connections.toList().forEach { item ->
                        ConnectionCard(item = item, palette = palette)
                    }
                }
            }

            Text("点击右上角图标打开连接管理", fontSize = 11.sp, color = palette.muted)
        }
    }
}
