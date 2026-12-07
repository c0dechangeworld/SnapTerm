package talkingshell.ide.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import talkingshell.core.model.Connection
import talkingshell.core.model.NewLinkDraft
import talkingshell.core.repository.ConnectionRepository
import talkingshell.ide.persistence.PersistentConnectionRepository

/**
 * core 数据源与 Compose 之间的适配层：
 * 监听 [ConnectionRepository] 的变化并同步到 [SnapshotStateList]，UI 只读这里，
 * 因此换掉仓储实现（内存、持久化、远程等）不需要改动任何 Compose 代码。
 *
 * 仓储是懒创建的：它构造时要读 IDE 凭据库（[com.intellij.ide.passwordSafe.PasswordSafe] 属于平台服务），
 * 若发生在 object 的类初始化里，平台会报 "Class initialization must not depend on services"。
 * 所以首次访问 [connections] 时才建仓储并同步一次。
 */
internal object ConnectionsUiState {

    /** 默认使用持久化实现：元数据存 PropertiesComponent，密码存 IDE 凭据库。 */
    private val repository: ConnectionRepository by lazy { PersistentConnectionRepository() }

    private val state: SnapshotStateList<Connection> = mutableStateListOf()

    private var loaded = false

    val connections: SnapshotStateList<Connection>
        get() {
            ensureLoaded()
            return state
        }

    /**
     * 由「新建连接」表单调用：校验已在 core 的 [NewLinkDraft] 里完成，这里只负责生成 id 并落库。
     */
    fun addLink(draft: NewLinkDraft) {
        ensureLoaded()
        val index = repository.connections().size + 1
        repository.add(draft.toConnection(id = newId(index)))
    }

    fun remove(connection: Connection) {
        ensureLoaded()
        repository.remove(connection)
    }

    /** 连接时补录的密码：落凭据库，之后同一连接不再询问。 */
    fun savePassword(connection: Connection, password: String) {
        ensureLoaded()
        (repository as? PersistentConnectionRepository)?.savePassword(connection, password)
    }

    /** RUN 时按名称或 `user@host:port` 反查连接；找不到返回 null。 */
    fun findByTarget(target: String): Connection? {
        val key = target.trim()
        if (key.isEmpty()) return null
        return connections.firstOrNull { it.name == key || it.endpoint == key }
    }

    /** 只在第一次真正需要数据时加载，避开类初始化阶段对平台服务的访问。 */
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        sync()
        repository.addListener { sync() }
    }

    private fun sync() {
        state.clear()
        state.addAll(repository.connections())
    }

    /** id 需要稳定：持久化后再次启动时用它关联凭据库里的密码。 */
    private fun newId(index: Int): String {
        val existing = repository.connections().mapTo(mutableSetOf()) { it.id }
        var candidate = "conn-$index"
        var suffix = index
        while (candidate in existing) {
            suffix++
            candidate = "conn-$suffix"
        }
        return candidate
    }
}
