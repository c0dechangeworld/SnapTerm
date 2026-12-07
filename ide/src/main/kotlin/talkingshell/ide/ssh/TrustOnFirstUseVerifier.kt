package talkingshell.ide.ssh

import com.intellij.openapi.diagnostic.Logger
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier
import org.apache.sshd.client.keyverifier.ServerKeyVerifier
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.common.config.keys.PublicKeyEntry
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.PublicKey
import java.util.concurrent.ConcurrentHashMap

/**
 * 主机密钥问题登记处。
 *
 * [ServerKeyVerifier] 只能返回 true/false，没法携带原因；这里把「密钥不一致」的原因记下来，
 * 面板采样失败时优先展示这条，而不是笼统的 `Server key rejected`。
 */
internal object HostKeyIssues {

    private val issues = ConcurrentHashMap<String, String>()

    fun record(host: String, message: String) {
        issues[host] = message
    }

    /** 取出并清除（只提示一次）。 */
    fun consume(host: String): String? = issues.remove(host)
}

/**
 * 首次信任（TOFU）主机密钥校验：
 *
 * - 已有记录且密钥匹配 → 放行；
 * - 已有记录但密钥不一致 → **拒绝**，并登记原因（可能是中间人攻击或服务器重装）；
 * - 没有记录 → 放行，并把该主机的密钥**追加**到 known_hosts，下次即可校验。
 *
 * 解析与匹配交给 MINA 的 [KnownHostsServerKeyVerifier]（支持 `[host]:port` 与 hashed 条目），
 * 这里只通过一个会“报备”的委托 verifier 来判断是不是首次连接。
 */
internal class TrustOnFirstUseVerifier(
    private val knownHostsFile: Path,
) : ServerKeyVerifier {

    private val log = Logger.getInstance(TrustOnFirstUseVerifier::class.java)
    private val recordingDelegate = RecordingDelegate()
    private val knownHosts = KnownHostsServerKeyVerifier(recordingDelegate, knownHostsFile)

    override fun verifyServerKey(
        session: ClientSession,
        remoteAddress: SocketAddress,
        serverKey: PublicKey,
    ): Boolean {
        val hostKey = hostKeyOf(session)
        recordingDelegate.unknownHostSeen = false

        val accepted = runCatching { knownHosts.verifyServerKey(session, remoteAddress, serverKey) }
            .getOrElse { error ->
                log.info("TalkingShell: known_hosts check failed for ${hostKey ?: remoteAddress}", error)
                true // 读不到 known_hosts 时不要挡住用户
            }

        return when {
            !accepted -> {
                val host = plainHost(session) ?: hostKey ?: remoteAddress.toString()
                HostKeyIssues.record(host, HOST_KEY_MISMATCH)
                log.warn("TalkingShell: $HOST_KEY_MISMATCH · $host")
                false
            }

            recordingDelegate.unknownHostSeen -> {
                if (hostKey != null) appendKnownHost(hostKey, serverKey)
                true
            }

            else -> true
        }
    }

    private fun appendKnownHost(hostKey: String, serverKey: PublicKey) {
        val entry = runCatching { PublicKeyEntry.toString(serverKey) }.getOrNull() ?: return
        runCatching {
            knownHostsFile.parent?.let { Files.createDirectories(it) }
            Files.writeString(
                knownHostsFile,
                "$hostKey $entry${System.lineSeparator()}",
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
            )
        }.onFailure { log.info("TalkingShell: failed to record host key for $hostKey", it) }
    }

    /** known_hosts 里的主机字段：非 22 端口写成 `[host]:port`。 */
    private fun hostKeyOf(session: ClientSession): String? {
        val address = session.connectAddress as? InetSocketAddress ?: return null
        val host = address.hostString
        return if (address.port == DEFAULT_PORT) host else "[$host]:${address.port}"
    }

    private fun plainHost(session: ClientSession): String? =
        (session.connectAddress as? InetSocketAddress)?.hostString

    /** 只用来判断「known_hosts 里没有这台主机」：被调用即说明没匹配到记录。 */
    private class RecordingDelegate : ServerKeyVerifier {

        @Volatile
        var unknownHostSeen: Boolean = false

        override fun verifyServerKey(
            session: ClientSession,
            remoteAddress: SocketAddress,
            serverKey: PublicKey,
        ): Boolean {
            unknownHostSeen = true
            return true
        }
    }

    private companion object {
        const val DEFAULT_PORT = 22
        const val HOST_KEY_MISMATCH = "主机密钥与 known_hosts 记录不一致，可能被中间人攻击或服务器已重装"
    }
}
