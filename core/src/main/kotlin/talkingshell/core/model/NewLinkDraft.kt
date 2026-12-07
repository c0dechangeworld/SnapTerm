package talkingshell.core.model

/**
 * 新建连接的原始输入。
 *
 * 目前只收集主机地址、用户名、密码、端口四项；
 * 校验与到 [Connection] 的转换都留在 core，UI 只负责收集字符串。
 */
data class NewLinkDraft(
    val host: String = "",
    val user: String = "",
    val password: String = "",
    val port: String = "",
) {

    /** 合法端口，非法或空时返回 null。 */
    fun portOrNull(): Int? = port.trim().toIntOrNull()?.takeIf { it in PORT_RANGE }

    /** 第一条校验错误信息，全部合法时返回 null。 */
    fun errorOrNull(): String? = when {
        host.isBlank() -> "主机地址不能为空"
        port.isBlank() -> "端口不能为空"
        portOrNull() == null -> "端口需为 1-$PORT_MAX 之间的数字"
        else -> null
    }

    /** 只有校验通过后才应调用；非法端口会退回默认端口。 */
    fun toConnection(id: String): Connection {
        val trimmedHost = host.trim()
        val trimmedUser = user.trim()
        return Connection(
            id = id,
            name = if (trimmedUser.isBlank()) trimmedHost else "$trimmedUser@$trimmedHost",
            user = trimmedUser,
            host = trimmedHost,
            port = portOrNull() ?: DEFAULT_PORT,
            protocol = ConnectionProtocol.SSH,
            password = password,
            online = false,
        )
    }

    companion object {
        const val DEFAULT_PORT = 22
        const val PORT_MAX = 65535
        private val PORT_RANGE = 1..PORT_MAX
    }
}
