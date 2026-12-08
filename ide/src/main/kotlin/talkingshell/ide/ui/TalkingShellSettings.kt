package talkingshell.ide.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.Logger
import talkingshell.core.model.ComposePreset
import talkingshell.core.model.ModelProfile
import talkingshell.core.persistence.ComposePresetCodec
import talkingshell.core.persistence.ComposePresetStore
import talkingshell.core.persistence.ModelProfileCodec
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** compose 保存的结果：UI 据此给出不同的终端提示，而不是笼统的“没保存”。 */
internal enum class ComposeSaveResult {
    Saved,
    Blank,
    Duplicate,
    Full,
    Failed,
}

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
 * 例外是 compose 组合：那是可以随时增删的用户数据，走独立的 TSV 文件、每次改动立即落盘。
 *
 * 模型配置支持多份：[modelProfiles] 是非敏感元数据，[activeModelId] 指向当前生效的一份；
 * 每份的 API key 按 profile id 单独存进 IDE 凭据库，绝不进属性文件。
 *
 * 凭据库读取是 SlowOperation，绝不在 EDT / Compose 重组里同步调用。
 * 这里维护一份内存缓存 [apiKeyCache]：UI 只读缓存，首次访问时异步预热；
 * 后台运行 Agent 时可用 [apiKeyForRun] 按需阻塞读取并回填缓存。
 *
 * 所有 state 都懒创建：读取持久化要访问 [PropertiesComponent] 服务，
 * 若发生在 object 的类初始化阶段，平台会报 "Class initialization must not depend on services"。
 */
internal object TalkingShellSettings {

    const val DEFAULT_TAB_NAME = "TalkingShell"
    const val DEFAULT_PORT = 22

    /**
     * compose 组合的条数上限。
     *
     * 全部组合挤在一个属性值里（启动时要整体解析），条数放任增长会拖慢 IDE 启动；
     * 存满后拒绝新增并提示用户先删一条，而不是静默丢弃最旧的记录。
     */
    const val COMPOSE_PRESET_LIMIT = 50

    private const val KEY_THEME = "talkingshell.theme"
    private const val KEY_SCANLINES = "talkingshell.scanlines"
    private const val KEY_TAB_NAME = "talkingshell.tabName"
    private const val KEY_PORT = "talkingshell.defaultPort"
    private const val KEY_MODEL_PROFILES = "talkingshell.model.profiles"
    private const val KEY_MODEL_ACTIVE_ID = "talkingshell.model.activeId"

    /** 旧版把 compose 全塞在这个属性里；现在改成文件存储，首次启动迁移一次。 */
    private const val LEGACY_KEY_COMPOSE_PRESETS = "talkingshell.compose.presets"

    /** 旧版单模型配置，仅用于首次升级时迁移。 */
    private const val LEGACY_KEY_MODEL_LIBRARY = "talkingshell.model.library"
    private const val LEGACY_KEY_MODEL_NAME = "talkingshell.model.name"
    private const val LEGACY_KEY_MODEL_BASE_URL = "talkingshell.model.baseUrl"
    private const val LEGACY_MODEL_CREDENTIAL_SERVICE = "TalkingShell.ai-model"

    /** 每份模型配置一个凭据条目，id 参与服务名，避免互相覆盖。 */
    private const val MODEL_CREDENTIAL_SERVICE_PREFIX = "TalkingShell.ai-model."

    /** 纯 UI 单测/预览环境下 Application 可能不存在，这里允许为空。 */
    private val properties: PropertiesComponent? by lazy {
        ApplicationManager.getApplication()?.let { PropertiesComponent.getInstance() }
    }

    /** 懒创建，避免 object 类初始化阶段访问平台服务。 */
    private val log: Logger by lazy { Logger.getInstance(TalkingShellSettings::class.java) }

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

    /**
     * compose 组合存成独立 TSV 文件（`<配置目录>/talkingshell/compose.tsv`），每次增删同步 fsync + 原子替换。
     *
     * 之前存在 [PropertiesComponent] 里，那是 IDE 退出时才 flush 的内存属性：
     * 调试重启、崩溃、强杀进程都会把刚保存的组合丢掉。
     */
    private val composeFile: Path by lazy {
        PathManager.getConfigDir().resolve("talkingshell").resolve("compose.tsv")
    }

    private val composeStore by lazy { ComposePresetStore(composeFile) }

    /** 首页 compose 分区保存的 target/action 组合。 */
    private val composePresetState by lazy { mutableStateOf(loadComposePresets()) }

    private fun loadComposePresets(): List<ComposePreset> {
        // 文件已存在即代表新存储生效：哪怕内容为空（用户删光了），也不能再从旧属性里复活数据
        if (composeStore.exists()) return composeStore.load()

        // 首次升级：把旧属性里的组合搬到文件，搬完清掉属性，避免下次又“复活”旧数据
        val legacy = ComposePresetCodec.decode(
            properties?.getValue(LEGACY_KEY_COMPOSE_PRESETS, "").orEmpty()
        )
        if (legacy.isNotEmpty() && persistComposePresets(legacy)) {
            properties?.unsetValue(LEGACY_KEY_COMPOSE_PRESETS)
        }
        return legacy
    }

    /**
     * 模型配置统一由一个 holder 懒加载：迁移时要同时决定 profiles 与 activeId，
     * 分开两个 by lazy 会因访问先后顺序不同导致 activeId 读到迁移前的旧值。
     */
    private data class ModelStoreState(
        val profiles: MutableState<List<ModelProfile>>,
        val activeId: MutableState<String?>,
    )

    private val modelStore by lazy { loadModelStore() }
    private val profileState: MutableState<List<ModelProfile>> get() = modelStore.profiles
    private val activeIdState: MutableState<String?> get() = modelStore.activeId

    private val apiKeyCacheState by lazy { mutableStateOf<Map<String, String>>(emptyMap()) }
    private val loadedKeyIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val apiKeysLoadScheduled = AtomicBoolean(false)
    private val credentialGeneration = AtomicInteger(0)

    val theme: ThemeMode
        get() = themeState.value

    val scanlines: Boolean
        get() = scanlinesState.value

    val defaultTabName: String
        get() = tabNameState.value

    val defaultPort: Int
        get() = portState.value

    /** 已保存的「目标 + 操作」组合，最新的排在最前。 */
    val composePresets: List<ComposePreset>
        get() = composePresetState.value

    /** 全部已保存的模型配置，顺序即界面展示顺序。 */
    val modelProfiles: List<ModelProfile>
        get() = profileState.value

    /** 当前生效的配置 id；没有配置时为 null。 */
    val activeModelId: String?
        get() = activeIdState.value

    /** 当前生效的配置对象。 */
    val activeModelProfile: ModelProfile?
        get() = activeIdState.value?.let { id -> profileState.value.firstOrNull { it.id == id } }

    /** 已加载的 API key 缓存；Compose 读取它会随异步加载完成自动重组。 */
    val apiKeyCache: Map<String, String>
        get() = apiKeyCacheState.value

    fun modelProfile(id: String?): ModelProfile? =
        id?.let { key -> profileState.value.firstOrNull { it.id == key } }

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

    /**
     * 把当前选中的 target / action 存成一条组合。
     *
     * 顺序是先判空、再去重、最后判上限：已经存在的组合在原位重存仍然只是 Duplicate，
     * 不会因为存满而让用户误以为需要删一条才能“重存”。
     * 先落盘再改内存：写失败时界面不会显示一条其实没保存的组合。
     */
    fun saveComposePreset(
        targetTokens: List<String>,
        target: String,
        actionTokens: List<String>,
        action: String,
    ): ComposeSaveResult {
        val candidate = ComposePreset(
            id = "",
            targetTokens = targetTokens.map { it.trim() }.filter { it.isNotEmpty() },
            target = target.trim(),
            actionTokens = actionTokens.map { it.trim() }.filter { it.isNotEmpty() },
            action = action.trim(),
        )
        if (candidate.isBlank()) return ComposeSaveResult.Blank

        val current = composePresetState.value
        if (current.any { it.copy(id = "") == candidate }) return ComposeSaveResult.Duplicate
        if (current.size >= COMPOSE_PRESET_LIMIT) return ComposeSaveResult.Full

        val updated = listOf(candidate.copy(id = newComposePresetId(current))) + current
        if (!persistComposePresets(updated)) return ComposeSaveResult.Failed
        composePresetState.value = updated
        return ComposeSaveResult.Saved
    }

    /** 删除同样先落盘；返回 false 时界面保持不变，避免「看着删了，重启又回来」。 */
    fun removeComposePreset(id: String): Boolean {
        val current = composePresetState.value
        val updated = current.filterNot { it.id == id }
        if (updated.size == current.size) return true
        if (!persistComposePresets(updated)) return false
        composePresetState.value = updated
        return true
    }

    private fun persistComposePresets(presets: List<ComposePreset>): Boolean =
        runCatching {
            composeStore.save(presets)
            true
        }.getOrElse { error ->
            log.warn("Failed to persist compose presets to $composeFile", error)
            false
        }

    private fun newComposePresetId(current: List<ComposePreset>): String {
        val used = current.mapTo(mutableSetOf()) { it.id }
        var index = 1
        while ("compose-$index" in used) index++
        return "compose-$index"
    }

    /** 新建空白配置并立即选中；第一份配置会同时成为生效配置。 */
    fun addModelProfile(): ModelProfile {
        val profile = ModelProfile(
            id = newProfileId(),
            name = uniqueProfileName("model-${profileState.value.size + 1}"),
            library = "",
            model = "",
            baseUrl = "",
        )
        profileState.value = profileState.value + profile
        if (activeIdState.value == null) activeIdState.value = profile.id
        persistProfiles()
        return profile
    }

    /** 复制非敏感字段；API key 不跟着复制，避免静默扩散凭据。 */
    fun duplicateModelProfile(id: String): ModelProfile? {
        val source = modelProfile(id) ?: return null
        val copy = source.copy(
            id = newProfileId(),
            name = uniqueProfileName("${source.name.ifBlank { "model" }} copy"),
        )
        profileState.value = profileState.value + copy
        persistProfiles()
        return copy
    }

    fun removeModelProfile(id: String) {
        val current = profileState.value
        if (current.none { it.id == id }) return

        val remaining = current.filterNot { it.id == id }
        profileState.value = remaining
        if (activeIdState.value == id) {
            activeIdState.value = remaining.firstOrNull()?.id
        }
        saveApiKey(id, "")
        persistProfiles()
    }

    fun setActiveModelProfile(id: String) {
        if (profileState.value.none { it.id == id }) return
        activeIdState.value = id
        persistProfiles()
    }

    /** 清空当前配置的接口字段与 key，但保留名字。 */
    fun resetModelProfile(id: String) {
        updateModelProfile(id) { it.copy(library = "", model = "", baseUrl = "") }
        saveApiKey(id, "")
    }

    fun updateModelProfileName(id: String, name: String) =
        updateModelProfile(id) { it.copy(name = clean(name).take(32)) }

    fun updateModelLibrary(id: String, library: String) =
        updateModelProfile(id) { it.copy(library = clean(library)) }

    fun updateModelName(id: String, name: String) =
        updateModelProfile(id) { it.copy(model = clean(name)) }

    fun updateModelBaseUrl(id: String, url: String) =
        updateModelProfile(id) { it.copy(baseUrl = clean(url)) }

    private fun updateModelProfile(id: String, transform: (ModelProfile) -> ModelProfile) {
        val current = profileState.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return
        val updated = current.toMutableList()
        updated[index] = transform(current[index])
        profileState.value = updated
        persistProfiles()
    }

    /**
     * UI 专用：只读内存缓存，必要时异步预热；绝不访问凭据库，因此可在 EDT / 重组中调用。
     */
    fun apiKeyFor(profileId: String?): String {
        if (profileId.isNullOrBlank()) return ""
        ensureApiKeysLoaded()
        return apiKeyCacheState.value[profileId].orEmpty()
    }

    /** 后台运行 Agent 用：缓存未命中时允许阻塞读取一次，并回填缓存。 */
    fun apiKeyForRun(profileId: String?): String {
        if (profileId.isNullOrBlank()) return ""
        if (loadedKeyIds.contains(profileId)) return apiKeyCacheState.value[profileId].orEmpty()

        val key = readApiKeyBlocking(profileId)
        runOnUiThread {
            apiKeyCacheState.value = apiKeyCacheState.value + (profileId to key)
            loadedKeyIds += profileId
        }
        return key
    }

    /** 空串等价于删除该配置的 key；缓存立即更新，凭据库写入放到后台。 */
    fun saveApiKey(profileId: String?, key: String) {
        if (profileId.isNullOrBlank()) return
        val stored = key.trim().ifBlank { null }

        apiKeyCacheState.value = apiKeyCacheState.value + (profileId to (stored ?: ""))
        loadedKeyIds += profileId
        runOnPooledThread {
            runCatching {
                PasswordSafe.instance.setPassword(credentialAttributes(profileId), stored)
            }
        }
    }

    /** 四项都填了才算配好；[apiKey] 由调用方传入，避免重复读凭据库。 */
    fun isModelConfigured(profile: ModelProfile?, apiKey: String): Boolean =
        profile != null && profile.library.isNotBlank() && profile.model.isNotBlank() &&
            profile.baseUrl.isNotBlank() && apiKey.isNotBlank()

    /** 对话/执行时实际使用的标签页名，空串回退默认值。 */
    fun effectiveTabName(): String = defaultTabName.trim().ifBlank { DEFAULT_TAB_NAME }

    fun resetToDefaults() {
        updateTheme(ThemeMode.Auto)
        updateScanlines(true)
        updateTabName(DEFAULT_TAB_NAME)
        updatePort(DEFAULT_PORT)

        credentialGeneration.incrementAndGet()
        profileState.value.forEach { saveApiKey(it.id, "") }
        apiKeyCacheState.value = emptyMap()
        loadedKeyIds.clear()
        runOnPooledThread {
            runCatching { PasswordSafe.instance.setPassword(legacyCredentialAttributes(), null) }
        }

        profileState.value = emptyList()
        activeIdState.value = null
        properties?.setValue(KEY_MODEL_PROFILES, "")
        properties?.setValue(KEY_MODEL_ACTIVE_ID, "")
        clearLegacyModelKeys()
    }

    private fun loadModelStore(): ModelStoreState {
        val stored = ModelProfileCodec.decode(properties?.getValue(KEY_MODEL_PROFILES, "").orEmpty())
        if (stored.isNotEmpty()) {
            val storedActive = properties?.getValue(KEY_MODEL_ACTIVE_ID, "").orEmpty()
            val active = storedActive.takeIf { id -> stored.any { it.id == id } } ?: stored.first().id
            return ModelStoreState(mutableStateOf(stored), mutableStateOf(active))
        }

        val legacyProfile = ModelProfile(
            id = "model-1",
            name = "default",
            library = properties?.getValue(LEGACY_KEY_MODEL_LIBRARY, "").orEmpty(),
            model = properties?.getValue(LEGACY_KEY_MODEL_NAME, "").orEmpty(),
            baseUrl = properties?.getValue(LEGACY_KEY_MODEL_BASE_URL, "").orEmpty(),
        )
        val hasLegacyText = legacyProfile.library.isNotBlank() ||
            legacyProfile.model.isNotBlank() ||
            legacyProfile.baseUrl.isNotBlank()

        if (!hasLegacyText) {
            return ModelStoreState(mutableStateOf(emptyList()), mutableStateOf(null))
        }

        properties?.setValue(KEY_MODEL_PROFILES, ModelProfileCodec.encode(listOf(legacyProfile)))
        properties?.setValue(KEY_MODEL_ACTIVE_ID, legacyProfile.id)
        clearLegacyModelKeys()

        // 旧 key 的读取/迁移/删除都在后台，避免 EDT 触发 SlowOperations 断言
        val generation = credentialGeneration.get()
        runOnPooledThread {
            val legacyKey = runCatching {
                PasswordSafe.instance.getPassword(legacyCredentialAttributes())
            }.getOrNull().orEmpty()

            if (legacyKey.isNotBlank()) {
                runCatching {
                    PasswordSafe.instance.setPassword(credentialAttributes(legacyProfile.id), legacyKey)
                }
            }
            runCatching { PasswordSafe.instance.setPassword(legacyCredentialAttributes(), null) }

            runOnUiThread {
                if (generation == credentialGeneration.get()) {
                    apiKeyCacheState.value = apiKeyCacheState.value + (legacyProfile.id to legacyKey)
                    loadedKeyIds += legacyProfile.id
                }
            }
        }

        return ModelStoreState(mutableStateOf(listOf(legacyProfile)), mutableStateOf(legacyProfile.id))
    }

    private fun ensureApiKeysLoaded() {
        if (ApplicationManager.getApplication() == null) return
        val ids = profileState.value.mapTo(mutableSetOf()) { it.id }
        if (loadedKeyIds.containsAll(ids)) return
        if (!apiKeysLoadScheduled.compareAndSet(false, true)) return

        val generation = credentialGeneration.get()
        runOnPooledThread {
            val loaded = ids.associateWith { readApiKeyBlocking(it) }
            runOnUiThread {
                apiKeysLoadScheduled.set(false)
                if (generation == credentialGeneration.get()) {
                    val currentIds = profileState.value.mapTo(mutableSetOf()) { it.id }
                    apiKeyCacheState.value = apiKeyCacheState.value + loaded.filterKeys { it in currentIds }
                    loadedKeyIds += loaded.keys.filter { it in currentIds }
                }
                if (!loadedKeyIds.containsAll(profileState.value.map { it.id })) ensureApiKeysLoaded()
            }
        }
    }

    private fun readApiKeyBlocking(profileId: String): String =
        runCatching {
            PasswordSafe.instance.getPassword(credentialAttributes(profileId))
        }.getOrNull().orEmpty()

    private fun runOnPooledThread(task: () -> Unit) {
        ApplicationManager.getApplication()?.executeOnPooledThread(task)
    }

    private fun runOnUiThread(task: () -> Unit) {
        val app = ApplicationManager.getApplication() ?: return
        if (app.isDispatchThread) task() else app.invokeLater(task)
    }

    private fun persistProfiles() {
        properties?.setValue(KEY_MODEL_PROFILES, ModelProfileCodec.encode(profileState.value))
        properties?.setValue(KEY_MODEL_ACTIVE_ID, activeIdState.value ?: "")
    }

    private fun clearLegacyModelKeys() {
        properties?.setValue(LEGACY_KEY_MODEL_LIBRARY, "")
        properties?.setValue(LEGACY_KEY_MODEL_NAME, "")
        properties?.setValue(LEGACY_KEY_MODEL_BASE_URL, "")
    }

    private fun newProfileId(): String {
        val existing = profileState.value.mapTo(mutableSetOf()) { it.id }
        var index = existing.size + 1
        while ("model-$index" in existing) index++
        return "model-$index"
    }

    private fun uniqueProfileName(base: String): String {
        val names = profileState.value.mapTo(mutableSetOf()) { it.name }
        var candidate = base
        var suffix = 2
        while (candidate in names) {
            candidate = "$base $suffix"
            suffix++
        }
        return candidate
    }

    private fun clean(value: String): String =
        value.filterNot { it == '\n' || it == '\r' }.trim()

    private fun credentialAttributes(profileId: String) =
        CredentialAttributes("$MODEL_CREDENTIAL_SERVICE_PREFIX$profileId")

    private fun legacyCredentialAttributes() = CredentialAttributes(LEGACY_MODEL_CREDENTIAL_SERVICE)
}
