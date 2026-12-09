package talkingshell.core.persistence

import talkingshell.core.model.ComposePreset

/**
 * compose 组合的极简文本序列化：一行一条，字段 TAB 分隔，反斜杠 / TAB / 换行做转义。
 *
 * 与 [ConnectionCodec] / [ModelProfileCodec] 同一套格式，便于 core 单独测试。
 * token 列表用「数量 + 逐项字段」编码，不需要额外列表分隔符，用户输入里出现任意字符都不会串位。
 */
object ComposePresetCodec {

    private const val FIELD_SEPARATOR = '\t'
    private const val RECORD_SEPARATOR = '\n'
    private const val MAX_TOKENS = 10_000

    fun encode(presets: List<ComposePreset>): String =
        presets.joinToString(RECORD_SEPARATOR.toString()) { preset ->
            buildList {
                add(escape(preset.id))
                add(preset.targetTokens.size.toString())
                addAll(preset.targetTokens.map(::escape))
                add(escape(preset.target))
                add(preset.actionTokens.size.toString())
                addAll(preset.actionTokens.map(::escape))
                add(escape(preset.action))
            }.joinToString(FIELD_SEPARATOR.toString())
        }

    fun decode(raw: String): List<ComposePreset> =
        raw.split(RECORD_SEPARATOR).mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            // 显式 limit：action 为空时记录以 TAB 结尾，不能依赖 split 默认对尾空字段的处理
            val fields = line.split(FIELD_SEPARATOR, limit = Int.MAX_VALUE)
            var cursor = 0

            fun next(): String? = fields.getOrNull(cursor++)
            fun count(): Int? = next()?.toIntOrNull()?.takeIf { it in 0..MAX_TOKENS }
            fun tokens(amount: Int): List<String>? {
                // 先确认剩余字段够用：损坏记录里的巨大 count 不能触发预分配
                if (amount > fields.size - cursor) return null
                val result = ArrayList<String>(amount)
                var index = 0
                while (index < amount) {
                    result.add(unescape(next() ?: return null))
                    index++
                }
                return result
            }

            val id = unescape(next() ?: return@mapNotNull null)
            if (id.isBlank()) return@mapNotNull null
            val targetCount = count() ?: return@mapNotNull null
            val targetTokens = tokens(targetCount) ?: return@mapNotNull null
            val target = unescape(next() ?: return@mapNotNull null)
            val actionCount = count() ?: return@mapNotNull null
            val actionTokens = tokens(actionCount) ?: return@mapNotNull null
            val action = unescape(next() ?: return@mapNotNull null)
            ComposePreset(id, targetTokens, target, actionTokens, action)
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
