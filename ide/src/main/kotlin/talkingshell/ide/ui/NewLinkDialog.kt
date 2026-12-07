package talkingshell.ide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.model.NewLinkDraft
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * 新建连接表单：目前只收主机地址、用户名、密码、端口四项。
 *
 * 校验与转换都在 core 的 [NewLinkDraft] 里，UI 只负责收集字符串；
 * 端口默认值取设置里的 `defaultPort`。
 */
@OptIn(ExperimentalJewelApi::class)
class NewLinkDialog(project: Project) : DialogWrapper(project) {

    private val hostFocus = FocusRequester()
    private val userFocus = FocusRequester()
    private val passwordFocus = FocusRequester()
    private val portFocus = FocusRequester()

    private var host by mutableStateOf("")
    private var user by mutableStateOf("")
    private var password by mutableStateOf("")
    private var port by mutableStateOf(TalkingShellSettings.defaultPort.toString())

    init {
        title = "新建连接"
        setOKButtonText("创建")
        init()
        // 打开即把焦点放到第一个字段
        ApplicationManager.getApplication()?.invokeLater {
            runCatching { hostFocus.requestFocus() }
        }
    }

    /** 不要平台自带的 Cancel/创建 按钮：底部已经用 `[ CANCEL ] [ CREATE ]` 承载。 */
    override fun createActions(): Array<Action> = emptyArray()

    override fun createCenterPanel(): JComponent = JewelToolWindowComposePanel {
        NewLinkContent(
            style = terminalStyle(),
            host = host,
            user = user,
            password = password,
            port = port,
            onHostChange = { host = it },
            onUserChange = { user = it },
            onPasswordChange = { password = it },
            onPortChange = { input -> port = input.filter { it.isDigit() }.take(5) },
            hostFocus = hostFocus,
            userFocus = userFocus,
            passwordFocus = passwordFocus,
            portFocus = portFocus,
            onCreate = { doOKAction() },
            onCancel = { doCancelAction() }
        )
    }.apply {
        preferredSize = Dimension(540, 330)
    }

    override fun doOKAction() {
        val draft = draft()
        draft.errorOrNull()?.let { message ->
            setErrorText(message)
            return
        }
        ConnectionsUiState.addLink(draft)
        super.doOKAction()
    }

    private fun draft() = NewLinkDraft(host = host, user = user, password = password, port = port)
}

@Composable
private fun NewLinkContent(
    style: Style,
    host: String,
    user: String,
    password: String,
    port: String,
    onHostChange: (String) -> Unit,
    onUserChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    hostFocus: FocusRequester,
    userFocus: FocusRequester,
    passwordFocus: FocusRequester,
    portFocus: FocusRequester,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .terminalBackdrop(style)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        "[ NEW LINK ]",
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
                    "ssh · host / user / password / port",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
            }
        }

        TerminalRule(style)

        FormRow(
            label = "host",
            value = host,
            onValueChange = onHostChange,
            focusRequester = hostFocus,
            onSubmit = { userFocus.requestFocus() },
            style = style,
            placeholder = "主机地址，如 10.0.0.12"
        )
        FormRow(
            label = "user",
            value = user,
            onValueChange = onUserChange,
            focusRequester = userFocus,
            onSubmit = { passwordFocus.requestFocus() },
            style = style,
            placeholder = "用户名，如 root"
        )
        FormRow(
            label = "password",
            value = password,
            onValueChange = onPasswordChange,
            focusRequester = passwordFocus,
            onSubmit = { portFocus.requestFocus() },
            style = style,
            placeholder = "密码",
            visualTransformation = PasswordVisualTransformation()
        )
        FormRow(
            label = "port",
            value = port,
            onValueChange = onPortChange,
            focusRequester = portFocus,
            onSubmit = onCreate,
            style = style,
            placeholder = TalkingShellSettings.DEFAULT_PORT.toString()
        )

        Spacer(Modifier.weight(1f))

        TerminalRule(style)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "> enter jumps to next field",
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted
            )
            ActionText("CANCEL", style, onClick = onCancel, color = style.muted)
            Spacer(Modifier.width(6.dp))
            ActionText("CREATE", style, onClick = onCreate)
        }
    }
}

@Composable
private fun FormRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
    style: Style,
    placeholder: String,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        FieldLabel(label, style, width = 76.dp)
        TerminalInputField(
            value = value,
            onValueChange = onValueChange,
            onSubmit = { onSubmit() },
            style = style,
            modifier = Modifier.weight(1f),
            placeholder = placeholder,
            maxHeight = 32.dp,
            singleLine = true,
            visualTransformation = visualTransformation,
            fieldModifier = Modifier.focusRequester(focusRequester)
        )
    }
}
