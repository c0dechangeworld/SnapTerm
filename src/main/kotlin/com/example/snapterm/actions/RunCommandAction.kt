package com.example.snapterm.actions

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import org.jetbrains.plugins.terminal.ShellTerminalWidget
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.io.IOException

/**
 * MVP：复用 IDE 内置终端，新建一个标签页并执行一条命令。
 *
 * 不用 @Deprecated(forRemoval = true) 的 createLocalShellWidget：它在 2025.2 的新终端引擎下会 NPE。
 * createShellWidget 自 2024.1 可用，内部固定走 CLASSIC 引擎，并自行创建标签页。
 */
class RunCommandAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val workDir = project.basePath ?: System.getProperty("user.home")
        val manager = TerminalToolWindowManager.getInstance(project)

        // (workingDirectory, tabName, requestFocus, deferSessionStartUntilUiShown)
        // 最后一个传 false，保证 session 立即启动，命令发出去才有 shell 接收
        val widget = manager.createShellWidget(workDir, "SnapTerm", true, false)
        manager.toolWindow?.show()

        try {
            val shell = runCatching {
                ShellTerminalWidget.asShellJediTermWidget(widget)
            }.getOrNull()

            if (shell != null) {
                shell.executeCommand(DEFAULT_COMMAND)
            } else {
                // 兜底：若用户切到新终端引擎，按同名方法反射调用
                sendCommandReflectively(project, widget)
            }
        } catch (ex: IOException) {
            notify(project, "SnapTerm 执行失败：${ex.message}")
        }
    }

    private fun sendCommandReflectively(project: Project, widget: Any) {
        val sent = runCatching {
            widget.javaClass
                .getMethod("sendCommandToExecute", String::class.java)
                .invoke(widget, DEFAULT_COMMAND)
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

    private companion object {
        const val DEFAULT_COMMAND = "echo SnapTerm"
        const val NOTIFICATION_GROUP = "SnapTerm"
    }
}
