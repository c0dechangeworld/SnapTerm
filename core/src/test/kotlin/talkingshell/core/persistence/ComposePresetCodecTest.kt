package talkingshell.core.persistence

import talkingshell.core.model.ComposePreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComposePresetCodecTest {

    @Test
    fun `round trip keeps tokens and free text`() {
        val presets = listOf(
            ComposePreset(
                id = "compose-1",
                targetTokens = listOf("prod-web-01", "prod-db-01"),
                actionTokens = listOf("@work-gpt"),
                action = "检查磁盘",
            ),
            ComposePreset(
                id = "compose-2",
                target = "10.0.0.12",
                actionTokens = listOf("/ops"),
            ),
        )

        assertEquals(presets, ComposePresetCodec.decode(ComposePresetCodec.encode(presets)))
    }

    @Test
    fun `trailing empty fields survive a round trip`() {
        // 只保存 target（打开 shell）时，token 列表与 action 都是空字段，记录以 TAB 结尾
        val presets = listOf(
            ComposePreset(id = "compose-1", targetTokens = listOf("prod-web-01")),
            ComposePreset(id = "compose-2", target = "10.0.0.12"),
        )

        assertEquals(presets, ComposePresetCodec.decode(ComposePresetCodec.encode(presets)))
    }

    @Test
    fun `special characters survive escaping`() {
        val preset = ComposePreset(
            id = "compose-\t1",
            targetTokens = listOf("a\\b", "tab\tname"),
            target = "multi\nline",
            actionTokens = listOf("@my model"),
            action = "echo \\ path",
        )

        val decoded = ComposePresetCodec.decode(ComposePresetCodec.encode(listOf(preset))).single()

        assertEquals(preset, decoded)
    }

    @Test
    fun `carriage returns survive escaping`() {
        // 粘贴 Windows 换行的文本时字段里会带 CR：不转义就会被 XML 归一成 LF，把记录截成两行
        val preset = ComposePreset(id = "compose-1", target = "win\r\nline", action = "a\rb")
        val raw = ComposePresetCodec.encode(listOf(preset))

        assertTrue(!raw.contains('\r'))
        assertEquals(preset, ComposePresetCodec.decode(raw).single())
    }

    @Test
    fun `corrupt huge count is rejected before allocating`() {
        // 损坏记录里的 count 不能让 ArrayList 预分配出巨大数组
        val raw = "compose-1\t999999999\ttoken"
        assertTrue(ComposePresetCodec.decode(raw).isEmpty())

        val exceeding = "compose-1\t10001\ttoken"
        assertTrue(ComposePresetCodec.decode(exceeding).isEmpty())
    }

    @Test
    fun `blank and malformed lines are ignored`() {
        val raw = listOf(
            "compose-1\t1\tprod-web-01\t\t1\t@work-gpt\t检查磁盘",
            "",
            "broken-line",
            "compose-bad\t2\tonly-one",
            "\t0\t\t0\t",
        ).joinToString("\n")

        val decoded = ComposePresetCodec.decode(raw)

        assertEquals(1, decoded.size)
        assertEquals("compose-1", decoded.single().id)
        assertEquals(listOf("prod-web-01"), decoded.single().targetTokens)
        assertEquals("检查磁盘", decoded.single().action)
    }

    @Test
    fun `empty input decodes to empty list`() {
        assertTrue(ComposePresetCodec.decode("").isEmpty())
        assertTrue(ComposePresetCodec.decode(ComposePresetCodec.encode(emptyList())).isEmpty())
    }
}
