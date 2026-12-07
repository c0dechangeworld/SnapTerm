package talkingshell.ide.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.ui.component.Text
import java.awt.Dimension
import javax.swing.JComponent

/**
 * 设置弹窗：与 [ConnectionManagerDialog] 同一套终端语法（直角、等宽、`[ ]`），
 * 不借用平台 Settings 里的大表格，避免点“设置”后跳到一个空白的通用设置页。
 *
 * 改动即时生效并持久化，见 [TalkingShellSettings]。
 */
@OptIn(ExperimentalJewelApi::class)
class SettingsDialog(project: Project) : DialogWrapper(project) {

    private val ownerProject = project

    init {
        title = "设置"
        setOKButtonText("关闭")
        init()
    }

    override fun createActions() = arrayOf(okAction)

    override fun createCenterPanel(): JComponent = JewelToolWindowComposePanel {
        SettingsContent(ownerProject)
    }.apply {
        preferredSize = Dimension(620, 560)
    }
}

@Composable
private fun SettingsContent(project: Project) {
    val style = terminalStyle()
    val connections = ConnectionsUiState.connections

    var tabName by remember { mutableStateOf(TalkingShellSettings.defaultTabName) }
    var portText by remember { mutableStateOf(TalkingShellSettings.defaultPort.toString()) }

    // 模型设置：文本字段即时落盘；api key 走凭据库，只读一次后由本地状态持有
    var library by remember { mutableStateOf(TalkingShellSettings.modelLibrary) }
    var modelName by remember { mutableStateOf(TalkingShellSettings.modelName) }
    var baseUrl by remember { mutableStateOf(TalkingShellSettings.modelBaseUrl) }
    var apiKey by remember { mutableStateOf(TalkingShellSettings.loadApiKey()) }
    var revealKey by remember { mutableStateOf(false) }
    var keySaved by remember { mutableStateOf(false) }
    // IDE 编辑器配色是否已被切换成磷光风格
    var editorThemeApplied by remember { mutableStateOf(PhosphorEditorTheme.isApplied()) }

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
                        "[ SETTINGS ]",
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
                    "preferences · phosphor terminal",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
            }
            ActionText(
                "RESET",
                style,
                onClick = {
                    TalkingShellSettings.resetToDefaults()
                    tabName = TalkingShellSettings.defaultTabName
                    portText = TalkingShellSettings.defaultPort.toString()
                    library = TalkingShellSettings.modelLibrary
                    modelName = TalkingShellSettings.modelName
                    baseUrl = TalkingShellSettings.modelBaseUrl
                    apiKey = ""
                    revealKey = false
                    keySaved = false
                },
                color = style.muted
            )
        }

        TerminalRule(style)

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionLabel("appearance", style)
            OptionSelector(
                label = "theme",
                style = style,
                options = ThemeMode.entries.map { it.label },
                selectedIndex = ThemeMode.entries.indexOf(TalkingShellSettings.theme),
                onSelect = { TalkingShellSettings.updateTheme(ThemeMode.entries[it]) }
            )
            OptionSelector(
                label = "scanlines",
                style = style,
                options = listOf("ON", "OFF"),
                selectedIndex = if (TalkingShellSettings.scanlines) 0 else 1,
                onSelect = { TalkingShellSettings.updateScanlines(it == 0) }
            )
            // 把 IDE 编辑器配色切成磷光风格（全局生效，可还原）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FieldLabel("editor", style, width = 76.dp)
                Spacer(Modifier.weight(1f))
                Text(
                    if (editorThemeApplied) "PHOSPHOR" else "IDE DEFAULT",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
                Spacer(Modifier.width(10.dp))
                ActionText(
                    if (editorThemeApplied) "RESTORE" else "APPLY",
                    style,
                    onClick = {
                        if (PhosphorEditorTheme.isApplied()) {
                            PhosphorEditorTheme.restore()
                        } else {
                            PhosphorEditorTheme.apply()
                        }
                        editorThemeApplied = PhosphorEditorTheme.isApplied()
                    }
                )
            }

            TerminalRule(style)

            SectionLabel("terminal", style)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                FieldLabel("tab name", style, width = 76.dp)
                TerminalInputField(
                    value = tabName,
                    // 输入过程中不改写 value（改写会打断输入法组词），清洗放到 updateTabName 里做
                    onValueChange = { input ->
                        tabName = input
                        TalkingShellSettings.updateTabName(input)
                    },
                    onSubmit = { },
                    style = style,
                    modifier = Modifier.weight(1f),
                    placeholder = TalkingShellSettings.DEFAULT_TAB_NAME,
                    maxHeight = 32.dp
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                FieldLabel("port", style, width = 76.dp)
                TerminalInputField(
                    value = portText,
                    onValueChange = { input ->
                        // 同样不在输入时过滤：只把能解析成合法端口的值写进设置
                        portText = input
                        input.toIntOrNull()?.let { TalkingShellSettings.updatePort(it) }
                    },
                    onSubmit = { },
                    style = style,
                    modifier = Modifier.weight(1f),
                    placeholder = TalkingShellSettings.DEFAULT_PORT.toString(),
                    maxHeight = 32.dp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "// default for new links",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            TerminalRule(style)

            // 模型设置：库显示名 / 模型名 / base_url / api key（key 存 IDE 凭据库）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionLabel("model", style)
                Spacer(Modifier.weight(1f))
                val ready = TalkingShellSettings.isModelConfigured(apiKey)
                Text(
                    if (ready) "READY" else "UNSET",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (ready) style.accent else style.muted.copy(alpha = 0.8f)
                )
            }
            SettingField(
                label = "library",
                value = library,
                onValueChange = {
                    library = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                    TalkingShellSettings.updateModelLibrary(library.trim())
                },
                placeholder = "openai / anthropic / ollama",
                style = style
            )
            SettingField(
                label = "model",
                value = modelName,
                onValueChange = {
                    modelName = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                    TalkingShellSettings.updateModelName(modelName.trim())
                },
                placeholder = "gpt-4o-mini",
                style = style
            )
            SettingField(
                label = "base url",
                value = baseUrl,
                onValueChange = {
                    baseUrl = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                    TalkingShellSettings.updateModelBaseUrl(baseUrl.trim())
                },
                placeholder = "https://api.openai.com/v1",
                style = style
            )
            SettingField(
                label = "api key",
                value = apiKey,
                onValueChange = {
                    apiKey = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                    keySaved = false
                },
                onSubmit = {
                    TalkingShellSettings.saveApiKey(apiKey)
                    keySaved = true
                },
                placeholder = "sk-... · enter to store",
                style = style,
                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation()
            ) {
                ActionText(
                    if (revealKey) "HIDE" else "SHOW",
                    style,
                    onClick = { revealKey = !revealKey },
                    modifier = Modifier.align(Alignment.CenterVertically),
                    color = style.muted
                )
                ActionText(
                    "SAVE",
                    style,
                    onClick = {
                        TalkingShellSettings.saveApiKey(apiKey)
                        keySaved = true
                    },
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(76.dp))
                Text(
                    if (keySaved) "// api key stored in IDE keyring"
                    else "// api key lives in the IDE keyring, never in config files",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (keySaved) style.accent.copy(alpha = 0.85f) else style.muted.copy(alpha = 0.75f)
                )
            }

            TerminalRule(style)

            SectionLabel("links", style)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "registry · ${connections.count { it.online }}/${connections.size} up",
                    modifier = Modifier.weight(1f),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
                ActionText(
                    "MANAGE LINKS",
                    style,
                    onClick = { ConnectionManagerDialog(project).show() }
                )
            }
        }

        TerminalRule(style)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "> changes apply immediately",
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted
            )
            Text(
                "talkingshell · v1.0",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted.copy(alpha = 0.7f)
            )
        }
    }
}

/** 一行互斥选项：`theme   AUTO  [ DARK ]  LIGHT`，选中项用方括号与荧光色标出。 */
@Composable
private fun OptionSelector(
    label: String,
    style: Style,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FieldLabel(label, style, width = 76.dp)
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            Text(
                if (selected) "[ $option ]" else option,
                modifier = Modifier
                    .clickable { onSelect(index) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) style.accent else style.muted
            )
        }
    }
}

/** 表单行：定宽字段名 + 终端输入框，[trailing] 用于在输入框右侧追加动作（SHOW / SAVE 等）。 */
@Composable
private fun SettingField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    style: Style,
    onSubmit: (String) -> Unit = { },
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        FieldLabel(label, style, width = 76.dp)
        TerminalInputField(
            value = value,
            onValueChange = onValueChange,
            onSubmit = onSubmit,
            style = style,
            modifier = Modifier.weight(1f),
            placeholder = placeholder,
            maxHeight = 32.dp,
            singleLine = true,
            visualTransformation = visualTransformation
        )
        if (trailing != null) {
            trailing()
        }
    }
}
