package talkingshell.core.vt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VtScreenTest {

    /** 快照拼回纯文本，方便断言字符位置与擦除结果。 */
    private fun VtScreen.text(): String =
        snapshot().joinToString("\n") { line -> line.runs.joinToString("") { it.text } }

    @Test
    fun `plain text wraps at column width`() {
        val screen = VtScreen(cols = 5, rows = 4)
        screen.write("abcdefg")

        assertEquals("abcde\nfg", screen.text())
    }

    @Test
    fun `carriage return overwrites the same line`() {
        // 进度条：\r 回到行首再写，终端里看到的是最后一次
        val screen = VtScreen(cols = 20, rows = 3)
        screen.write("10%\r")
        screen.write("55%\r")
        screen.write("100%")

        assertEquals("100%", screen.text())
    }

    @Test
    fun `sgr colors are captured per run`() {
        val screen = VtScreen(cols = 20, rows = 3)
        screen.write("\u001B[31mred\u001B[0m plain")

        val runs = screen.snapshot().single().runs
        assertEquals("red", runs.first().text)
        assertEquals(VtPalette.color(1), runs.first().fg)
        assertTrue(runs.last().text.contains("plain"))
        assertEquals(null, runs.last().fg)
    }

    @Test
    fun `bold and underline flags survive`() {
        val screen = VtScreen(cols = 20, rows = 3)
        screen.write("\u001B[1;4mhi\u001B[22;24m ok")

        val runs = screen.snapshot().single().runs
        assertEquals(VtAttr.BOLD or VtAttr.UNDERLINE, runs.first().attrs)
        assertEquals(0, runs.last().attrs)
    }

    @Test
    fun `erase display clears previous output`() {
        val screen = VtScreen(cols = 10, rows = 4)
        screen.write("old\nlines")
        screen.write("\u001B[2J\u001B[Hnew")

        assertEquals("new", screen.text())
    }

    @Test
    fun `cursor positioning writes at the requested cell`() {
        val screen = VtScreen(cols = 10, rows = 4)
        // 先铺满一行空格，再用 CUP 定位覆盖中间
        screen.write("0123456789")
        screen.write("\u001B[1;4Habc")

        assertEquals("012abc6789", screen.text())
    }

    @Test
    fun `erase to end of line keeps the prefix`() {
        val screen = VtScreen(cols = 10, rows = 4)
        screen.write("abcdefghij\u001B[1;5H\u001B[K")

        assertEquals("abcd", screen.text())
    }

    @Test
    fun `scrolling pushes finished lines into scrollback`() {
        val screen = VtScreen(cols = 10, rows = 2)
        // PTY 输出是 \r\n：LF 只负责下行，列位置靠 CR 归零
        screen.write("1\r\n2\r\n3\r\n4")

        // 2 行屏幕 + 回滚，快照里应能看到全部四行
        assertEquals(listOf("1", "2", "3", "4"), screen.snapshot().map { line ->
            line.runs.joinToString("") { it.text }
        })
    }

    @Test
    fun `excessive csi repeat counts are capped`() {
        val scroll = VtScreen(cols = 10, rows = 3)
        scroll.write("line\u001B[999999999S\u001B[2J\u001B[HOK")
        assertEquals("OK", scroll.text())

        val insert = VtScreen(cols = 10, rows = 3)
        insert.write("\u001B[999999999L\rOK")
        assertEquals("OK", insert.text())
    }

    @Test
    fun `line count keeps history while snapshot is capped`() {
        val screen = VtScreen(cols = 10, rows = 2)
        screen.write("a\r\nb\r\nc\r\nd")

        // 数据都在（回滚 + 当前屏），渲染只取最后两行
        assertEquals(4, screen.lineCount)
        assertEquals(listOf("c", "d"), screen.snapshot(2).map { line ->
            line.runs.joinToString("") { it.text }
        })
    }

    @Test
    fun `short output is not mistaken for hidden lines`() {
        // 视口 50 行、只有一行内容：不能因为空白行就提示「前 N 行已省略」
        val screen = VtScreen(cols = 80, rows = 50)
        screen.write("file-a  file-b\r\n")

        assertEquals(1, screen.contentLineCount)
        assertEquals(listOf("file-a  file-b"), screen.snapshot(24).map { line ->
            line.runs.joinToString("") { it.text }
        })
    }

    @Test
    fun `alternate screen hides main content and restores it`() {
        val screen = VtScreen(cols = 10, rows = 2)
        screen.write("main")
        screen.write("\u001B[?1049h")
        screen.write("fullscreen")
        assertEquals("fullscreen", screen.text())

        screen.write("\u001B[?1049l")
        assertEquals("main", screen.text())
    }

    @Test
    fun `backspace removes the previous character`() {
        val screen = VtScreen(cols = 10, rows = 2)
        screen.write("ab\u0008c")

        assertEquals("ac", screen.text())
    }

    @Test
    fun `escape sequences split across chunks are still parsed`() {
        val screen = VtScreen(cols = 10, rows = 2)
        screen.write("\u001B[3")
        screen.write("1mhi")

        assertEquals(VtPalette.color(1), screen.snapshot().single().runs.first().fg)
    }
}
