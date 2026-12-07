package com.example.snapterm.ui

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
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.Text
import java.awt.Dimension
import javax.swing.JComponent

/**
 * 连接管理弹窗：Compose 内容挂在 DialogWrapper 上，视觉与工具窗口保持一致。
 */
@OptIn(ExperimentalJewelApi::class)
class ConnectionManagerDialog(project: Project) : DialogWrapper(project) {

    init {
        title = "连接管理"
        setOKButtonText("关闭")
        init()
    }

    override fun createActions() = arrayOf(okAction)

    override fun createCenterPanel(): JComponent = JewelToolWindowComposePanel {
        ConnectionManagerContent()
    }.apply {
        preferredSize = Dimension(560, 420)
    }
}

@Composable
private fun ConnectionManagerContent() {
    val palette = snapTermPalette()
    val connections = ConnectionStore.connections

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Header(connections.count { it.online }, connections.size, palette)
        GradientDivider(palette)

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (connections.isEmpty()) {
                EmptyConnections(palette, 160.dp)
            } else {
                connections.toList().forEach { item ->
                    ConnectionCard(
                        item = item,
                        palette = palette,
                        onDelete = { ConnectionStore.remove(item) }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "共 ${connections.size} 个连接",
                modifier = Modifier.weight(1f),
                fontSize = 12.sp,
                color = palette.muted
            )
            DefaultButton(onClick = { ConnectionStore.add() }) {
                Text("新建连接")
            }
        }
    }
}

@Composable
private fun Header(onlineCount: Int, total: Int, palette: Palette) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GradientIconBadge(size = 40.dp, radius = 12.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("连接管理", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text("集中管理终端连接、协议与在线状态", fontSize = 12.sp, color = palette.muted)
        }
        StatusBadge("$onlineCount / $total 在线", palette)
    }
}
