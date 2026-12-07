package com.example.snapterm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.IconButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

internal val AccentCyan = Color(0xFF22D3EE)
internal val AccentViolet = Color(0xFF818CF8)
internal val AccentGreen = Color(0xFF34D399)

/** 深色/浅色两套视觉参数，其余组件都只依赖这个接口。 */
internal interface Palette {
    val isDark: Boolean
    val background: Brush
    val card: Color
    val muted: Color
    val dividerEnd: Color
    val idleBorder: Color
    val onlineBorder: Color

    fun cardBorderFor(online: Boolean): Color = if (online) onlineBorder else idleBorder
}

internal object DarkPalette : Palette {
    override val isDark = true
    override val background = Brush.linearGradient(listOf(Color(0xFF0C0F16), Color(0xFF151B26)))
    override val card = Color(0xFF171E2A)
    override val muted = Color(0xFF8B98AA)
    override val dividerEnd = Color(0x000C0F16)
    override val idleBorder = Color(0xFF2A3444)
    override val onlineBorder = AccentCyan.copy(alpha = 0.40f)
}

internal object LightPalette : Palette {
    override val isDark = false
    override val background = Brush.linearGradient(listOf(Color(0xFFF7F9FC), Color(0xFFE9EEF6)))
    override val card = Color(0xFFFFFFFF)
    override val muted = Color(0xFF64707F)
    override val dividerEnd = Color(0x00E9EEF6)
    override val idleBorder = Color(0xFFD9E1EC)
    override val onlineBorder = AccentCyan.copy(alpha = 0.60f)
}

@Composable
internal fun snapTermPalette(): Palette = if (JewelTheme.isDark) DarkPalette else LightPalette

/** 渐变圆角方块 + 白色图标，作为界面的视觉锚点。 */
@Composable
internal fun GradientIconBadge(size: Dp = 36.dp, radius: Dp = 10.dp, contentDescription: String? = null) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(Brush.linearGradient(listOf(AccentCyan, AccentViolet))),
        contentAlignment = Alignment.Center
    ) {
        Icon(AllIconsKeys.General.Web, contentDescription = contentDescription, tint = Color.White)
    }
}

/** 青紫渐变的细分隔线（末端渐隐）。 */
@Composable
internal fun GradientDivider(palette: Palette) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Brush.horizontalGradient(listOf(AccentCyan, AccentViolet, palette.dividerEnd)))
    )
}

@Composable
internal fun StatusBadge(text: String, palette: Palette) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(AccentGreen.copy(alpha = if (palette.isDark) 0.14f else 0.12f))
            .border(1.dp, AccentGreen.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(AccentGreen))
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 11.sp, color = AccentGreen)
    }
}

@Composable
internal fun ProtocolTag(protocol: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(AccentViolet.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(protocol, fontSize = 11.sp, color = AccentViolet)
    }
}

/** 连接卡片；[onDelete] 为 null 时是只读展示（工具窗口概览用）。 */
@Composable
internal fun ConnectionCard(
    item: ConnectionItem,
    palette: Palette,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.card)
            .border(1.dp, palette.cardBorderFor(item.online), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (item.online) AccentCyan else palette.muted)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(
                item.host,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = palette.muted
            )
        }
        ProtocolTag(item.protocol)
        if (onDelete != null) {
            Spacer(Modifier.width(10.dp))
            IconButton(onClick = onDelete) {
                Icon(AllIconsKeys.General.Delete, contentDescription = "删除连接")
            }
        }
    }
}

@Composable
internal fun EmptyConnections(palette: Palette, height: Dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.card)
            .border(1.dp, palette.cardBorderFor(false), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("暂无连接", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("点击右上角进入连接管理", fontSize = 12.sp, color = palette.muted)
        }
    }
}
