package talkingshell.ide.persistence

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.PathManager
import talkingshell.core.model.Connection
import talkingshell.core.persistence.ConnectionCodec
import talkingshell.core.repository.ConnectionRepository
import java.nio.file.Files
import java.nio.file.Path

/**
 * 连接仓储的持久化实现：
 * - 连接元数据（id/名称/用户/主机/端口/协议）以 TSV 写入 `<IDE 配置目录>/talkingshell/links.tsv`，
 *   每次增删立即落盘，不依赖 IDE 退出时的 flush；
 * - 密码不落明文，按连接 id 单独存进 IDE 凭据库（[PasswordSafe]）。
 *
 * 换实现（数据库、远程配置等）时只需要再写一个 [ConnectionRepository]，UI 不用改。
 *
 * 存储文件可通过构造参数注入，便于在无 IDE 环境下做单元测试。
 */
internal class PersistentConnectionRepository(
    private val storageFile: Path = defaultStorageFile(),
) : ConnectionRepository {

    private val items = mutableListOf<Connection>()
    private val listeners = mutableListOf<() -> Unit>()

    init {
        reload()
    }

    override fun connections(): List<Connection> = items.toList()

    override fun add(connection: Connection) {
        items += connection
        storePassword(connection)
        persist()
        notifyChanged()
    }

    override fun remove(connection: Connection) {
        if (items.remove(connection)) {
            clearPassword(connection.id)
            persist()
            notifyChanged()
        }
    }

    /** 只更新内存中连接的密码字段并落凭据库，供连接时补录密码使用。 */
    fun savePassword(connection: Connection, password: String) {
        val index = items.indexOfFirst { it.id == connection.id }
        if (index < 0) return
        items[index] = connection.copy(password = password)
        storePassword(items[index])
        notifyChanged()
    }

    override fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun reload() {
        val raw = runCatching {
            if (Files.exists(storageFile)) Files.readString(storageFile) else ""
        }.getOrDefault("")

        items.clear()
        items += ConnectionCodec.decode(raw).map { it.copy(password = readPassword(it.id)) }
    }

    private fun persist() {
        runCatching {
            storageFile.parent?.let { Files.createDirectories(it) }
            Files.writeString(storageFile, ConnectionCodec.encode(items))
        }
    }

    private fun storePassword(connection: Connection) {
        if (connection.password.isBlank()) return
        runCatching {
            PasswordSafe.instance.setPassword(credentialAttributes(connection.id), connection.password)
        }
    }

    private fun clearPassword(id: String) {
        runCatching { PasswordSafe.instance.setPassword(credentialAttributes(id), null) }
    }

    private fun readPassword(id: String): String = runCatching {
        PasswordSafe.instance.getPassword(credentialAttributes(id))
    }.getOrNull().orEmpty()

    private fun credentialAttributes(id: String) = CredentialAttributes("$CREDENTIAL_SERVICE_PREFIX$id")

    private fun notifyChanged() {
        listeners.toList().forEach { it() }
    }

    private companion object {
        const val CREDENTIAL_SERVICE_PREFIX = "TalkingShell.link."

        fun defaultStorageFile(): Path =
            PathManager.getConfigDir().resolve("talkingshell").resolve("links.tsv")
    }
}
