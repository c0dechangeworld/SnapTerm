package talkingshell.ide.terminal

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import talkingshell.core.model.Connection

/**
 * 打开（或激活）某个连接的编辑器终端标签页。
 *
 * 会话是交互式的：RUN 之后在终端里直接敲命令、输入密码、`cd` 都会保持状态，
 * 和手工 ssh 登录一致；右侧输入框不再需要承载命令。
 */
internal object TerminalSessionRunner {

    fun open(project: Project, connection: Connection, sessionName: String, command: String) {
        val file = TerminalSessionRegistry.fileFor(sessionName, connection, command)
        FileEditorManager.getInstance(project).openFile(file, true)
    }
}
