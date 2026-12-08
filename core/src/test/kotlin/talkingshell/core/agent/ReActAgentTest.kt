package talkingshell.core.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReActAgentTest {

    private class ScriptedLlm(private val replies: List<String>) : LlmClient {
        var calls = 0
        val history = mutableListOf<List<AgentMessage>>()

        override fun complete(messages: List<AgentMessage>, onDelta: (LlmDelta) -> Unit): LlmResponse {
            history += messages
            return LlmResponse(content = replies.getOrElse(calls++) { error("Unexpected LLM call #$calls") })
        }
    }

    /** 带思考过程的脚本模型：思考与正文分开返回。 */
    private class ReasoningLlm(private val replies: List<LlmResponse>) : LlmClient {
        var calls = 0

        override fun complete(messages: List<AgentMessage>, onDelta: (LlmDelta) -> Unit): LlmResponse =
            replies.getOrElse(calls++) { error("Unexpected LLM call #$calls") }
    }

    /** 流式桩：按小块回调增量，最后仍返回完整回复，模拟真实 SSE 的到达顺序。 */
    private class StreamingLlm(private val replies: List<LlmResponse>, private val chunk: Int = 4) : LlmClient {
        var calls = 0

        override fun complete(messages: List<AgentMessage>, onDelta: (LlmDelta) -> Unit): LlmResponse {
            val reply = replies.getOrElse(calls++) { error("Unexpected LLM call #$calls") }
            reply.reasoning.chunked(chunk).forEach { onDelta(LlmDelta(reasoning = it)) }
            reply.content.chunked(chunk).forEach { onDelta(LlmDelta(content = it)) }
            return reply
        }
    }

    private class RecordingTool : AgentTool {
        override val name = "terminal_exec"
        val commands = mutableListOf<String>()

        override fun execute(input: String): String {
            commands += input
            return "fake output for $input"
        }
    }

    private class ConfirmingTool : AgentTool {
        override val name = "terminal_exec"
        val commands = mutableListOf<String>()

        override fun requiresConfirmation(input: String): Boolean = true

        override fun execute(input: String): String {
            commands += input
            return "output for $input"
        }
    }

    @Test
    fun `confirmation can edit command or skip it`() {
        val action = "Thought: 处理进程\nAction: terminal_exec\nAction Input: kill 123"

        val editedTool = ConfirmingTool()
        val edited = ReActAgent(
            ScriptedLlm(listOf(action, "Final Answer: 完成。")),
            editedTool,
            confirm = { it.replace("123", "456") },
        ).run("处理进程")

        assertEquals(listOf("kill 456"), editedTool.commands)
        assertTrue(edited.steps.any { it.kind == AgentStepKind.CONFIRM })

        val skippedTool = ConfirmingTool()
        val skipped = ReActAgent(
            ScriptedLlm(listOf(action, "Final Answer: 已跳过。")),
            skippedTool,
            confirm = { null },
        ).run("处理进程")

        assertTrue(skippedTool.commands.isEmpty())
        assertTrue(skipped.steps.any { it.kind == AgentStepKind.OBSERVATION && it.text.contains("跳过") })
    }

    @Test
    fun `runs thought action observation then final answer`() {
        val llm = ScriptedLlm(
            listOf(
                """
                Thought: 先看磁盘占用
                Action: terminal_exec
                Action Input: df -h
                """.trimIndent(),
                """
                Thought: 输出够了
                Final Answer: 磁盘使用率 42%。
                """.trimIndent(),
            )
        )
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("磁盘还够吗？", context = "prod-web-01")

        assertEquals("磁盘使用率 42%。", result.answer)
        assertEquals(listOf("df -h"), tool.commands)
        assertEquals(
            listOf(
                // 每轮先发一条 MESSAGE（模型这一轮的原文），再发解析出来的 Thought / Action
                AgentStepKind.MESSAGE,
                AgentStepKind.THOUGHT,
                AgentStepKind.ACTION,
                AgentStepKind.OBSERVATION,
                AgentStepKind.MESSAGE,
                AgentStepKind.FINAL,
            ),
            result.steps.map { it.kind },
        )
        assertTrue(llm.history[1].any { it.content.contains("fake output for df -h") })
        assertTrue(llm.history[0][0].content.contains("prod-web-01"))
    }

    @Test
    fun `reasoning content is reported separately from the reply`() {
        val llm = ReasoningLlm(
            listOf(
                LlmResponse(
                    reasoning = "先看看磁盘",
                    content = "Thought: 先看磁盘\nAction: terminal_exec\nAction Input: df -h",
                ),
                LlmResponse(reasoning = "输出够了", content = "Final Answer: 磁盘使用率 42%。"),
            )
        )
        val result = ReActAgent(llm, RecordingTool()).run("磁盘还够吗？")

        val reasoning = result.steps.filter { it.kind == AgentStepKind.REASONING }.map { it.text }
        assertEquals(listOf("先看看磁盘", "输出够了"), reasoning)
        // 正文按 MESSAGE 逐步发出，界面可以原样展示
        assertEquals(2, result.steps.count { it.kind == AgentStepKind.MESSAGE })
    }

    @Test
    fun `streaming deltas are emitted as append steps`() {
        val llm = StreamingLlm(
            listOf(LlmResponse(reasoning = "先看看磁盘", content = "Final Answer: 磁盘使用率 42%。"))
        )
        val result = ReActAgent(llm, RecordingTool()).run("磁盘还够吗？")

        val reasoning = result.steps.filter { it.kind == AgentStepKind.REASONING }
        assertEquals("先看看磁盘", reasoning.joinToString("") { it.text })
        assertTrue(reasoning.all { it.append })

        val messages = result.steps.filter { it.kind == AgentStepKind.MESSAGE }
        assertEquals("Final Answer: 磁盘使用率 42%。", messages.joinToString("") { it.text })
        assertEquals("磁盘使用率 42%。", result.answer)
    }

    @Test
    fun `parses fenced blocks and json action input`() {
        val llm = ScriptedLlm(
            listOf(
                """
                ```
                **Thought:** 查一下负载
                **Action:** terminal_exec
                **Action Input:** {"command": "uptime"}
                ```
                """.trimIndent(),
                "Final Answer: 负载正常。",
            )
        )
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("负载怎么样？")

        assertEquals("负载正常。", result.answer)
        assertEquals(listOf("uptime"), tool.commands)
    }

    @Test
    fun `malformed replies are retried once then stopped`() {
        val llm = ScriptedLlm(listOf("我不知道", "还是不知道"))
        val result = ReActAgent(llm, RecordingTool()).run("你好")

        assertTrue(result.answer.contains("未遵循"))
        // 两轮各一条 MESSAGE + 一条 ERROR，最后一条 FINAL
        assertEquals(5, result.steps.size)
        assertEquals(2, result.steps.count { it.kind == AgentStepKind.MESSAGE })
        assertEquals(2, result.steps.count { it.kind == AgentStepKind.ERROR })
    }

    @Test
    fun `stops when cancelled`() {
        val llm = ScriptedLlm(emptyList())
        val result = ReActAgent(llm, RecordingTool(), isCancelled = { true }).run("你好")

        assertTrue(result.cancelled)
        assertEquals(0, llm.calls)
    }
}
