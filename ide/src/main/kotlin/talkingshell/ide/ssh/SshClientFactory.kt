package talkingshell.ide.ssh

import org.apache.sshd.client.SshClient
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier
import org.apache.sshd.client.keyverifier.ServerKeyVerifier
import org.apache.sshd.common.keyprovider.KeyIdentityProvider
import java.nio.file.Path
import java.nio.file.Paths

/**
 * 统一构造 SSH 客户端，避免 [SshClient.setUpDefaultClient] 默认行为带来的副作用：
 *
 * - **只用密码认证**：key identity provider 置空，不再尝试加载 `~/.ssh/id_*`
 *   （加密私钥加载失败会刷 `DefaultClientIdentitiesWatcher` 的 WARN）；
 * - **主机密钥校验**：走 [TrustOnFirstUseVerifier] —— 首次连接记录到 `~/.ssh/known_hosts`，
 *   之后密钥不一致直接拒绝。
 */
internal object SshClientFactory {

    fun createClient(): SshClient {
        val client = SshClient.setUpDefaultClient()
        client.keyIdentityProvider = KeyIdentityProvider.EMPTY_KEYS_PROVIDER
        client.serverKeyVerifier = buildVerifier()
        return client
    }

    private fun buildVerifier(): ServerKeyVerifier {
        val knownHosts = knownHostsFile() ?: return AcceptAllServerKeyVerifier.INSTANCE
        return TrustOnFirstUseVerifier(knownHosts)
    }

    private fun knownHostsFile(): Path? = runCatching {
        Paths.get(System.getProperty("user.home"), ".ssh", "known_hosts")
    }.getOrNull()
}
