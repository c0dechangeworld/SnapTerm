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
import androidx.compose.runtime.LaunchedEffect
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
import talkingshell.core.model.ModelProfile
import java.awt.Dimension
import javax.swing.Action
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
        init()
    }

    /** 不用平台自带的蓝色圆角按钮：关闭动作放在内容底部的 [ CLOSE ] 上。 */
    override fun createActions(): Array<Action> = emptyArray()

    override fun createCenterPanel(): JComponent = JewelToolWindowComposePanel {
        SettingsContent(ownerProject, onClose = { doOKAction() })
    }.apply {
        preferredSize = Dimension(800, 640)
    }
}

private enum class SettingsSection(val code: String, val title: String, val caption: String) {
    APPEARANCE("01", "APPEARANCE", "surface theme, scanlines and editor palette"),
    TERMINAL("02", "TERMINAL", "session naming and default link port"),
    MODEL("03", "MODEL", "provider endpoint and credential store"),
    LINKS("04", "LINKS", "saved targets and registry maintenance");
}

/** 模型库选项；未知值（含迁移进来的自定义库）归到 CUSTOM，避免静默改成别的 provider。 */
private enum class LibraryOption(val id: String, val label: String) {
    OpenAI("openai", "openai"),
    Anthropic("anthropic", "anthropic"),
    Ollama("ollama", "ollama"),
    Custom("custom", "custom");

    companion object {
        fun from(id: String): LibraryOption =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Custom

        val knownIds: Set<String> = entries.map { it.id }.toSet()
    }
}

@Composable
private fun SettingsContent(project: Project, onClose: () -> Unit) {
    val style = terminalStyle()
    val connections = ConnectionsUiState.connections
    val profiles = TalkingShellSettings.modelProfiles

    var section by remember { mutableStateOf(SettingsSection.APPEARANCE) }

    var tabName by remember { mutableStateOf(TalkingShellSettings.defaultTabName) }
    var portText by remember { mutableStateOf(TalkingShellSettings.defaultPort.toString()) }

    // 模型配置：api key 只从异步缓存读取，EDT 不碰凭据库；未保存时才用本地草稿覆盖
    val apiKeys = TalkingShellSettings.apiKeyCache
    var selectedProfileId by remember {
        mutableStateOf(TalkingShellSettings.activeModelId ?: profiles.firstOrNull()?.id)
    }
    var apiKey by remember { mutableStateOf(apiKeys[selectedProfileId].orEmpty()) }
    var keyDirty by remember { mutableStateOf(false) }
    var revealKey by remember { mutableStateOf(false) }
    var keySaved by remember { mutableStateOf(false) }
    // 模型的输入框默认收起，只有 + NEW / COPY / EDIT 时才展开
    var modelEditorOpen by remember { mutableStateOf(false) }

    LaunchedEffect(selectedProfileId, apiKeys) {
        if (!keyDirty) apiKey = apiKeys[selectedProfileId].orEmpty()
    }

    fun selectProfile(id: String?) {
        selectedProfileId = id
        apiKey = apiKeys[id].orEmpty()
        keyDirty = false
        revealKey = false
        keySaved = false
    }

    val selectedProfile = profiles.firstOrNull { it.id == selectedProfileId } ?: profiles.firstOrNull()
    val activeProfile = TalkingShellSettings.activeModelProfile
    val activeApiKey = if (activeProfile?.id == selectedProfile?.id) {
        apiKey
    } else {
        TalkingShellSettings.apiKeyFor(activeProfile?.id)
    }
    val modelReady = TalkingShellSettings.isModelConfigured(activeProfile, activeApiKey)
    val modelStatus = "${profiles.size} SAVED · ${if (modelReady) "READY" else "UNSET"}"

    // IDE 编辑器配色是否已被切换成磷光风格
    var editorThemeApplied by remember { mutableStateOf(PhosphorEditorTheme.isApplied()) }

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
                "RESET ALL",
                style,
                onClick = {
                    TalkingShellSettings.resetToDefaults()
                    tabName = TalkingShellSettings.defaultTabName
                    portText = TalkingShellSettings.defaultPort.toString()
                    selectProfile(null)
                    modelEditorOpen = false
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
                modelStatus = modelStatus,
                onlineCount = onlineCount,
                totalLinks = connections.size,
                editorThemeApplied = editorThemeApplied,
                onSelect = {
                    section = it
                    // 离开 MODEL 分类就收起编辑器，下次进来保持默认收起
                    if (it != SettingsSection.MODEL) modelEditorOpen = false
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                val badge = when (section) {
                    SettingsSection.MODEL -> modelStatus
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
                        profiles = profiles,
                        activeId = TalkingShellSettings.activeModelId,
                        selected = selectedProfile,
                        editorOpen = modelEditorOpen,
                        onSelect = {
                            selectProfile(it)
                            // 点列表只切换选中项，不进入编辑态
                            modelEditorOpen = false
                        },
                        onNew = {
                            val created = TalkingShellSettings.addModelProfile()
                            selectProfile(created.id)
                            modelEditorOpen = true
                        },
                        onDuplicate = {
                            selectedProfile?.let { current ->
                                val copy = TalkingShellSettings.duplicateModelProfile(current.id)
                                selectProfile(copy?.id)
                                if (copy != null) modelEditorOpen = true
                            }
                        },
                        onEdit = { if (selectedProfile != null) modelEditorOpen = true },
                        onCloseEditor = { modelEditorOpen = false },
                        onDelete = {
                            selectedProfile?.let { current ->
                                TalkingShellSettings.removeModelProfile(current.id)
                                selectProfile(TalkingShellSettings.activeModelId)
                                modelEditorOpen = false
                            }
                        },
                        onSetActive = {
                            selectedProfile?.let { current ->
                                if (TalkingShellSettings.isModelConfigured(current, apiKey)) {
                                    TalkingShellSettings.setActiveModelProfile(current.id)
                                }
                            }
                        },
                        onResetProfile = {
                            selectedProfile?.let { current ->
                                TalkingShellSettings.resetModelProfile(current.id)
                                selectProfile(current.id)
                            }
                        },
                        onNameChange = { value ->
                            selectedProfile?.let { TalkingShellSettings.updateModelProfileName(it.id, value) }
                        },
                        onLibraryChange = { value ->
                            selectedProfile?.let { TalkingShellSettings.updateModelLibrary(it.id, value) }
                        },
                        onModelNameChange = { value ->
                            selectedProfile?.let { TalkingShellSettings.updateModelName(it.id, value) }
                        },
                        onBaseUrlChange = { value ->
                            selectedProfile?.let { TalkingShellSettings.updateModelBaseUrl(it.id, value) }
                        },
                        apiKey = apiKey,
                        onApiKeyChange = {
                            apiKey = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                            keyDirty = true
                            keySaved = false
                        },
                        onApiKeySubmit = {
                            selectedProfile?.let { current ->
                                TalkingShellSettings.saveApiKey(current.id, apiKey)
                                keyDirty = false
                                keySaved = true
                            }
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
            Spacer(Modifier.width(10.dp))
            ActionText("CLOSE", style, onClick = onClose)
        }
    }
}

/** 左侧分类导航，选中项用荧光边框与 `»` 标出，右侧附带该分类的当前状态。 */
@Composable
private fun SettingsNav(
    style: Style,
    current: SettingsSection,
    modelStatus: String,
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
                SettingsSection.MODEL -> modelStatus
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
    profiles: List<ModelProfile>,
    activeId: String?,
    selected: ModelProfile?,
    editorOpen: Boolean,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    onDuplicate: () -> Unit,
    onEdit: () -> Unit,
    onCloseEditor: () -> Unit,
    onDelete: () -> Unit,
    onSetActive: () -> Unit,
    onResetProfile: () -> Unit,
    onNameChange: (String) -> Unit,
    onLibraryChange: (String) -> Unit,
    onModelNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    onApiKeySubmit: () -> Unit,
    revealKey: Boolean,
    onToggleReveal: () -> Unit,
    keySaved: Boolean,
) {
    val canActivate = selected != null && TalkingShellSettings.isModelConfigured(selected, apiKey)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsGroup("MODELS", style) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "saved · ${profiles.size}",
                    modifier = Modifier.weight(1f),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
                ActionText("+ NEW", style, onClick = onNew)
                Spacer(Modifier.width(4.dp))
                ActionText(
                    "COPY",
                    style,
                    onClick = onDuplicate,
                    color = if (selected != null) style.accent else style.muted
                )
                Spacer(Modifier.width(4.dp))
                ActionText(
                    if (editorOpen) "DONE" else "EDIT",
                    style,
                    onClick = { if (editorOpen) onCloseEditor() else onEdit() },
                    color = if (editorOpen || selected != null) style.accent else style.muted
                )
                Spacer(Modifier.width(4.dp))
                ActionText(
                    "DEL",
                    style,
                    onClick = onDelete,
                    color = if (selected != null) style.danger else style.muted
                )
            }

            if (profiles.isEmpty()) {
                Text(
                    "> no models saved",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted
                )
                Text(
                    "// [ + NEW ] to create one",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted.copy(alpha = 0.75f)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(116.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    profiles.forEachIndexed { index, profile ->
                        val isSelected = profile.id == selected?.id
                        val isActive = profile.id == activeId
                        val ready = TalkingShellSettings.isModelConfigured(
                            profile,
                            TalkingShellSettings.apiKeyFor(profile.id)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isSelected) style.accent.copy(alpha = 0.08f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSelected) style.accent.copy(alpha = 0.7f) else style.border,
                                    RectangleShape
                                )
                                .clickable { onSelect(profile.id) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (isSelected) "»" else (index + 1).toString().padStart(2, '0'),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (isSelected) style.accent else style.muted
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                profile.name.ifBlank { "(unnamed)" },
                                modifier = Modifier.weight(1f),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = style.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${profile.library.ifBlank { "?" }}/${profile.model.ifBlank { "?" }}",
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = style.muted
                            )
                            Spacer(Modifier.width(8.dp))
                            if (isActive) {
                                Text(
                                    "[ ACTIVE ]",
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = style.accent
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                if (ready) "READY" else "UNSET",
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (ready) style.accent.copy(alpha = 0.85f) else style.muted
                            )
                        }
                    }
                }
            }

            when {
                // 编辑态：展开 name 输入框与下方 PROVIDER / CREDENTIALS 分组
                selected != null && editorOpen -> {
                    TerminalRule(style)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        FieldLabel("name", style, width = 76.dp)
                        TerminalInputField(
                            value = selected.name,
                            onValueChange = onNameChange,
                            onSubmit = { },
                            style = style,
                            modifier = Modifier.weight(1f),
                            placeholder = "work-gpt",
                            maxHeight = 32.dp,
                            singleLine = true
                        )
                        Spacer(Modifier.width(8.dp))
                        ActionText(
                            if (activeId == selected.id) "ACTIVE" else "SET ACTIVE",
                            style,
                            onClick = onSetActive,
                            color = when {
                                activeId == selected.id -> style.muted
                                canActivate -> style.accent
                                else -> style.muted
                            }
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(76.dp))
                        Text(
                            if (canActivate) "// editing: ${selected.name} · [ ACTIVE ] in use"
                            else "// fill provider + api key before SET ACTIVE",
                            modifier = Modifier.weight(1f),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = style.muted.copy(alpha = 0.8f)
                        )
                        ActionText("RESET", style, onClick = onResetProfile, color = style.muted)
                    }
                }

                // 默认收起：只展示选中项摘要，不渲染任何输入框
                selected != null -> {
                    val ready = TalkingShellSettings.isModelConfigured(
                        selected, TalkingShellSettings.apiKeyFor(selected.id)
                    )
                    TerminalRule(style)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "» ${selected.name.ifBlank { "(unnamed)" }}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = style.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "${selected.library.ifBlank { "?" }}/${selected.model.ifBlank { "?" }}",
                            modifier = Modifier.weight(1f),
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = style.muted
                        )
                        Text(
                            if (ready) "READY" else "UNSET",
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (ready) style.accent.copy(alpha = 0.85f) else style.muted
                        )
                        Spacer(Modifier.width(8.dp))
                        if (activeId == selected.id) {
                            Text(
                                "[ ACTIVE ]",
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = style.accent
                            )
                        } else {
                            ActionText(
                                "SET ACTIVE",
                                style,
                                onClick = onSetActive,
                                color = if (canActivate) style.accent else style.muted
                            )
                        }
                    }
                    Text(
                        "// fields hidden · [ EDIT ] to modify, [ + NEW ] to add one",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.muted.copy(alpha = 0.75f)
                    )
                }

                profiles.isNotEmpty() -> {
                    Text(
                        "// no model selected · [ + NEW ] to create one",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.muted.copy(alpha = 0.75f)
                    )
                }
            }
        }

        if (selected != null && editorOpen) {
            SettingsGroup("PROVIDER", style) {
                val libraryOption = LibraryOption.from(selected.library)
                val customLibrary = if (selected.library in LibraryOption.knownIds) "" else selected.library
                OptionSelector(
                    label = "library",
                    style = style,
                    options = LibraryOption.entries.map { it.label },
                    selectedIndex = LibraryOption.entries.indexOf(libraryOption)
                ) { index ->
                    onLibraryChange(LibraryOption.entries[index].id)
                }
                if (libraryOption == LibraryOption.Custom) {
                    SettingField(
                        label = "custom id",
                        value = customLibrary,
                        onValueChange = onLibraryChange,
                        placeholder = "e.g. azure-openai",
                        style = style
                    )
                }
                SettingField(
                    label = "model",
                    value = selected.model,
                    onValueChange = onModelNameChange,
                    placeholder = "gpt-4o-mini",
                    style = style
                )
                SettingField(
                    label = "base url",
                    value = selected.baseUrl,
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
                        if (keySaved) "// api key stored in IDE keyring: ${selected.name}"
                        else "// api key lives in the IDE keyring, never in config files",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (keySaved) style.accent.copy(alpha = 0.85f) else style.muted.copy(alpha = 0.75f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(76.dp))
                    Text(
                        "// copy keeps fields only · save this model's key separately",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = style.muted.copy(alpha = 0.7f)
                    )
                }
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
