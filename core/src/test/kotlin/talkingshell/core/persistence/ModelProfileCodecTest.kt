package talkingshell.core.persistence

import talkingshell.core.model.ModelProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelProfileCodecTest {

    @Test
    fun `round trip keeps every persisted field`() {
        val profiles = listOf(
            ModelProfile("model-1", "work-gpt", "openai", "gpt-4o-mini", "https://api.openai.com/v1"),
            ModelProfile("model-2", "local", "ollama", "qwen2.5", "http://localhost:11434/v1"),
        )

        val decoded = ModelProfileCodec.decode(ModelProfileCodec.encode(profiles))

        assertEquals(profiles, decoded)
    }

    @Test
    fun `api key is never serialized`() {
        val raw = ModelProfileCodec.encode(
            listOf(ModelProfile("model-1", "work", "openai", "gpt-4o-mini", "https://api.openai.com/v1"))
        )

        assertTrue(!raw.contains("sk-"))
    }

    @Test
    fun `special characters survive escaping`() {
        val profile = ModelProfile(
            id = "model-\t1",
            name = "a\\b",
            library = "openai",
            model = "multi\nline",
            baseUrl = "https://example.com/v1",
        )

        val decoded = ModelProfileCodec.decode(ModelProfileCodec.encode(listOf(profile))).single()

        assertEquals(profile, decoded)
    }

    @Test
    fun `blank and malformed lines are ignored`() {
        val raw = """
            model-1	work	openai	gpt-4o-mini	https://api.openai.com/v1

            broken-line
            	nameless	openai	gpt-4o-mini	https://api.openai.com/v1
        """.trimIndent()

        val decoded = ModelProfileCodec.decode(raw)

        assertEquals(1, decoded.size)
        assertEquals("work", decoded.single().name)
    }

    @Test
    fun `carriage returns survive escaping`() {
        // 裸 CR 经 PropertiesComponent 的 XML 存盘会被归一成 LF，记录会被截成两行
        val profile = ModelProfile(
            id = "model-1",
            name = "win\r\nline",
            library = "openai",
            model = "a\rb",
            baseUrl = "https://example.com/v1",
        )
        val raw = ModelProfileCodec.encode(listOf(profile))

        assertTrue(!raw.contains('\r'))
        assertEquals(profile, ModelProfileCodec.decode(raw).single())
    }

    @Test
    fun `empty input decodes to empty list`() {
        assertTrue(ModelProfileCodec.decode("").isEmpty())
        assertTrue(ModelProfileCodec.decode(ModelProfileCodec.encode(emptyList())).isEmpty())
    }
}
