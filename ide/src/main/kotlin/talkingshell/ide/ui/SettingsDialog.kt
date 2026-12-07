package talkingshell.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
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
import talkingshell.core.model.Connection
import java.awt.Dimension
import javax.swing.JComponent

/**
 * 设置弹窗：与 [ConnectionManagerDialog] 同一套终端语法（直角、等宽、`[ ]`）。
 *
 * 布局为「左侧分类导航 + 右侧分组面板」：一次只看一个分类，
 * 分类内部再由带标题的边框分组承载相关字段，避免所有设置项摊在同一列里。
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
        preferredSize = Dimension(760, 600)
    }
}

private enum class SettingsSection(val code: String, val title: String, val caption: String) {
    APPEARANCE("01", "APPEARANCE", "surface theme, scanlines and editor palette"),
    TERMINAL("02", "TERMINAL", "session naming and default link port"),
    MODEL("03", "MODEL", "provider endpoint and credential store"),
    LINKS("04", "LINKS", "saved targets and registry maintenance");
}

@Composable
private fun SettingsContent(project: Project) {
    val style = terminalStyle()
    val connections = ConnectionsUiState.connections

    var section by remember { mutableStateOf(SettingsSection.APPEARANCE) }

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

    val modelReady = TalkingShellSettings.isModelConfigured(apiKey)
    val onlineCount = connections.count { it.online }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .terminalBackdrop(style)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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

        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsNav(
                style = style,
                current = section,
                modelReady = modelReady,
                onlineCount = onlineCount,
                totalLinks = connections.size,
                editorThemeApplied = editorThemeApplied,
                onSelect = { section = it }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                val badge = when (section) {
                    SettingsSection.MODEL -> if (modelReady) "READY" else "UNSET"
                    SettingsSection.LINKS -> "$onlineCount/$connections.size UP"
                    SettingsSection.APPEARANCE -> if (editorThemeApplied) "PHOSPHOR" else "IDE DEFAULT"
                    SettingsSection.TERMINAL -> null
                }
                SettingsPaneHeader(style, section, badge)

                when (section) {
                    SettingsSection.APPEARANCE -> AppearanceSettings(
                        style = style,
                        editorThemeApplied = editorThemeApplied,
                        onEditorThemeAppliedChange = { editorThemeApplied = it }
                    )

                    SettingsSection.TERMINAL -> TerminalSettings(
                        style = style,
                        tabName = tabName,
                        onTabNameChange = {
                            tabName = it
                            // 输入过程中不改写 value（改写会打断输入法组词），清洗放到 updateTabName 里做
                            TalkingShellSettings.updateTabName(it)
                        },
                        portText = portText,
                        onPortTextChange = {
                            // 同样不在输入时过滤：只把能解析成合法端口的值写进设置
                            portText = it
                            it.toIntOrNull()?.let(TalkingShellSettings::updatePort)
                        }
                    )

                    SettingsSection.MODEL -> ModelSettings(
                        style = style,
                        library = library,
                        onLibraryChange = {
                            library = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                            TalkingShellSettings.updateModelLibrary(library.trim())
                        },
                        modelName = modelName,
                        onModelNameChange = {
                            modelName = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                            TalkingShellSettings.updateModelName(modelName.trim())
                        },
                        baseUrl = baseUrl,
                        onBaseUrlChange = {
                            baseUrl = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                            TalkingShellSettings.updateModelBaseUrl(baseUrl.trim())
                        },
                        apiKey = apiKey,
                        onApiKeyChange = {
                            apiKey = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                            keySaved = false
                        },
                        onApiKeySubmit = {
                            TalkingShellSettings.saveApiKey(apiKey)
                            keySaved = true
                        },
                        revealKey = revealKey,
                        onToggleReveal = { revealKey = !revealKey },
                        keySaved = keySaved
                    )

                    SettingsSection.LINKS -> LinksSettings(
                        project = project,
                        style = style,
                        connections = connections,
                        onlineCount = onlineCount
                    )
                }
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

/** 左侧分类导航，选中项用荧光边框与 `»` 标出，右侧附带该分类的当前状态。 */
@Composable
private fun SettingsNav(
    style: Style,
    current: SettingsSection,
    modelReady: Boolean,
    onlineCount: Int,
    totalLinks: Int,
    editorThemeApplied: Boolean,
    onSelect: (SettingsSection) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(158.dp)
            .background(style.surface)
            .border(1.dp, style.border, RectangleShape)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "CATEGORIES",
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted,
            letterSpacing = 1.5.sp
        )
        SettingsSection.entries.forEach { item ->
            val selected = item == current
            val status = when (item) {
                SettingsSection.APPEARANCE -> if (editorThemeApplied) "PHOSPHOR" else null
                SettingsSection.MODEL -> if (modelReady) "READY" else "UNSET"
                SettingsSection.LINKS -> "$onlineCount/$totalLinks UP"
                SettingsSection.TERMINAL -> null
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (selected) style.accent.copy(alpha = 0.08f) else Color.Transparent)
                    .border(
                        1.dp,
                        if (selected) style.accent.copy(alpha = 0.7f) else Color.Transparent,
                        RectangleShape
                    )
                    .clickable { onSelect(item) }
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (selected) "»" else item.code,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (selected) style.accent else style.muted
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.title,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) style.accent else style.primary
                    )
                }
                if (status != null) {
                    Text(
                        status,
                        modifier = Modifier.padding(start = 18.dp, top = 2.dp),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.muted
                    )
                }
            }
        }
    }
}

/** 右侧分类头部：编号 + 标题 + 一行说明，状态以方括号标记。 */
@Composable
private fun SettingsPaneHeader(style: Style, section: SettingsSection, badge: String?) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${section.code} / ${section.title}",
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = style.accent
        )
        Spacer(Modifier.weight(1f))
        if (badge != null) {
            Text(
                "[ $badge ]",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted
            )
        }
    }
    Spacer(Modifier.height(3.dp))
    Text(
        "// ${section.caption}",
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted.copy(alpha = 0.85f)
    )
    Spacer(Modifier.height(10.dp))
    TerminalRule(style)
    Spacer(Modifier.height(10.dp))
}

/** 带标题的字段分组：把相关设置项收进同一个边框区域。 */
@Composable
private fun SettingsGroup(
    title: String,
    style: Style,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(style.surface)
            .border(1.dp, style.border, RectangleShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "[ $title ]",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = style.accent
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f).height(1.dp).background(style.border))
        }
        content()
    }
}

@Composable
private fun AppearanceSettings(
    style: Style,
    editorThemeApplied: Boolean,
    onEditorThemeAppliedChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsGroup("DISPLAY", style) {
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
        }

        SettingsGroup("EDITOR", style) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FieldLabel("palette", style, width = 76.dp)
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
                        onEditorThemeAppliedChange(PhosphorEditorTheme.isApplied())
                    }
                )
            }
            Text(
                "// editor palette is applied globally and can be restored",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun TerminalSettings(
    style: Style,
    tabName: String,
    onTabNameChange: (String) -> Unit,
    portText: String,
    onPortTextChange: (String) -> Unit,
) {
    SettingsGroup("SESSION", style) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            FieldLabel("tab name", style, width = 76.dp)
            TerminalInputField(
                value = tabName,
                onValueChange = onTabNameChange,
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
                onValueChange = onPortTextChange,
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
    }
}

@Composable
private fun ModelSettings(
    style: Style,
    library: String,
    onLibraryChange: (String) -> Unit,
    modelName: String,
    onModelNameChange: (String) -> Unit,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    onApiKeySubmit: () -> Unit,
    revealKey: Boolean,
    onToggleReveal: () -> Unit,
    keySaved: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsGroup("PROVIDER", style) {
            SettingField(
                label = "library",
                value = library,
                onValueChange = onLibraryChange,
                placeholder = "openai / anthropic / ollama",
                style = style
            )
            SettingField(
                label = "model",
                value = modelName,
                onValueChange = onModelNameChange,
                placeholder = "gpt-4o-mini",
                style = style
            )
            SettingField(
                label = "base url",
                value = baseUrl,
                onValueChange = onBaseUrlChange,
                placeholder = "https://api.openai.com/v1",
                style = style
            )
        }

        SettingsGroup("CREDENTIALS", style) {
            SettingField(
                label = "api key",
                value = apiKey,
                onValueChange = onApiKeyChange,
                onSubmit = { onApiKeySubmit() },
                placeholder = "sk-... · enter to store",
                style = style,
                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation()
            ) {
                ActionText(
                    if (revealKey) "HIDE" else "SHOW",
                    style,
                    onClick = onToggleReveal,
                    modifier = Modifier.align(Alignment.CenterVertically),
                    color = style.muted
                )
                ActionText(
                    "SAVE",
                    style,
                    onClick = onApiKeySubmit,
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
        }
    }
}

@Composable
private fun LinksSettings(
    project: Project,
    style: Style,
    connections: List<Connection>,
    onlineCount: Int,
) {
    SettingsGroup("REGISTRY", style) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "registry · $onlineCount/${connections.size} up",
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
