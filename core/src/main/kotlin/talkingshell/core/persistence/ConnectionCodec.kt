package talkingshell.core.persistence

import talkingshell.core.model.Connection
import talkingshell.core.model.ConnectionProtocol

/**
 * 连接的极简文本序列化：一行一条，字段用 TAB 分隔，反斜杠 / TAB / 换行做转义。
 *
 * 不依赖任何第三方库，便于 core 单独测试。
 * 密码不参与序列化——明文落盘不安全，由 ide 层放进 IDE 凭据库。
 */
object ConnectionCodec {

    private const val FIELD_SEPARATOR = '\t'
    private const val RECORD_SEPARATOR = '\n'
    private const val FIELD_COUNT = 6

    fun encode(connections: List<Connection>): String =
        connections.joinToString(RECORD_SEPARATOR.toString()) { connection ->
            listOf(
                connection.id,
                connection.name,
                connection.user,
                connection.host,
                connection.port.toString(),
                connection.protocol.name,
            ).joinToString(FIELD_SEPARATOR.toString()) { escape(it) }
        }

    fun decode(raw: String): List<Connection> =
        raw.split(RECORD_SEPARATOR).mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null

            val fields = line.split(FIELD_SEPARATOR, limit = FIELD_COUNT).map { unescape(it) }
            if (fields.size < FIELD_COUNT) return@mapNotNull null

            Connection(
                id = fields[0],
                name = fields[1],
                user = fields[2],
                host = fields[3],
                port = fields[4].toIntOrNull() ?: 22,
                protocol = runCatching { ConnectionProtocol.valueOf(fields[5]) }
                    .getOrDefault(ConnectionProtocol.SSH),
                online = false,
            )
        }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                else -> append(char)
            }
        }
    }

    private fun unescape(value: String): String = buildString(value.length) {
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '\\' && index + 1 < value.length) {
                when (val next = value[index + 1]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(next)
                }
                index += 2
            } else {
                append(char)
                index++
            }
        }
    }
}
