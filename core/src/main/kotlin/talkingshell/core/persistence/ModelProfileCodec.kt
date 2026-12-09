package talkingshell.core.persistence

import talkingshell.core.model.ModelProfile

/**
 * 模型配置的 TSV 序列化：一行一条，字段用 TAB 分隔，反斜杠 / TAB / 换行 / 回车做转义。
 *
 * 与 [ConnectionCodec] 同一套极简格式，便于 core 单独测试。
 * API key 不参与序列化——它由 ide 层放进 IDE 凭据库。
 */
object ModelProfileCodec {

    private const val FIELD_SEPARATOR = '\t'
    private const val RECORD_SEPARATOR = '\n'
    private const val FIELD_COUNT = 5

    fun encode(profiles: List<ModelProfile>): String =
        profiles.joinToString(RECORD_SEPARATOR.toString()) { profile ->
            listOf(profile.id, profile.name, profile.library, profile.model, profile.baseUrl)
                .joinToString(FIELD_SEPARATOR.toString()) { escape(it) }
        }

    fun decode(raw: String): List<ModelProfile> =
        raw.split(RECORD_SEPARATOR).mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null

            val fields = line.split(FIELD_SEPARATOR, limit = FIELD_COUNT).map { unescape(it) }
            if (fields.size < FIELD_COUNT) return@mapNotNull null
            if (fields[0].isBlank()) return@mapNotNull null

            ModelProfile(
                id = fields[0],
                name = fields[1],
                library = fields[2],
                model = fields[3],
                baseUrl = fields[4],
            )
        }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                // \r 也要转义：属性值是 XML 文本，裸 CR 在存盘/读回时会被归一成 LF，记录会被截成两行
                '\r' -> append("\\r")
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
                    'r' -> append('\r')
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
