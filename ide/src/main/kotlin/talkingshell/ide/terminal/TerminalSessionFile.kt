package talkingshell.ide.terminal

import com.intellij.testFramework.LightVirtualFile
import talkingshell.core.model.Connection

/**
 * 编辑器标签页里一次会话对应的虚拟文件。
 *
 * 只承载会话名、连接与首条命令；真正的只读输出面板由 [TerminalSessionEditor] 创建。
 */
internal class TerminalSessionFile(
    sessionName: String,
    val connection: Connection,
    val initialCommand: String,
) : LightVirtualFile(sessionName) {

    init {
        isWritable = false
    }
}
