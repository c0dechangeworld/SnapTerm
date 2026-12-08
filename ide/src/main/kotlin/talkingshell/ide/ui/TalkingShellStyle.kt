package talkingshell.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.ui.JBColor
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.model.ComposePreset
import talkingshell.core.model.Connection
import talkingshell.core.model.ModelProfile
import talkingshell.core.model.Skill
import java.awt.Cursor
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JLabel

/**
 * 视觉基调：磷光终端（CRT）。
 *
 * 等宽字体、直角边框、扫描线、`[ ]` / `▸` / `>` 这类终端语法，
 * 状态用文字 ONLINE/OFFLINE 表达而不是彩色胶囊，尽量避开通用仪表盘观感。
 */
internal interface Style {
    val isDark: Boolean
    val background: Color
    val surface: Color
    val border: Color
    val primary: Color
    val muted: Color
    val accent: Color
    val danger: Color
}

internal object PhosphorDark : Style {
    override val isDark = true
    override val background = Color(0xFF05080A)
    override val surface = Color(0xFF0A1210)
    override val border = Color(0xFF1C3529)
    override val primary = Color(0xFFD6FFE4)
    override val muted = Color(0xFF5C7A68)
    override val accent = Color(0xFF3DF08A)
    override val danger = Color(0xFFFF6B5E)
}

internal object PaperLight : Style {
    override val isDark = false
    override val background = Color(0xFFF9F8F3)
    override val surface = Color(0xFFFFFFFF)
    override val border = Color(0xFFC9D6C6)
    override val primary = Color(0xFF101C15)
    override val muted = Color(0xFF5F6E60)
    override val accent = Color(0xFF0B7A3B)
    override val danger = Color(0xFFB83A2C)
}

@Composable
internal fun terminalStyle(): Style = when (TalkingShellSettings.theme) {
    ThemeMode.Auto -> if (JewelTheme.isDark) PhosphorDark else PaperLight
    ThemeMode.Dark -> PhosphorDark
    ThemeMode.Light -> PaperLight
}

/** 与 [terminalStyle] 同一套配色，但可在 Compose 之外（Swing 编辑器标签页）使用。 */
internal fun currentStyle(): Style = when (TalkingShellSettings.theme) {
    ThemeMode.Auto -> if (JBColor.isBright()) PaperLight else PhosphorDark
    ThemeMode.Dark -> PhosphorDark
    ThemeMode.Light -> PaperLight
}

/** 内容区统一底色 + 扫描线（扫描线在设置里可关，浅色主题下始终不画）。 */
@Composable
internal fun Modifier.terminalBackdrop(style: Style): Modifier = this
    .background(style.background)
    .scanlines(
        if (style.isDark && TalkingShellSettings.scanlines) style.accent.copy(alpha = 0.035f)
        else Color.Transparent
    )

/** 细横线替代圆角分隔条，两端各带一个 `+` 记号。 */
@Composable
internal fun TerminalRule(style: Style) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("+", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = style.accent.copy(alpha = 0.7f))
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp)
                .height(1.dp)
                .background(style.border)
        )
        Text("+", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = style.accent.copy(alpha = 0.7f))
    }
}

/** 区块标题：`▸ LINKS`。 */
@Composable
internal fun SectionLabel(text: String, style: Style) {
    Text(
        "▸ ${text.uppercase()}",
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted,
        letterSpacing = 1.5.sp
    )
}

/**
 * 可折叠区块的标题行：`▸ TARGET  prod-web-01`，点击整行展开/收起。
 *
 * [summary] 是收起状态下要留在标题上的当前值（目标名、模型名等），
 * 让折叠后仍能看出这一块现在是什么状态；[onToggle] 为 null 时只是普通标题，不可点。
 *
 * 标题默认占满整行；同一行还要放别的元素时，调用方用 [modifier] 传 weight 限宽。
 */
@Composable
internal fun CollapsibleLabel(
    text: String,
    style: Style,
    expanded: Boolean,
    onToggle: (() -> Unit)? = null,
    summary: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onToggle != null) {
            Text(
                if (expanded) "▾" else "▸",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text.uppercase(),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted,
            letterSpacing = 1.5.sp
        )
        if (!summary.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                summary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = style.accent.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 输入框左侧的定宽字段名，保证多个输入框左对齐。 */
@Composable
internal fun FieldLabel(text: String, style: Style, width: Dp = 56.dp) {
    Text(
        text,
        modifier = Modifier.width(width).padding(end = 6.dp, top = 2.dp),
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted,
        letterSpacing = 1.sp
    )
}

/** 终端风格的动作入口：`[ + NEW LINK ]`。 */
@Composable
internal fun ActionText(
    label: String,
    style: Style,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = style.accent,
) {
    Text(
        "[ $label ]",
        modifier = modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        color = color
    )
}

/**
 * 闪烁的方块光标。
 *
 * 用“每 600ms 切一次可见性”的离散闪烁，而不是无限位移动画：
 * 位移动画会每帧写 state，导致所在的 Compose 面板持续重组/重绘（含扫描线全屏绘制），
 * 在 IDE 里表现为常驻的 EDT 占用，输入发卡。
 */
@Composable
internal fun BlinkingCursor(style: Style, width: Dp = 7.dp, height: Dp = 15.dp) {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(600)
            visible = !visible
        }
    }
    Box(
        Modifier
            .width(width)
            .height(height)
            .background(style.accent.copy(alpha = if (visible) 1f else 0.15f))
    )
}

/** 终端 logo：`>_` 方块。 */
@Composable
internal fun PromptBadge(style: Style, size: Dp = 28.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .border(1.dp, style.accent.copy(alpha = 0.8f), RectangleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(">_", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = style.accent)
    }
}

/** 极淡的水平扫描线，仅在深色主题下叠加。 */
internal fun Modifier.scanlines(color: Color, step: Dp = 4.dp): Modifier = drawBehind {
    if (color.alpha <= 0f) return@drawBehind
    val stepPx = step.toPx().coerceAtLeast(1f)
    var y = 0f
    while (y < size.height) {
        drawLine(color, Offset(0f, y), Offset(size.width, y), 1f)
        y += stepPx
    }
}

/**
 * 一行连接：`01 ● ONLINE  prod-web-01  [root@10.0.0.12:22]  #SSH  [x]`
 *
 * [onDelete] 为 null 时是只读展示（工具窗口概览用）。
 */
@Composable
internal fun ConnectionRow(
    index: Int,
    connection: Connection,
    style: Style,
    selected: Boolean = false,
    onDelete: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) style.accent.copy(alpha = 0.07f) else style.surface)
            // 未选中一律用普通边框：在线状态由 ● ONLINE 文字表达，避免取消选中后边框仍发亮
            .border(1.dp, if (selected) style.accent else style.border, RectangleShape)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick
                ) else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (selected) "»" else index.toString().padStart(2, '0'),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = if (selected) style.accent else style.muted
        )
        Spacer(Modifier.width(10.dp))
        Text(
            if (connection.online) "● ONLINE " else "○ OFFLINE",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = if (connection.online) style.accent else style.muted
        )
        Spacer(Modifier.width(12.dp))
        // 只保留名称一行（名称本身就是 user@host），并居中显示
        Text(
            connection.name,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = style.primary
        )
        Text(
            "#${connection.protocol.name}",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent.copy(alpha = 0.85f)
        )
        if (onDelete != null) {
            Spacer(Modifier.width(6.dp))
            ActionText("x", style, onClick = onDelete, color = style.danger)
        }
    }
}

/** 技能行：`» 运维面板            /ops`，点击把命令填进操作输入框。 */
@Composable
internal fun SkillRow(
    index: Int,
    skill: Skill,
    style: Style,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) style.accent.copy(alpha = 0.07f) else style.surface)
            .border(1.dp, if (selected) style.accent else style.border, RectangleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (selected) "»" else index.toString().padStart(2, '0'),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = if (selected) style.accent else style.muted
        )
        Spacer(Modifier.width(10.dp))
        Text(
            skill.name,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = style.primary
        )
        Spacer(Modifier.weight(1f))
        Text(
            skill.command,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent.copy(alpha = 0.85f)
        )
    }
}

/**
 * 模型动作行：`» work-gpt   @work-gpt   READY`，点击把 `@模型名` 填入操作输入框。
 *
 * [selected] 控制选中时的亮边框；[active] 只是全局默认模型标记，不参与选中态，
 * 否则取消选中后（active 仍是该模型）行会一直亮着。
 */
@Composable
internal fun ModelActionRow(
    index: Int,
    profile: ModelProfile,
    style: Style,
    selected: Boolean,
    active: Boolean,
    ready: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) style.accent.copy(alpha = 0.07f) else style.surface)
            .border(1.dp, if (selected) style.accent else style.border, RectangleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (selected) "»" else index.toString().padStart(2, '0'),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = if (selected) style.accent else style.muted
        )
        Spacer(Modifier.width(10.dp))
        Text(
            profile.name.ifBlank { "(unnamed)" },
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = style.primary
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "@${profile.name.ifBlank { "?" }}",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent.copy(alpha = 0.85f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (active) "[ ACTIVE ]" else if (ready) "READY" else "UNSET",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = if (active || ready) style.accent.copy(alpha = 0.85f) else style.muted
        )
    }
}

/** compose 分区的一行：`01  prod-web-01  →  @work-gpt 检查磁盘  [ x ]`，点击把组合填回输入框。 */
@Composable
internal fun ComposePresetRow(
    index: Int,
    preset: ComposePreset,
    style: Style,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(style.surface)
            .border(1.dp, style.border, RectangleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            index.toString().padStart(2, '0'),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted
        )
        Spacer(Modifier.width(10.dp))
        Text(
            preset.targetLabel,
            modifier = Modifier.weight(1f),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = style.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "→",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent
        )
        Spacer(Modifier.width(8.dp))
        Text(
            preset.actionLabel,
            modifier = Modifier.weight(1f),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(6.dp))
        ActionText("x", style, onClick = onDelete, color = style.danger)
    }
}

/**
 * 空列表占位框。
 *
 * 传了 [onClick] 时整块可点（首页用它打开「新建连接」表单），
 * 悬停时边框点亮、光标变手型，暗示这块区域是入口而不是纯文本。
 *
 * [mainText] 是占位框的主描述，各区块自己给（links / compose 用的不是同一句）；
 * [hint] 是次级提示，不传时按有无点击入口给默认文案。
 *
 * [height] 是最小高度：内容（两行文字 + 内边距）更高时框跟着长，避免第二行被裁掉半行。
 */
@Composable
internal fun EmptyTerminal(
    style: Style,
    height: Dp,
    onClick: (() -> Unit)? = null,
    hint: String? = null,
    mainText: String = "> no links registered",
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val active = onClick != null && hovered
    val hintText = hint ?: if (onClick != null) "// click here" else "// add one from [ LINKS ]"

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .background(if (active) style.accent.copy(alpha = 0.05f) else Color.Transparent)
            .border(
                1.dp,
                if (active) style.accent.copy(alpha = 0.7f) else style.border,
                RectangleShape
            )
            .then(
                if (onClick != null) {
                    Modifier
                        .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                }
            )
            .padding(12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                mainText,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted
            )
            Text(
                hintText,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = if (onClick != null) style.accent.copy(alpha = 0.8f) else style.muted.copy(alpha = 0.7f)
            )
        }
    }
}

/**
 * Compose 主题色转 Swing 颜色。
 *
 * 编辑器里的只读输出面板、密码弹窗都是 Swing 自绘，靠这个保持与 Compose 界面同一套调色板。
 */
internal fun Color.toAwt(): java.awt.Color = java.awt.Color(toArgb(), true)

/**
 * Swing 面板里的终端风格按钮：`[ LABEL ]`，与 Compose 的 [ActionText] 同一套语法。
 *
 * 不用 JButton：IDE 的按钮 LAF 会强制画成蓝色圆角胶囊，与磷光终端风格冲突。
 * 这里用自绘 JLabel，等宽字体、荧光色、直角留白，点击交给 [onClick]。
 */
internal fun terminalAction(
    label: String,
    style: Style,
    color: Color = style.accent,
    onClick: () -> Unit,
): JComponent = JLabel("[ $label ]").apply {
    font = Font(Font.MONOSPACED, Font.PLAIN, 11)
    foreground = color.toAwt()
    background = style.background.toAwt()
    isOpaque = true
    border = BorderFactory.createEmptyBorder(4, 6, 4, 6)
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    addMouseListener(object : MouseAdapter() {
        override fun mouseClicked(event: MouseEvent?) {
            if (event?.button == MouseEvent.BUTTON1) onClick()
        }
    })
}
