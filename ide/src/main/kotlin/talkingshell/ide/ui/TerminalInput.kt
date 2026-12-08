package talkingshell.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.jewel.ui.component.Text

/**
 * 终端风格输入框：
 * `> command_` —— 直角边框、等宽字体、荧光绿光标。
 *
 * - [singleLine] = false（默认）：多行，高度随内容自适应，超过 [maxHeight] 后内部滚动，Enter 提交、Shift+Enter 换行。
 * - [singleLine] = true：单行表单字段，Enter 直接触发 [onSubmit]。
 * - [tokens] 非空时作为不可编辑的显示层前缀：首行文字紧跟其后，换行后从输入区左侧开始；每个 token 可整块移除。
 *   工具窗口的 target / action 都只放一个 token，组件本身仍允许多个。
 */
@Composable
internal fun TerminalInputField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    style: Style,
    modifier: Modifier = Modifier,
    prefix: String = ">",
    placeholder: String = "type a command, enter to run",
    maxHeight: Dp = 96.dp,
    singleLine: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    fieldModifier: Modifier = Modifier,
    tokens: List<String> = emptyList(),
    onRemoveToken: (Int) -> Unit = {},
) {
    val submit = {
        // 单行表单字段允许空内容回车；多行时只有选中 token 或输入非空才提交
        if (singleLine || value.isNotBlank() || tokens.isNotEmpty()) {
            onSubmit(value.trim())
        }
    }

    // macOS 的 JDK 输入法实现在“组词未提交时文本框被移除”会抛 NPE（CInputMethod），
    // 移除前先把焦点挪走，尽量让它先结束组词。
    val focusManager = LocalFocusManager.current
    DisposableEffect(Unit) {
        onDispose { runCatching { focusManager.clearFocus(force = true) } }
    }

    val inputStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        color = style.primary,
    )
    val tokenLabels = tokens.map(::tokenLabel)
    val prefixText = tokenLabels.joinToString("")
    val effectiveTransformation =
        if (prefixText.isNotEmpty()) TokenVisualTransformation(prefixText, style) else visualTransformation

    val textMeasurer = rememberTextMeasurer()
    val tokenWidths = tokenLabels.map { label ->
        with(LocalDensity.current) {
            textMeasurer.measure(label, inputStyle.copy(fontWeight = FontWeight.SemiBold)).size.width.toDp()
        }
    }
    val tokenHeight = tokenLabels.firstOrNull()?.let { label ->
        with(LocalDensity.current) {
            textMeasurer.measure(label, inputStyle.copy(fontWeight = FontWeight.SemiBold)).size.height.toDp()
        }
    } ?: 20.dp
    val prefixWidth = tokenWidths.fold(0.dp) { total, width -> total + width }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(style.surface)
            .border(1.dp, style.border, RectangleShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            prefix,
            modifier = Modifier.padding(top = 1.dp),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .then(if (singleLine) Modifier else Modifier.heightIn(max = maxHeight))
                .then(fieldModifier)
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                visualTransformation = effectiveTransformation,
                textStyle = inputStyle,
                cursorBrush = SolidColor(style.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                        // 多行时 Shift+Enter 交给输入框换行；单行时 Enter 一律提交
                        val shouldSubmit = isEnter && event.type == KeyEventType.KeyDown &&
                            (singleLine || !event.isShiftPressed)
                        if (shouldSubmit) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                decorationBox = { innerTextField ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                placeholder,
                                modifier = if (prefixWidth > 0.dp) Modifier.padding(start = prefixWidth + 4.dp) else Modifier,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                color = style.muted.copy(alpha = 0.6f)
                            )
                        }
                        innerTextField()
                    }
                }
            )

            // 每个 token 有独立的点击区域；它们不在真实文本里，退格删不到，只能整块移除。
            var xOffset = 0.dp
            tokenWidths.forEachIndexed { index, width ->
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = xOffset)
                        .width(width)
                        .height(tokenHeight)
                        .clickable { onRemoveToken(index) }
                )
                xOffset += width
            }
        }
    }
}

private fun tokenLabel(token: String): String = "$token × "

/**
 * 把选中的 token 作为显示层前缀注入输入框。
 *
 * 它们只参与显示和光标偏移映射，不进入 [TerminalInputField] 的真实 value：
 * 首行文字紧跟最后一个 token，换行后从输入区左侧开始，因此不会浪费左侧空间。
 */
internal class TokenVisualTransformation(
    private val prefix: String,
    private val style: Style,
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val transformed = buildAnnotatedString {
            withStyle(
                SpanStyle(
                    background = style.accent.copy(alpha = 0.09f),
                    color = style.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            ) {
                append(prefix)
            }
            append(text)
        }
        return TransformedText(
            transformed,
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = prefix.length + offset

                override fun transformedToOriginal(offset: Int): Int =
                    (offset - prefix.length).coerceIn(0, text.length)
            },
        )
    }
}
