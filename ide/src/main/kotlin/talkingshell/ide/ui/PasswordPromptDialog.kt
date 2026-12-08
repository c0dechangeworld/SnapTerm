package talkingshell.ide.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import talkingshell.core.model.Connection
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
import javax.swing.JPasswordField

/**
 * SSH 密码弹窗：命令输出只读后，密码是唯一必须由用户输入的交互。
 *
 * 配色沿用插件的磷光主题，输入框用等宽字体。
 */
internal class PasswordPromptDialog(
    project: Project,
    private val connection: Connection,
) : DialogWrapper(project) {

    private val field = JPasswordField()

    init {
        title = "需要密码"
        init()
    }

    /** 平台按钮是蓝色圆角，与终端风格不符：改用内容底部的 [ CANCEL ] [ CONNECT ]。 */
    override fun createActions(): Array<Action> = emptyArray()

    /** 仅在 [showAndGet] 返回 true 后调用。 */
    fun password(): String = String(field.password)

    override fun createCenterPanel(): JComponent {
        val style = currentStyle()
        val awt = style.background.toAwt()

        val title = JLabel("[ SSH AUTH ]").apply {
            font = Font(Font.MONOSPACED, Font.BOLD, 13)
            foreground = style.primary.toAwt()
        }
        val target = JLabel("> ${connection.user.ifBlank { "root" }}@${connection.host}:${connection.port}").apply {
            font = Font(Font.MONOSPACED, Font.PLAIN, 10)
            foreground = style.muted.toAwt()
        }
        val hint = JLabel("// 输入密码后回车即可执行命令").apply {
            font = Font(Font.MONOSPACED, Font.PLAIN, 10)
            foreground = style.muted.toAwt()
        }

        field.apply {
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            background = style.surface.toAwt()
            foreground = style.primary.toAwt()
            caretColor = style.accent.toAwt()
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(style.border.toAwt(), 1),
                JBUI.Borders.empty(6, 8)
            )
            preferredSize = java.awt.Dimension(JBUI.scale(280), JBUI.scale(30))
            // 去掉平台默认按钮后，回车仍要能提交
            addActionListener { doOKAction() }
        }

        val texts = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(title)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(target)
            add(Box.createVerticalStrut(JBUI.scale(2)))
            add(hint)
        }

        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(terminalAction("CANCEL", style, color = style.muted) { doCancelAction() })
            add(terminalAction("CONNECT", style) { doOKAction() })
        }

        return JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            background = awt
            border = JBUI.Borders.empty(16)
            add(texts, BorderLayout.NORTH)
            add(field, BorderLayout.CENTER)
            add(actions, BorderLayout.SOUTH)
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = field
}
