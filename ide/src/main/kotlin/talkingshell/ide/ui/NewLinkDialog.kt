package talkingshell.ide.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import talkingshell.core.model.ConnectionProtocol
import talkingshell.core.model.NewLinkDraft
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * 新建连接表单：SSH 收主机 / 用户名 / 密码 / 端口，本机只收一个可选名称。
 *
 * 校验与转换都在 core 的 [NewLinkDraft] 里，UI 只负责收集字符串与选择协议。
 */
@OptIn(ExperimentalJewelApi::class)
class NewLinkDialog(project: Project) : DialogWrapper(project) {

    private val hostFocus = FocusRequester()
    private val userFocus = FocusRequester()
    private val passwordFocus = FocusRequester()
    private val portFocus = FocusRequester()
    private val nameFocus = FocusRequester()

    private var protocol by mutableStateOf(ConnectionProtocol.SSH)
    private var host by mutableStateOf("")
    private var user by mutableStateOf("")
    private var password by mutableStateOf("")
    private var port by mutableStateOf(TalkingShellSettings.defaultPort.toString())
    private var name by mutableStateOf("")

    init {
        title = "新建连接"
        init()
        ApplicationManager.getApplication()?.invokeLater {
            runCatching { hostFocus.requestFocus() }
        }
    }

    /** 不要平台自带的 Cancel/创建按钮：底部已经用 `[ CANCEL ] [ CREATE ]` 承载。 */
    override fun createActions(): Array<Action> = emptyArray()

    override fun createCenterPanel(): JComponent = JewelToolWindowComposePanel {
        NewLinkContent(
            style = terminalStyle(),
            protocol = protocol,
            onProtocolChange = { protocol = it },
            host = host,
            user = user,
            password = password,
            port = port,
            name = name,
            onHostChange = { host = it },
            onUserChange = { user = it },
            onPasswordChange = { password = it },
            onPortChange = { input -> port = input.filter { it.isDigit() }.take(5) },
            onNameChange = { name = it },
            hostFocus = hostFocus,
            userFocus = userFocus,
            passwordFocus = passwordFocus,
            portFocus = portFocus,
            nameFocus = nameFocus,
            onCreate = { doOKAction() },
            onCancel = { doCancelAction() }
        )
    }.apply {
        preferredSize = Dimension(540, 380)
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

    private fun draft() = NewLinkDraft(
        host = host,
        user = user,
        password = password,
        port = port,
        protocol = protocol,
        name = name,
    )
}

@Composable
private fun NewLinkContent(
    style: Style,
    protocol: ConnectionProtocol,
    onProtocolChange: (ConnectionProtocol) -> Unit,
    host: String,
    user: String,
    password: String,
    port: String,
    name: String,
    onHostChange: (String) -> Unit,
    onUserChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onNameChange: (String) -> Unit,
    hostFocus: FocusRequester,
    userFocus: FocusRequester,
    passwordFocus: FocusRequester,
    portFocus: FocusRequester,
    nameFocus: FocusRequester,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
) {
    LaunchedEffect(protocol) {
        runCatching {
            if (protocol == ConnectionProtocol.LOCAL) nameFocus.requestFocus() else hostFocus.requestFocus()
        }
    }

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
                    if (protocol == ConnectionProtocol.LOCAL) "local · 直接操作本机，无需 host / port"
                    else "ssh · host / user / password / port",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
            }
        }

        TerminalRule(style)

        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldLabel("type", style, width = 76.dp)
            ProtocolOption(
                label = "SSH",
                selected = protocol == ConnectionProtocol.SSH,
                style = style,
                onClick = { onProtocolChange(ConnectionProtocol.SSH) }
            )
            Spacer(Modifier.width(8.dp))
            ProtocolOption(
                label = "LOCAL",
                selected = protocol == ConnectionProtocol.LOCAL,
                style = style,
                onClick = { onProtocolChange(ConnectionProtocol.LOCAL) }
            )
        }

        if (protocol == ConnectionProtocol.LOCAL) {
            FormRow(
                label = "name",
                value = name,
                onValueChange = onNameChange,
                focusRequester = nameFocus,
                onSubmit = onCreate,
                style = style,
                placeholder = "可选，默认 local"
            )
        } else {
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
        }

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
private fun ProtocolOption(
    label: String,
    selected: Boolean,
    style: Style,
    onClick: () -> Unit,
) {
    Text(
        text = if (selected) "[ $label ]" else "  $label  ",
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) style.accent else style.muted
    )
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
