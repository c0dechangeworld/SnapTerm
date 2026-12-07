package talkingshell.ide.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import talkingshell.ide.ui.SettingsDialog

/**
 * 工具窗口标题栏右侧的“设置”按钮。
 *
 * 挂在 ToolWindow.setTitleActions() 上，与标题栏自带的 options(⋮) 按钮处于同一行。
 * 打开插件自己的终端风格设置弹窗，而不是平台的通用设置树。
 */
class OpenSettingsAction : AnAction(
    "设置",
    "打开 TalkingShell 设置",
    AllIcons.General.GearPlain
) {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        SettingsDialog(project).show()
    }
}
