package talkingshell.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.VisualTransformation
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
) {
    val submit = {
        // 单行表单字段允许空内容回车（用于跳到下一个字段），多行输入则空内容不提交
        if (singleLine) {
            onSubmit(value.trim())
        } else if (value.isNotBlank()) {
            onSubmit(value.trim())
        }
    }

    // macOS 的 JDK 输入法实现在“组词未提交时文本框被移除”会抛 NPE（CInputMethod），
    // 移除前先把焦点挪走，尽量让它先结束组词。
    val focusManager = LocalFocusManager.current
    DisposableEffect(Unit) {
        onDispose { runCatching { focusManager.clearFocus(force = true) } }
    }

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
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent
        )
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            visualTransformation = visualTransformation,
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = style.primary
            ),
            cursorBrush = SolidColor(style.accent),
            modifier = Modifier
                .weight(1f)
                .then(if (singleLine) Modifier else Modifier.heightIn(max = maxHeight))
                .then(fieldModifier)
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
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = style.muted.copy(alpha = 0.6f)
                        )
                    }
                    innerTextField()
                }
            }
        )
    }
}
