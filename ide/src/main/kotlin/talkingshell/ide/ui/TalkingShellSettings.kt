package talkingshell.ide.ui

import androidx.compose.runtime.mutableStateOf
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager

/** 界面主题基调：默认跟随 IDE，也可强制锁定为磷光深色或纸感浅色。 */
internal enum class ThemeMode(val label: String, val storageKey: String) {
    Auto("AUTO", "auto"),
    Dark("DARK", "dark"),
    Light("LIGHT", "light");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.storageKey == key } ?: Auto
    }
}

/**
 * 插件设置的单一来源。
 *
 * 值用 Compose 的 [mutableStateOf] 持有，读取它的 Composable 会自动重组；
 * 写入时同步落到 [PropertiesComponent]，随 IDE 退出持久化，无需额外的 Configurable 注册。
 *
 * 所有 state 都懒创建：读取持久化要访问 [PropertiesComponent] 服务，
 * 若发生在 object 的类初始化阶段，平台会报 "Class initialization must not depend on services"。
 */
internal object TalkingShellSettings {

    const val DEFAULT_TAB_NAME = "TalkingShell"
    const val DEFAULT_PORT = 22

    private const val KEY_THEME = "talkingshell.theme"
    private const val KEY_SCANLINES = "talkingshell.scanlines"
    private const val KEY_TAB_NAME = "talkingshell.tabName"
    private const val KEY_PORT = "talkingshell.defaultPort"
    private const val KEY_MODEL_LIBRARY = "talkingshell.model.library"
    private const val KEY_MODEL_NAME = "talkingshell.model.name"
    private const val KEY_MODEL_BASE_URL = "talkingshell.model.baseUrl"

    /** API key 不进 PropertiesComponent（纯文本落盘），统一交给 IDE 凭据库。 */
    private const val MODEL_CREDENTIAL_SERVICE = "TalkingShell.ai-model"

    /** 纯 UI 单测/预览环境下 Application 可能不存在，这里允许为空。 */
    private val properties: PropertiesComponent? by lazy {
        ApplicationManager.getApplication()?.let { PropertiesComponent.getInstance() }
    }

    private val portRange = 1..65535

    private val themeState by lazy {
        mutableStateOf(ThemeMode.fromKey(properties?.getValue(KEY_THEME, ThemeMode.Auto.storageKey)))
    }
    private val scanlinesState by lazy { mutableStateOf(properties?.getBoolean(KEY_SCANLINES, true) ?: true) }
    private val tabNameState by lazy {
        mutableStateOf(properties?.getValue(KEY_TAB_NAME, DEFAULT_TAB_NAME) ?: DEFAULT_TAB_NAME)
    }
    private val portState by lazy {
        val stored = properties?.getInt(KEY_PORT, DEFAULT_PORT) ?: DEFAULT_PORT
        mutableStateOf(stored.takeIf { it in portRange } ?: DEFAULT_PORT)
    }
    private val libraryState by lazy { mutableStateOf(properties?.getValue(KEY_MODEL_LIBRARY, "").orEmpty()) }
    private val modelNameState by lazy { mutableStateOf(properties?.getValue(KEY_MODEL_NAME, "").orEmpty()) }
    private val baseUrlState by lazy { mutableStateOf(properties?.getValue(KEY_MODEL_BASE_URL, "").orEmpty()) }

    val theme: ThemeMode
        get() = themeState.value

    val scanlines: Boolean
        get() = scanlinesState.value

    val defaultTabName: String
        get() = tabNameState.value

    val defaultPort: Int
        get() = portState.value

    /** 模型库的显示名称，例如 `openai` / `anthropic` / `ollama`。 */
    val modelLibrary: String
        get() = libraryState.value

    /** 具体模型名，例如 `gpt-4o-mini`。 */
    val modelName: String
        get() = modelNameState.value

    /** OpenAI 兼容的接口根地址，例如 `https://api.openai.com/v1`。 */
    val modelBaseUrl: String
        get() = baseUrlState.value

    fun updateTheme(mode: ThemeMode) {
        themeState.value = mode
        properties?.setValue(KEY_THEME, mode.storageKey)
    }

    fun updateScanlines(enabled: Boolean) {
        scanlinesState.value = enabled
        properties?.setValue(KEY_SCANLINES, enabled)
    }

    fun updateTabName(name: String) {
        // 清洗放在这里而不是输入框的 onValueChange 里：输入过程中改写 value 会打断输入法组词
        val clean = name.filterNot { it == '\n' || it == '\r' }.take(24)
        tabNameState.value = clean
        properties?.setValue(KEY_TAB_NAME, clean)
    }

    fun updatePort(port: Int) {
        if (port !in portRange) return
        portState.value = port
        properties?.setValue(KEY_PORT, port.toString())
    }

    fun updateModelLibrary(library: String) {
        libraryState.value = library
        properties?.setValue(KEY_MODEL_LIBRARY, library)
    }

    fun updateModelName(name: String) {
        modelNameState.value = name
        properties?.setValue(KEY_MODEL_NAME, name)
    }

    fun updateModelBaseUrl(url: String) {
        baseUrlState.value = url
        properties?.setValue(KEY_MODEL_BASE_URL, url)
    }

    /** 同步读取凭据库里的 API key；凭据库不可用时返回空串。 */
    fun loadApiKey(): String = runCatching {
        PasswordSafe.instance.getPassword(CredentialAttributes(MODEL_CREDENTIAL_SERVICE))
    }.getOrNull().orEmpty()

    /** 空串等价于删除已保存的 key。 */
    fun saveApiKey(key: String) {
        runCatching {
            PasswordSafe.instance.setPassword(
                CredentialAttributes(MODEL_CREDENTIAL_SERVICE),
                key.trim().ifBlank { null }
            )
        }
    }

    /** 四项都填了才算配好；[apiKey] 由调用方传入当前输入值，避免重复读凭据库。 */
    fun isModelConfigured(apiKey: String): Boolean =
        modelLibrary.isNotBlank() && modelName.isNotBlank() && modelBaseUrl.isNotBlank() && apiKey.isNotBlank()

    /** 对话/执行时实际使用的标签页名，空串回退默认值。 */
    fun effectiveTabName(): String = defaultTabName.trim().ifBlank { DEFAULT_TAB_NAME }

    fun resetToDefaults() {
        updateTheme(ThemeMode.Auto)
        updateScanlines(true)
        updateTabName(DEFAULT_TAB_NAME)
        updatePort(DEFAULT_PORT)
        updateModelLibrary("")
        updateModelName("")
        updateModelBaseUrl("")
        saveApiKey("")
    }
}
