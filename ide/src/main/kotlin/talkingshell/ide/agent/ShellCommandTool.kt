package talkingshell.ide.agent

import talkingshell.core.agent.AgentCommandGuard
import talkingshell.core.agent.AgentTool
import talkingshell.ide.ssh.ShellSession

/**
 * Agent 的 terminal_exec 工具：把命令写进编辑区那个交互式 shell 里执行。
 *
 * 与用户手输共用一条会话，所以模型看到的就是终端里真实滚过的输出，
 * `cd` / 导出变量 / 写入的临时文件都会影响后续命令，排查上下文不会断。
 *
 * 破坏性命令由 [AgentCommandGuard] 在执行前硬拦，不依赖模型自觉。
 */
internal class ShellCommandTool(
    private val shell: ShellSession,
    private val timeoutMillis: Long = COMMAND_TIMEOUT_MS,
) : AgentTool {

    override val name = "terminal_exec"

    override fun requiresConfirmation(input: String): Boolean =
        AgentCommandGuard.requiresConfirmation(input)

    override fun execute(input: String): String {
        AgentCommandGuard.reject(input)?.let { return "BLOCKED: $it" }
        val raw = shell.execInTerminal(input, timeoutMillis)
        return if (raw.length > MAX_OUTPUT) {
            raw.take(MAX_OUTPUT) + "\n... [输出已截断，共 ${raw.length} 字符]"
        } else {
            raw
        }
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 30_000L
        const val MAX_OUTPUT = 4000
    }
}
