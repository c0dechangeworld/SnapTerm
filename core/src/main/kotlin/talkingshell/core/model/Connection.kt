package talkingshell.core.model

/** 连接使用的终端协议。 */
enum class ConnectionProtocol {
    SSH,
    TELNET,
    LOCAL,
}

/**
 * 一条终端连接配置。
 *
 * 纯数据对象：不依赖 IntelliJ Platform，也不依赖任何 UI 框架，方便测试与复用。
 */
data class Connection(
    val id: String,
    val name: String,
    val user: String,
    val host: String,
    val port: Int,
    val protocol: ConnectionProtocol = ConnectionProtocol.SSH,
    val password: String = "",
    val online: Boolean = false,
) {

    /** 展示用的端点串，例如 `root@10.0.0.12:22`；本机连接固定显示为 `local`。 */
    val endpoint: String
        get() = if (protocol == ConnectionProtocol.LOCAL) {
            "local"
        } else if (user.isBlank()) {
            "$host:$port"
        } else {
            "$user@$host:$port"
        }
}
