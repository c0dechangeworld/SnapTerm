package talkingshell.core.persistence

import talkingshell.core.model.ComposePreset
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ComposePresetStoreTest {

    private fun tempFile() = Files.createTempDirectory("talkingshell-compose").resolve("compose.tsv")

    @Test
    fun `saved presets survive a new store instance`() {
        val file = tempFile()
        val presets = listOf(
            ComposePreset(id = "compose-1", targetTokens = listOf("prod-web-01"), action = "df -h"),
            ComposePreset(id = "compose-2", actionTokens = listOf("@work-gpt"), action = "检查磁盘"),
        )

        ComposePresetStore(file).save(presets)

        // 新实例模拟 IDE 重启：只认文件，不认内存
        assertEquals(presets, ComposePresetStore(file).load())
    }

    @Test
    fun `missing file loads as empty without throwing`() {
        val file = Files.createTempDirectory("talkingshell-compose").resolve("nope/compose.tsv")
        assertTrue(ComposePresetStore(file).load().isEmpty())
    }

    @Test
    fun `saving an empty list clears the file content`() {
        val file = tempFile()
        val store = ComposePresetStore(file)

        store.save(listOf(ComposePreset(id = "compose-1", target = "10.0.0.12")))
        store.save(emptyList())

        assertTrue(ComposePresetStore(file).load().isEmpty())
    }

    @Test
    fun `save leaves a complete file and no temporary files`() {
        val file = tempFile()
        val store = ComposePresetStore(file)
        val presets = listOf(
            ComposePreset(id = "compose-1", target = "10.0.0.12", action = "df -h"),
        )

        store.save(presets)

        assertTrue(store.exists())
        assertEquals(presets, ComposePresetStore(file).load())
        Files.list(file.parent).use { entries ->
            assertTrue(entries.noneMatch { it.fileName.toString().endsWith(".tmp") })
        }
    }

    @Test
    fun `save failure is reported instead of silently dropped`() {
        // 目标是一个非空目录：原子替换必然失败
        val directory = Files.createTempDirectory("talkingshell-compose")
        Files.writeString(directory.resolve("child"), "keep")

        assertFailsWith<IOException> {
            ComposePresetStore(directory).save(listOf(ComposePreset(id = "compose-1", target = "10.0.0.12")))
        }
    }

    @Test
    fun `an empty file still exists so legacy data cannot resurrect`() {
        val store = ComposePresetStore(tempFile())

        store.save(emptyList())

        assertTrue(store.exists())
        assertTrue(store.load().isEmpty())
    }
}
