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
    fun `colonless final answer is recognized`() {
        val llm = ScriptedLlm(listOf("Final Answer 需要证据。"))
        val result = ReActAgent(llm, RecordingTool()).run("你好")
        assertEquals("需要证据。", result.answer)
    }

    @Test
    fun `narrative after action input is never executed as a command`() {
        val llm = ScriptedLlm(
            listOf(
                """
                Thought：需确认当前用户身份及其登录来源信息。
                Action: terminal_exec
                Action Input: id; whoami; echo "HOME=${'$'}HOME"
                Final Answer 需要证据，我先看输出。wait，我该输出Action，然后等结果。已经输出了。
                """.trimIndent(),
                "Final Answer: 已确认用户为 jay。",
            )
        )
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("确认当前用户")

        assertEquals(listOf("id; whoami; echo \"HOME=\$HOME\""), tool.commands)
        assertEquals("已确认用户为 jay。", result.answer)
        assertEquals(
            listOf("需确认当前用户身份及其登录来源信息。"),
            result.steps.filter { it.kind == AgentStepKind.THOUGHT }.map { it.text },
        )
    }

    @Test
    fun `blank final answer is retried once then stopped`() {
        val llm = ScriptedLlm(listOf("Final Answer:", "Final Answer:"))
        val result = ReActAgent(llm, RecordingTool()).run("你好")

        assertTrue(result.answer.contains("未遵循"))
        // 两轮各一条 MESSAGE + 一条 ERROR，最后一条 FINAL
        assertEquals(5, result.steps.size)
        assertEquals(2, result.steps.count { it.kind == AgentStepKind.MESSAGE })
        assertEquals(2, result.steps.count { it.kind == AgentStepKind.ERROR })
    }

    @Test
    fun `free text conclusion without final answer label is accepted`() {
        val reply = """
            证据
            · whoami 输出: jay。
            · id 输出: uid=501(jay) gid=20(staff)。

            建议
            · 需要完整身份时执行 `id -un; id -Gn`。
            · 查看提权能力：`sudo -n true && echo has-sudo || echo no-sudo`。
        """.trimIndent()
        val llm = ScriptedLlm(listOf(reply))
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("确认当前用户")

        assertEquals(reply, result.answer)
        assertTrue(tool.commands.isEmpty())
        assertTrue(result.steps.any { it.kind == AgentStepKind.FINAL })
        assertTrue(result.steps.none { it.kind == AgentStepKind.ERROR })
    }

    @Test
    fun `thought glued into action input is stripped from the command`() {
        val llm = ScriptedLlm(
            listOf(
                "Action: terminal_exec\nAction Input: idThought： 已确认当前执行身份为 `root`（UID 0），证据充分，无需再调用工具。",
                "Final Answer: 身份已确认。",
            )
        )
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("确认身份")

        assertEquals(listOf("id"), tool.commands)
        assertEquals("身份已确认。", result.answer)
    }

    @Test
    fun `protocol labels inside a command are not stripped`() {
        val llm = ScriptedLlm(
            listOf(
                "Action: terminal_exec\nAction Input: grep 'Thought:' file",
                "Final Answer: 完成。",
            )
        )
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("查日志")

        assertEquals(listOf("grep 'Thought:' file"), tool.commands)
        assertEquals("完成。", result.answer)
    }

    @Test
    fun `embedded command in action line is still executed`() {
        val llm = ScriptedLlm(
            listOf("Action: terminal_exec(df -h)", "Final Answer: 完成。")
        )
        val tool = RecordingTool()
        val result = ReActAgent(llm, tool).run("查磁盘")

        assertEquals(listOf("df -h"), tool.commands)
        assertEquals("完成。", result.answer)
    }

    @Test
    fun `malformed json action input does not crash the run`() {
        val llm = ScriptedLlm(
            listOf(
                "Action: terminal_exec\nAction Input: {\"command\": \"df -h\"",
                "Final Answer: 完成。",
            )
        )
        val result = ReActAgent(llm, RecordingTool()).run("查磁盘")
        assertEquals("完成。", result.answer)
    }

    @Test
    fun `mutating command is skipped when no confirm handler is wired`() {
        val llm = ScriptedLlm(
            listOf("Action: terminal_exec\nAction Input: kill 123", "Final Answer: 已跳过。")
        )
        val tool = ConfirmingTool()
        val result = ReActAgent(llm, tool).run("处理进程")

        assertEquals(emptyList<String>(), tool.commands)
        assertTrue(result.steps.any { it.kind == AgentStepKind.CONFIRM })
        assertEquals(
            listOf("用户跳过了该命令。请换一条只读命令继续，或给出 Final Answer。"),
            result.steps.filter { it.kind == AgentStepKind.OBSERVATION }.map { it.text },
        )
        assertEquals("已跳过。", result.answer)
    }

    @Test
    fun `stops when cancelled`() {
        val llm = ScriptedLlm(emptyList())
        val result = ReActAgent(llm, RecordingTool(), isCancelled = { true }).run("你好")

        assertTrue(result.cancelled)
        assertEquals(0, llm.calls)
    }
}
