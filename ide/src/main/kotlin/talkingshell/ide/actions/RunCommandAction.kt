package talkingshell.ide.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import talkingshell.ide.terminal.TerminalCommandRunner

/**
 * MVP：复用 IDE 内置终端，新建一个标签页并执行一条命令。
 *
 * 具体的终端交互见 [TerminalCommandRunner]，与工具窗口底部的命令行输入框共用同一套逻辑。
 */
class RunCommandAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        TerminalCommandRunner.run(project, DEFAULT_COMMAND)
    }

    private companion object {
        const val DEFAULT_COMMAND = "echo TalkingShell"
    }
}
