package talkingshell.core.agent

/**
 * 插件只需要拼装 chat 请求、读取 `content` 字段，不值得为此引入完整 JSON 依赖。
 * 这里实现 JSON 的写入与解析子集：对象、数组、字符串、数字、布尔、null。
 */
object MiniJson {

    fun escape(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
            }
        }
        append('"')
    }

    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is String -> escape(value)
        is Boolean, is Number -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) ->
            escape(k?.toString().orEmpty()) + ":" + stringify(v)
        }
        is Iterable<*> -> value.joinToString(",", "[", "]") { stringify(it) }
        else -> escape(value.toString())
    }

    fun parse(text: String): Any? = Parser(text).run {
        val result = parseValue()
        skipWhitespace()
        require(end()) { "JSON 尾部存在多余内容" }
        result
    }

    fun map(value: Any?): Map<*, *>? = value as? Map<*, *>

    fun list(value: Any?): List<*>? = value as? List<*>

    fun string(value: Any?): String? = value as? String

    private class Parser(private val text: String) {
        private var pos = 0

        fun end(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            require(!end()) { "JSON 意外结束" }
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> parseNumber()
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            require(text.startsWith(word, pos)) { "JSON 字面量非法，位置 $pos" }
            pos += word.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (!end() && text[pos] == '}') {
                pos++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                result[key] = parseValue()
                skipWhitespace()
                when (next()) {
                    '}' -> return result
                    ',' -> continue
                    else -> error("JSON 对象缺少 ',' 或 '}'，位置 $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val result = mutableListOf<Any?>()
            skipWhitespace()
            if (!end() && text[pos] == ']') {
                pos++
                return result
            }
            while (true) {
                result += parseValue()
                skipWhitespace()
                when (next()) {
                    ']' -> return result
                    ',' -> continue
                    else -> error("JSON 数组缺少 ',' 或 ']'，位置 $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (!end()) {
                val c = next()
                when {
                    c == '"' -> return out.toString()
                    c != '\\' -> out.append(c)
                    else -> when (val escaped = next()) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> out.append(readHex4().toChar())
                        else -> error("JSON 转义非法：\\$escaped")
                    }
                }
            }
            error("JSON 字符串未闭合")
        }

        private fun readHex4(): Int {
            require(pos + 4 <= text.length) { "JSON unicode 转义不完整" }
            val code = text.substring(pos, pos + 4).toIntOrNull(16)
                ?: error("JSON unicode 转义非法：${text.substring(pos, pos + 4)}")
            pos += 4
            return code
        }

        private fun parseNumber(): Number {
            val start = pos
            while (!end() && (text[pos].isDigit() || text[pos] in "+-.eE")) pos++
            val raw = text.substring(start, pos)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: error("JSON 数字非法：$raw")
        }

        private fun expect(expected: Char) {
            require(next() == expected) { "JSON 期望 '$expected'，位置 ${pos - 1}" }
        }

        private fun next(): Char {
            require(!end()) { "JSON 意外结束" }
            return text[pos++]
        }
    }
}
