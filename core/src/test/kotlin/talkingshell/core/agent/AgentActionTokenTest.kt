package talkingshell.core.agent

import talkingshell.core.model.ModelProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AgentActionTokenTest {

    private fun profile(name: String, id: String = name) = ModelProfile(id, name, "openai", "gpt", "https://api")

    @Test
    fun `parses model name followed by question`() {
        val work = profile("work gpt")
        val parsed = AgentActionToken.parse("@work gpt 检查磁盘空间", listOf(profile("work"), work))

        assertEquals(work, parsed?.first)
        assertEquals("检查磁盘空间", parsed?.second)
    }

    @Test
    fun `token alone has empty question`() {
        val model = profile("model-1")
        val parsed = AgentActionToken.parse("@model-1 ", listOf(model))

        assertEquals(model to "", parsed)
    }

    @Test
    fun `ignores unknown model and plain commands`() {
        assertNull(AgentActionToken.parse("@nope 你好", listOf(profile("model-1"))))
        assertNull(AgentActionToken.parse("df -h", listOf(profile("model-1"))))
    }
}
