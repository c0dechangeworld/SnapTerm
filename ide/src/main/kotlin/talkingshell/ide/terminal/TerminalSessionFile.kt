package talkingshell.ide.terminal

import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.util.IconLoader
import com.intellij.testFramework.LightVirtualFile
import talkingshell.core.model.Connection
import javax.swing.Icon

/**
 * 编辑器标签页里一次手动命令会话对应的虚拟文件。
 *
 * 只承载会话名、连接与首条命令；真正的只读输出面板由 [TerminalSessionEditor] 创建。
 */
internal class TerminalSessionFile(
    sessionName: String,
    val connection: Connection,
    val initialCommand: String,
) : LightVirtualFile(sessionName, ManualCommandFileType, "") {

    init {
        isWritable = false
    }
}

/** 手动命令会话的文件类型：给编辑器标签页提供键盘图标。 */
internal object ManualCommandFileType : FileType {

    /** 懒加载，避免在 object 类初始化阶段访问平台服务。 */
    val tabIcon: Icon by lazy {
        IconLoader.getIcon("/icons/manual-command.svg", ManualCommandFileType::class.java)
    }

    override fun getName(): String = "TalkingShell Manual Command"

    override fun getDescription(): String = "用户手动执行的命令会话"

    override fun getDefaultExtension(): String = "shell"

    override fun getIcon(): Icon = tabIcon

    override fun isBinary(): Boolean = false
}
