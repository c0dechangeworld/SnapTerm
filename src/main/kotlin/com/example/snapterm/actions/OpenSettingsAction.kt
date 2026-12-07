package com.example.snapterm.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil

/**
 * 工具窗口标题栏右侧的“设置”按钮。
 *
 * 挂在 ToolWindow.setTitleActions() 上，与标题栏自带的 options(⋮) 按钮处于同一行。
 */
class OpenSettingsAction : AnAction(
    "设置",
    "打开 SnapTerm 设置",
    AllIcons.General.GearPlain
) {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        // 按插件名过滤设置页；注册 Configurable 后会直接定位到 SnapTerm 页面
        ShowSettingsUtil.getInstance().showSettingsDialog(project, "SnapTerm")
    }
}
