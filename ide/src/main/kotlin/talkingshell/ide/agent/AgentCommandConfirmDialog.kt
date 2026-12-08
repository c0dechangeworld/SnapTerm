package talkingshell.ide.agent

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import talkingshell.ide.ui.currentStyle
import talkingshell.ide.ui.terminalAction
import talkingshell.ide.ui.toAwt
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea

/** 写操作执行前的确认框：可直接改命令，也可以跳过让模型换一条。 */
internal class AgentCommandConfirmDialog(
    project: Project,
    command: String,
) : DialogWrapper(project) {

    private val field = JTextArea(command)

    init {
        title = "确认执行命令"
        init()
    }

    /** 平台按钮是蓝色圆角，与终端风格不符：改用内容底部的 [ SKIP ] [ EXECUTE ]。 */
    override fun createActions(): Array<Action> = emptyArray()

    /** 仅在 [showAndGet] 返回 true 后调用；空串视为跳过。 */
    fun command(): String = field.text.trim()

    override fun createCenterPanel(): JComponent {
        val style = currentStyle()
        val title = JLabel("[ COMMAND CONFIRM ]").apply {
            font = Font(Font.MONOSPACED, Font.BOLD, 13)
            foreground = style.primary.toAwt()
        }
        val hint = JLabel("// 该命令可能修改系统：可直接编辑后执行，或跳过让模型换一条").apply {
            font = Font(Font.MONOSPACED, Font.PLAIN, 10)
            foreground = style.muted.toAwt()
        }

        field.apply {
            lineWrap = true
            wrapStyleWord = true
            rows = 4
            columns = 60
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            background = style.surface.toAwt()
            foreground = style.primary.toAwt()
            caretColor = style.accent.toAwt()
        }

        val texts = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(title)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(hint)
        }

        val scroller = JScrollPane(field).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(style.border.toAwt(), 1),
                JBUI.Borders.empty(4, 6),
            )
        }

        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(terminalAction("SKIP", style, color = style.muted) { doCancelAction() })
            add(terminalAction("EXECUTE", style) { doOKAction() })
        }

        return JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            background = style.background.toAwt()
            border = JBUI.Borders.empty(16)
            add(texts, BorderLayout.NORTH)
            add(scroller, BorderLayout.CENTER)
            add(actions, BorderLayout.SOUTH)
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = field
}
