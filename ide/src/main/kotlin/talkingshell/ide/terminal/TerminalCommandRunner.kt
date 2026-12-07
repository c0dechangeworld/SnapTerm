package talkingshell.ide.terminal

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import org.jetbrains.plugins.terminal.ShellTerminalWidget
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.io.IOException

/**
 * 把一条命令送进 IDE 内置终端：新建标签页 → 执行。
 *
 * 不用 @Deprecated(forRemoval = true) 的 createLocalShellWidget：它在 2025.2 的新终端引擎下会 NPE。
 * createShellWidget 自 2024.1 可用，内部固定走 CLASSIC 引擎，并自行创建标签页。
 */
object TerminalCommandRunner {

    private const val DEFAULT_TAB_NAME = "TalkingShell"
    private const val NOTIFICATION_GROUP = "TalkingShell"

    /**
     * 在 IDE 内置终端里执行一条命令。
     *
     * @param tabName 终端标签页名，默认沿用插件名；由界面的“目标连接”决定，便于区分不同连接。
     */
    fun run(project: Project, command: String, tabName: String = DEFAULT_TAB_NAME) {
        if (command.isBlank()) return

        val workDir = project.basePath ?: System.getProperty("user.home")
        val manager = TerminalToolWindowManager.getInstance(project)

        // (workingDirectory, tabName, requestFocus, deferSessionStartUntilUiShown)
        // 最后一个传 false，保证 session 立即启动，命令发出去才有 shell 接收
        val widget = manager.createShellWidget(workDir, tabName, true, false)
        manager.toolWindow?.show()

        try {
            val shell = runCatching {
                ShellTerminalWidget.asShellJediTermWidget(widget)
            }.getOrNull()

            if (shell != null) {
                shell.executeCommand(command)
            } else {
                // 兜底：若用户切到新终端引擎，按同名方法反射调用
                sendCommandReflectively(project, widget, command)
            }
        } catch (ex: IOException) {
            notify(project, "TalkingShell 执行失败：${ex.message}")
        }
    }

    private fun sendCommandReflectively(project: Project, widget: Any, command: String) {
        val sent = runCatching {
            widget.javaClass
                .getMethod("sendCommandToExecute", String::class.java)
                .invoke(widget, command)
        }.isSuccess

        if (!sent) {
            notify(project, "当前终端引擎暂不支持直接执行命令：${widget.javaClass.name}")
        }
    }

    private fun notify(project: Project, content: String) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(content, NotificationType.ERROR)
            .notify(project)
    }
}
