package talkingshell.ide.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import talkingshell.core.model.Connection
import talkingshell.ide.ssh.SshShellSession
import talkingshell.ide.ui.PasswordPromptDialog
import talkingshell.ide.ui.Style
import talkingshell.ide.ui.currentStyle
import talkingshell.ide.ui.toAwt
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * 编辑器标签页里的交互式终端。
 *
 * 渲染交给 JediTerm（终端插件自带），数据通路是我们自己的 SSH shell：
 * 所以既有真实终端的提示符与交互，又能套上插件的磷光外框。
 */
internal class TerminalViewPanel(
    private val project: Project,
    private val file: TerminalSessionFile,
) : JPanel(BorderLayout()) {

    private val style: Style = currentStyle()
    private val host = JPanel(BorderLayout())
    private val status = JLabel()
    private val terminalParent: Disposable = Disposer.newDisposable("TalkingShell terminal")

    private var session: SshShellSession? = null
    private var widget: JComponent? = null

    init {
        background = style.background.toAwt()
        host.background = style.background.toAwt()
        add(buildHeader(), BorderLayout.NORTH)
        add(host, BorderLayout.CENTER)
        add(buildFooter(), BorderLayout.SOUTH)
        startSession()
    }

    /** 取焦点组件（终端本体），便于平台在打开标签页时聚焦。 */
    fun focusComponent(): JComponent? = widget

    fun dispose() {
        widget?.let { JediTermBridge.dispose(it) }
        session?.close()
        widget = null
        session = null
        runCatching { Disposer.dispose(terminalParent) }
    }

    private fun startSession() {
        val password = resolvePassword() ?: run {
            showMessage("! 需要密码才能建立连接")
            return
        }

        ApplicationManager.getApplication().executeOnPooledThread {
            // 连接要等网络，正好借这段时间把终端组件的类先加载好，避免 EDT 上首次创建时卡一下
            JediTermBridge.preload()

            val connected = runCatching {
                SshShellSession(file.connection, file.name, password).also { it.connect() }
            }

            ApplicationManager.getApplication().invokeLater {
                connected.fold(
                    onSuccess = { shell ->
                        session = shell
                        attachTerminal(shell)
                        setStatus("connected · ${file.connection.endpoint}")
                    },
                    onFailure = { error ->
                        LOG.info("TalkingShell: ssh shell connect failed", error)
                        showMessage("! ${error.message ?: error.javaClass.simpleName}")
                        setStatus("failed · ${file.connection.endpoint}")
                    }
                )
            }
        }
    }

    private fun attachTerminal(shell: SshShellSession) {
        val created = runCatching {
            JediTermBridge.create(project, shell, terminalParent)
        }.onFailure { LOG.info("TalkingShell: failed to create jedi term widget", it) }
            .getOrNull()

        if (created == null) {
            showMessage("! 终端渲染组件初始化失败")
            return
        }

        widget = created
        host.removeAll()
        host.add(created, BorderLayout.CENTER)
        host.revalidate()
        host.repaint()
        created.requestFocusInWindow()
    }

    private fun resolvePassword(): String? {
        TerminalPasswordCache.get(file.connection)?.let { return it }

        val dialog = PasswordPromptDialog(project, file.connection)
        if (!dialog.showAndGet()) return null
        val entered = dialog.password().takeIf { it.isNotBlank() } ?: return null
        TerminalPasswordCache.put(file.connection, entered)
        return entered
    }

    private fun showMessage(text: String) {
        host.removeAll()
        host.add(
            JLabel(text).apply {
                font = mono(Font.PLAIN, 12)
                foreground = style.danger.toAwt()
                border = JBUI.Borders.empty(16)
            },
            BorderLayout.NORTH
        )
        host.revalidate()
        host.repaint()
    }

    private fun buildHeader(): JComponent {
        val badge = JLabel(">_").apply {
            font = mono(Font.BOLD, 12)
            foreground = style.accent.toAwt()
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(style.accent.toAwt(), 1),
                JBUI.Borders.empty(3, 6)
            )
        }
        val title = JLabel("[ ${file.name.uppercase()} ]").apply {
            font = mono(Font.BOLD, 13)
            foreground = style.primary.toAwt()
        }
        val subtitle = JLabel("ssh · ${file.connection.endpoint}").apply {
            font = mono(Font.PLAIN, 10)
            foreground = style.muted.toAwt()
        }
        val texts = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(title)
            add(subtitle)
        }
        val protocol = JLabel("#${file.connection.protocol.name}").apply {
            font = mono(Font.PLAIN, 10)
            foreground = style.accent.toAwt()
        }

        val west = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
            isOpaque = false
            add(badge, BorderLayout.WEST)
            add(texts, BorderLayout.CENTER)
        }

        return JPanel(BorderLayout()).apply {
            background = style.background.toAwt()
            add(
                JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                    isOpaque = false
                    border = JBUI.Borders.empty(10, 14, 8, 14)
                    add(west, BorderLayout.CENTER)
                    add(protocol, BorderLayout.EAST)
                },
                BorderLayout.CENTER
            )
            add(rule(), BorderLayout.SOUTH)
        }
    }

    private fun buildFooter(): JComponent = JPanel(BorderLayout()).apply {
        background = style.background.toAwt()
        add(rule(), BorderLayout.NORTH)
        add(
            JPanel(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.empty(6, 14)
                status.apply {
                    font = mono(Font.PLAIN, 10)
                    foreground = style.muted.toAwt()
                    text = "connecting · ${file.connection.endpoint}"
                }
                val hint = JLabel("// interactive session · type directly below").apply {
                    font = mono(Font.PLAIN, 10)
                    foreground = style.muted.toAwt()
                    horizontalAlignment = JLabel.RIGHT
                }
                add(status, BorderLayout.WEST)
                add(hint, BorderLayout.EAST)
            },
            BorderLayout.CENTER
        )
    }

    private fun rule(): JComponent = JPanel().apply {
        background = style.border.toAwt()
        preferredSize = Dimension(0, 1)
        maximumSize = Dimension(Int.MAX_VALUE, 1)
    }

    private fun setStatus(text: String) {
        status.text = text
    }

    private fun mono(fontStyle: Int, size: Int): Font = Font(Font.MONOSPACED, fontStyle, size)

    private companion object {
        val LOG = Logger.getInstance(TerminalViewPanel::class.java)
    }
}

/**
 * 本次 IDE 会话内的密码缓存。
 *
 * 连接对象里已经带了凭据库读出的密码时不会走到这里；只有弹窗输入的密码存进内存，
 * 同一连接再次打开标签页时不必重复输入。只活在内存里，IDE 退出即失效。
 */
internal object TerminalPasswordCache {

    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun get(connection: Connection): String? {
        if (connection.password.isNotBlank()) return connection.password
        return cache[connection.id]
    }

    fun put(connection: Connection, password: String) {
        cache[connection.id] = password
    }
}
