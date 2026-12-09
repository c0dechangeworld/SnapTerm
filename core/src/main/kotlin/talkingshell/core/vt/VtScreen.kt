package talkingshell.core.vt

/** CSI 重复次数上限：防止 ESC[999999999S 这类序列拖死渲染线程。 */
private const val MAX_CSI_REPEAT = 10_000

/**
 * 最小 VT 屏幕模型：只实现命令输出会用到的那部分 ECMA-48。
 *
 * 目标不是做一个完整终端，而是让**块内输出**具备终端的核心语义：
 * 光标定位、擦除、行/字符插入删除、滚动、备用屏、SGR 颜色。
 * 这样 `\r` 原地刷新（进度条）、`top` 这类全屏程序的一帧、`clear` 之后的内容
 * 都能被正确解释，而不是当成一堆控制字符。
 *
 * 渲染侧只读 [snapshot]：拿到的是「样式已解析、字符已落到网格上」的行，
 * 不用再关心任何转义序列。纯逻辑，无 UI 依赖，可在 core 里单测。
 */
class VtScreen(
    val cols: Int,
    val rows: Int,
    private val scrollbackLimit: Int = 2000,
) {

    private class Cell(
        val ch: Char,
        val fg: Int?,
        val bg: Int?,
        val attrs: Int,
    )

    /** 当前画笔：前景/背景用 ARGB，null 表示跟随主题。 */
    private data class Pen(
        val fg: Int? = null,
        val bg: Int? = null,
        val attrs: Int = 0,
    )

    private class Buffer(val cols: Int, val rows: Int, val scrollbackLimit: Int) {
        val lines = Array(rows) { arrayOfNulls<Cell>(cols) }
        val scrollback = ArrayDeque<Array<Cell?>>()

        /** 整体上滚一行：顶部行进回滚缓冲，底部补空行。 */
        fun scrollUp() {
            scrollback.addLast(lines[0])
            while (scrollback.size > scrollbackLimit) scrollback.removeFirst()
            for (row in 0 until rows - 1) lines[row] = lines[row + 1]
            lines[rows - 1] = arrayOfNulls(cols)
        }

        fun scrollDown() {
            for (row in rows - 1 downTo 1) lines[row] = lines[row - 1]
            lines[0] = arrayOfNulls(cols)
        }

        fun clear() {
            for (row in 0 until rows) lines[row] = arrayOfNulls(cols)
        }
    }

    private var main = Buffer(cols, rows, scrollbackLimit)
    private var alt: Buffer? = null
    private var active = main

    private var cursorRow = 0
    private var cursorCol = 0
    private var pen = Pen()

    // 解析状态：转义序列可能被网络分片切开，状态要跨 write() 保留
    private var state = State.NORMAL
    private var csiParams = StringBuilder()
    private var savedCursor = 0 to 0

    private enum class State { NORMAL, ESCAPE, CSI, OSC }

    /** 喂一段原始输出（含 ANSI 控制序列）。 */
    fun write(text: CharSequence) {
        for (index in text.indices) {
            feed(text[index])
        }
    }

    private fun feed(ch: Char) {
        when (state) {
            State.NORMAL -> when {
                ch == '\u001B' -> state = State.ESCAPE
                ch == '\n' -> lineFeed()
                ch == '\r' -> cursorCol = 0
                ch == '\b' -> if (cursorCol > 0) cursorCol-- else Unit
                ch == '\t' -> cursorCol = minOf(cols - 1, (cursorCol / 8 + 1) * 8)
                ch < ' ' -> Unit
                else -> putChar(ch)
            }

            State.ESCAPE -> when (ch) {
                '[' -> {
                    state = State.CSI
                    csiParams.setLength(0)
                }

                ']' -> state = State.OSC
                // 其它两字节转义（字符集切换等）直接丢掉
                else -> state = State.NORMAL
            }

            State.CSI -> if (ch in '\u0040'..'\u007E') {
                applyCsi(csiParams.toString(), ch)
                state = State.NORMAL
            } else {
                if (csiParams.length < 64) csiParams.append(ch)
            }

            State.OSC -> when {
                ch == '\u0007' -> state = State.NORMAL
                ch == '\u001B' -> state = State.ESCAPE
            }
        }
    }

    private fun putChar(ch: Char) {
        if (cursorCol >= cols) {
            cursorCol = 0
            lineFeed()
        }
        active.lines[cursorRow][cursorCol] = Cell(ch, pen.fg, pen.bg, pen.attrs)
        cursorCol++
    }

    private fun lineFeed() {
        if (cursorRow == rows - 1) {
            active.scrollUp()
        } else {
            cursorRow++
        }
    }

    private fun applyCsi(raw: String, final: Char) {
        val privateMode = raw.startsWith("?")
        val params = raw.removePrefix("?")
            .split(';')
            .map { it.takeWhile { c -> c.isDigit() } }
            .map { it.toIntOrNull() ?: 0 }

        fun p(index: Int, fallback: Int = 1): Int =
            (params.getOrNull(index) ?: 0).let { if (it == 0) fallback else it }.coerceAtMost(MAX_CSI_REPEAT)

        when (final) {
            'm' -> applySgr(raw)

            'H', 'f' -> {
                cursorRow = (p(0) - 1).coerceIn(0, rows - 1)
                cursorCol = (p(1) - 1).coerceIn(0, cols - 1)
            }

            'A' -> cursorRow = (cursorRow - p(0)).coerceAtLeast(0)
            'B' -> cursorRow = (cursorRow + p(0)).coerceAtMost(rows - 1)
            'C' -> cursorCol = (cursorCol + p(0)).coerceAtMost(cols - 1)
            'D' -> cursorCol = (cursorCol - p(0)).coerceAtLeast(0)
            'G' -> cursorCol = (p(0) - 1).coerceIn(0, cols - 1)
            'd' -> cursorRow = (p(0) - 1).coerceIn(0, rows - 1)
            'E' -> {
                cursorRow = (cursorRow + p(0)).coerceAtMost(rows - 1)
                cursorCol = 0
            }

            'F' -> {
                cursorRow = (cursorRow - p(0)).coerceAtLeast(0)
                cursorCol = 0
            }

            'K' -> eraseLine(params.getOrNull(0) ?: 0)
            'J' -> eraseDisplay(params.getOrNull(0) ?: 0)

            'S' -> repeat(p(0)) { active.scrollUp() }
            'T' -> repeat(p(0)) { active.scrollDown() }

            'L' -> insertLines(p(0))
            'M' -> deleteLines(p(0))
            'P' -> deleteChars(p(0))
            '@' -> insertChars(p(0))
            'X' -> eraseChars(p(0))

            'h', 'l' -> if (privateMode && params.any { it == 1049 || it == 47 }) {
                if (final == 'h') enterAltScreen() else leaveAltScreen()
            }

            else -> Unit
        }
    }

    private fun eraseLine(mode: Int) {
        val line = active.lines[cursorRow]
        when (mode) {
            0 -> for (col in cursorCol until cols) line[col] = null
            1 -> for (col in 0..cursorCol.coerceAtMost(cols - 1)) line[col] = null
            else -> for (col in 0 until cols) line[col] = null
        }
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                eraseLine(0)
                for (row in cursorRow + 1 until rows) active.lines[row] = arrayOfNulls(cols)
            }

            1 -> {
                eraseLine(1)
                for (row in 0 until cursorRow) active.lines[row] = arrayOfNulls(cols)
            }

            else -> {
                active.clear()
                active.scrollback.clear()
                cursorRow = 0
                cursorCol = 0
            }
        }
    }

    private fun insertLines(count: Int) {
        repeat(count) {
            for (row in rows - 1 downTo cursorRow + 1) active.lines[row] = active.lines[row - 1]
            active.lines[cursorRow] = arrayOfNulls(cols)
        }
    }

    private fun deleteLines(count: Int) {
        repeat(count) {
            for (row in cursorRow until rows - 1) active.lines[row] = active.lines[row + 1]
            active.lines[rows - 1] = arrayOfNulls(cols)
        }
    }

    private fun deleteChars(count: Int) {
        val line = active.lines[cursorRow]
        for (col in cursorCol until cols) {
            val source = col + count
            line[col] = if (source < cols) line[source] else null
        }
    }

    private fun insertChars(count: Int) {
        val line = active.lines[cursorRow]
        for (col in cols - 1 downTo cursorCol) {
            val source = col - count
            line[col] = if (source >= cursorCol) line[source] else null
        }
    }

    private fun eraseChars(count: Int) {
        val line = active.lines[cursorRow]
        for (col in cursorCol until minOf(cols, cursorCol + count)) line[col] = null
    }

    private fun enterAltScreen() {
        savedCursor = cursorRow to cursorCol
        active = alt ?: Buffer(cols, rows, 0).also { alt = it }
        active.clear()
        cursorRow = 0
        cursorCol = 0
    }

    private fun leaveAltScreen() {
        active = main
        cursorRow = savedCursor.first.coerceIn(0, rows - 1)
        cursorCol = savedCursor.second.coerceIn(0, cols - 1)
    }

    private fun applySgr(raw: String) {
        val params = raw.split(';', ':')
            .map { it.trim() }
            .map { if (it.isEmpty()) 0 else it.toIntOrNull() ?: 0 }

        var fg = pen.fg
        var bg = pen.bg
        var attrs = pen.attrs
        var k = 0

        fun setAttr(bit: Int, on: Boolean) {
            attrs = if (on) attrs or bit else attrs and bit.inv()
        }

        while (k < params.size) {
            when (val p = params[k]) {
                0 -> {
                    fg = null
                    bg = null
                    attrs = 0
                }

                1 -> setAttr(VtAttr.BOLD, true)
                2 -> setAttr(VtAttr.DIM, true)
                4 -> setAttr(VtAttr.UNDERLINE, true)
                7 -> setAttr(VtAttr.INVERSE, true)
                22 -> {
                    setAttr(VtAttr.BOLD, false)
                    setAttr(VtAttr.DIM, false)
                }

                24 -> setAttr(VtAttr.UNDERLINE, false)
                27 -> setAttr(VtAttr.INVERSE, false)
                39 -> fg = null
                49 -> bg = null
                in 30..37 -> fg = VtPalette.color(p - 30)
                in 90..97 -> fg = VtPalette.color(p - 90 + 8)
                in 40..47 -> bg = VtPalette.color(p - 40)
                in 100..107 -> bg = VtPalette.color(p - 100 + 8)

                38, 48 -> {
                    val isFg = p == 38
                    when (params.getOrNull(k + 1)) {
                        5 -> {
                            params.getOrNull(k + 2)?.let { index ->
                                if (isFg) fg = VtPalette.color(index) else bg = VtPalette.color(index)
                            }
                            k += 2
                        }

                        2 -> {
                            val r = params.getOrNull(k + 2) ?: 0
                            val g = params.getOrNull(k + 3) ?: 0
                            val b = params.getOrNull(k + 4) ?: 0
                            val rgb = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or
                                (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
                            if (isFg) fg = rgb else bg = rgb
                            k += 4
                        }
                    }
                }
            }
            k++
        }
        pen = Pen(fg, bg, attrs)
    }

    /** 回滚缓冲 + 当前屏的总行数（含视口里的空白行）。 */
    val lineCount: Int
        get() = active.scrollback.size + active.lines.size

    /**
     * 真正的**内容**行数：从末尾往前找最后一条有内容的行。
     *
     * 视口固定 rows 行，内容不足时后面全是空白；直接拿 [lineCount] 做截断判断
     * 会出现「明明只有一行输出，却提示前 26 行已省略」的错。
     */
    val contentLineCount: Int
        get() {
            for (row in rows - 1 downTo 0) {
                val line = active.lines[row]
                if (line.any { it != null && it.ch != ' ' }) {
                    return active.scrollback.size + row + 1
                }
            }
            return active.scrollback.size
        }

    /**
     * 取一屏快照：回滚缓冲 + 当前屏，去掉尾部空白行。
     *
     * [maxLines] 限制渲染量：块内显示最近若干行，避免一次输出几千行把列表撑爆。
     */
    fun snapshot(maxLines: Int = 200): List<VtLine> {
        // 按**内容**行数切，不按视口行数：否则内容少时会从一堆空白行里取快照，结果为空
        val total = contentLineCount
        if (total == 0) return emptyList()

        // 只搬要走的那一段：流式输出时每次快照都复制整条回滚队列（最多 2000 行）太浪费
        val from = (total - maxLines).coerceAtLeast(0)
        val result = ArrayList<VtLine>(minOf(maxLines, total))

        var index = 0
        for (line in active.scrollback) {
            if (index >= from) result += toLine(line)
            index++
        }
        for (row in active.lines) {
            if (index >= from) result += toLine(row)
            index++
        }

        return result.dropLastWhile { line -> line.runs.isEmpty() }
    }

    private fun toLine(cells: Array<Cell?>): VtLine {
        val end = cells.indexOfLast { it != null && it.ch != ' ' } + 1
        if (end <= 0) return VtLine(emptyList())

        val runs = mutableListOf<VtRun>()
        val text = StringBuilder()
        var fg: Int? = null
        var bg: Int? = null
        var attrs = 0

        fun flushRun() {
            if (text.isEmpty()) return
            runs += VtRun(text.toString(), fg, bg, attrs)
            text.setLength(0)
        }

        for (index in 0 until end) {
            val cell = cells[index]
            if (cell == null) {
                // 空单元格按空格处理：排版需要保留位置
                if (fg != null || bg != null || attrs != 0) {
                    flushRun()
                    fg = null
                    bg = null
                    attrs = 0
                }
                text.append(' ')
                continue
            }
            if (cell.fg != fg || cell.bg != bg || cell.attrs != attrs) {
                flushRun()
                fg = cell.fg
                bg = cell.bg
                attrs = cell.attrs
            }
            text.append(cell.ch)
        }
        flushRun()
        return VtLine(runs)
    }
}

/** SGR 属性位。 */
object VtAttr {
    const val BOLD = 1
    const val DIM = 2
    const val UNDERLINE = 4
    const val INVERSE = 8
}

/** 渲染用的一行：若干同样式片段。 */
data class VtLine(val runs: List<VtRun>)

/** 一段同样式文本；颜色是 ARGB，null 表示跟随主题。 */
data class VtRun(val text: String, val fg: Int?, val bg: Int?, val attrs: Int)

/** xterm 调色板：16 基本色 + 6×6×6 色立方 + 24 级灰阶。 */
object VtPalette {

    private val basic = intArrayOf(
        0x000000, 0xCD0000, 0x00CD00, 0xCDCD00,
        0x0000EE, 0xCD00CD, 0x00CDCD, 0xE5E5E5,
        0x7F7F7F, 0xFF0000, 0x00FF00, 0xFFFF00,
        0x5C5CFF, 0xFF00FF, 0x00FFFF, 0xFFFFFF,
    )

    fun color(index: Int): Int {
        if (index < 0) return basic[7]
        if (index < 16) return basic[index]
        if (index < 232) {
            val steps = intArrayOf(0, 95, 135, 175, 215, 255)
            val value = index - 16
            val r = steps[value / 36]
            val g = steps[(value % 36) / 6]
            val b = steps[value % 6]
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        if (index < 256) {
            val level = 8 + (index - 232) * 10
            return (0xFF shl 24) or (level shl 16) or (level shl 8) or level
        }
        return basic[7]
    }
}
