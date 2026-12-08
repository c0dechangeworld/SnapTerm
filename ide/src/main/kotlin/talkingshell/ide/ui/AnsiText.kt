package talkingshell.ide.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/**
 * 把带 ANSI 颜色/样式的终端输出渲染成等宽富文本。
 *
 * 只保留**样式**类序列（SGR，`ESC[...m`：颜色、粗体、暗色、下划线、反显），
 * 光标移动、清屏、OSC 标题等一律丢掉——那些需要真正的终端缓冲区，
 * 在文本块里渲染只会变成乱码。
 *
 * 支持的写法：
 * - `30..37` / `90..97` 基本色与亮色，`40..47` / `100..107` 背景色；
 * - `38;5;n` / `48;5;n` 256 色，`38;2;r;g;b` / `48;2;r;g;b` 真彩色（`:` 分隔也认）；
 * - `1` 粗体、`2` 暗色、`4` 下划线、`7` 反显、`22`/`24`/`39`/`49` 复位对应项、`0` 全复位。
 *
 * [Style.primary] 作为默认前景色：输出里没指定颜色的部分跟正文同一个颜色。
 */
internal fun ansiAnnotated(raw: String, style: Style): AnnotatedString = buildAnnotatedString {
    var fgColor: Color? = null
    var bgColor: Color? = null
    var bold = false
    var dim = false
    var underline = false

    fun span(): SpanStyle {
        val base = fgColor ?: style.primary
        return SpanStyle(
            color = if (dim) base.copy(alpha = 0.68f) else base,
            background = bgColor ?: Color.Unspecified,
            fontWeight = if (bold) FontWeight.Bold else null,
            textDecoration = if (underline) TextDecoration.Underline else null,
        )
    }

    val run = StringBuilder()

    fun flush() {
        if (run.isEmpty()) return
        // 没有任何样式时直接用外层 Text 的颜色，别让 span 把基础透明度盖掉
        if (fgColor == null && bgColor == null && !bold && !dim && !underline) {
            append(run.toString())
        } else {
            // Builder 没有 append(text, style) 重载：先写入再给这段区间加样式
            val start = length
            append(run.toString())
            addStyle(span(), start, length)
        }
        run.setLength(0)
    }

    fun applySgr(params: List<Int>) {
        var k = 0
        while (k < params.size) {
            when (val p = params[k]) {
                0 -> {
                    fgColor = null
                    bgColor = null
                    bold = false
                    dim = false
                    underline = false
                }

                1 -> bold = true
                2 -> dim = true
                4 -> underline = true
                22 -> {
                    bold = false
                    dim = false
                }

                24 -> underline = false
                7 -> {
                    val previous = fgColor
                    fgColor = bgColor ?: Color.Unspecified
                    bgColor = previous
                }

                27 -> Unit
                39 -> fgColor = null
                49 -> bgColor = null

                in 30..37 -> fgColor = ansiPalette(p - 30)
                in 90..97 -> fgColor = ansiPalette(p - 90 + 8)
                in 40..47 -> bgColor = ansiPalette(p - 40)
                in 100..107 -> bgColor = ansiPalette(p - 100 + 8)

                // 38/48 是扩展色入口，紧跟 5;n（256 色）或 2;r;g;b（真彩）
                38, 48 -> {
                    val isForeground = p == 38
                    when (params.getOrNull(k + 1)) {
                        5 -> {
                            val index = params.getOrNull(k + 2)
                            if (index != null) {
                                if (isForeground) fgColor = ansiPalette(index) else bgColor = ansiPalette(index)
                            }
                            k += 2
                        }

                        2 -> {
                            val r = params.getOrNull(k + 2) ?: 0
                            val g = params.getOrNull(k + 3) ?: 0
                            val b = params.getOrNull(k + 4) ?: 0
                            val color = Color(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
                            if (isForeground) fgColor = color else bgColor = color
                            k += 4
                        }

                        else -> Unit
                    }
                }
            }
            k++
        }
    }

    var index = 0
    while (index < raw.length) {
        val char = raw[index]
        if (char == '\u001B') {
            flush()
            index++
            if (index >= raw.length) break
            when (val type = raw[index]) {
                '[' -> {
                    var cursor = index + 1
                    val params = StringBuilder()
                    while (cursor < raw.length && raw[cursor] !in '\u0040'..'\u007E') {
                        params.append(raw[cursor])
                        cursor++
                    }
                    if (cursor >= raw.length) {
                        index = cursor
                        break
                    }
                    if (raw[cursor] == 'm') applySgr(parseSgrParams(params.toString()))
                    index = cursor + 1
                }

                ']' -> {
                    // OSC：吃到 BEL 或 ESC \ 为止（窗口标题之类，整段丢掉）
                    var cursor = index + 1
                    while (cursor < raw.length) {
                        if (raw[cursor] == '\u0007') {
                            cursor++
                            break
                        }
                        if (raw[cursor] == '\u001B' && cursor + 1 < raw.length && raw[cursor + 1] == '\\') {
                            cursor += 2
                            break
                        }
                        cursor++
                    }
                    index = cursor
                }

                else -> index += if (type == '(' || type == ')' || type == '#') 2 else 1
            }
            continue
        }

        when {
            char == '\u0007' || char == '\u0000' || char == '\r' -> index++

            char == '\b' -> {
                if (run.isNotEmpty()) run.setLength(run.length - 1)
                index++
            }

            char < ' ' && char != '\n' && char != '\t' -> index++

            else -> {
                run.append(char)
                index++
            }
        }
    }
    flush()
}

/** `38;5;196` 与 `38:5:196` 都归一成参数列表。 */
private fun parseSgrParams(raw: String): List<Int> =
    raw.split(';', ':')
        .map { it.trim() }
        .map { if (it.isEmpty()) 0 else it.toIntOrNull() ?: 0 }

/** xterm 基础 16 色。 */
private val basicPalette = arrayOf(
    Color(0xFF000000), Color(0xFFCD0000), Color(0xFF00CD00), Color(0xFFCDCD00),
    Color(0xFF0000EE), Color(0xFFCD00CD), Color(0xFF00CDCD), Color(0xFFE5E5E5),
    Color(0xFF7F7F7F), Color(0xFFFF0000), Color(0xFF00FF00), Color(0xFFFFFF00),
    Color(0xFF5C5CFF), Color(0xFFFF00FF), Color(0xFF00FFFF), Color(0xFFFFFFFF),
)

/** 256 色：前 16 个基本色，16~231 是 6×6×6 色立方，232~255 是灰阶。 */
private fun ansiPalette(index: Int): Color {
    if (index < 0) return basicPalette[7]
    if (index < 16) return basicPalette[index]
    if (index < 232) {
        val steps = intArrayOf(0, 95, 135, 175, 215, 255)
        val value = index - 16
        return Color(
            steps[value / 36],
            steps[(value % 36) / 6],
            steps[value % 6],
        )
    }
    if (index < 256) {
        val level = 8 + (index - 232) * 10
        return Color(level, level, level)
    }
    return basicPalette[7]
}
