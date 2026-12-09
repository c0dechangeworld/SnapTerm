package talkingshell.ide.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import talkingshell.core.model.ConnectionProtocol
import talkingshell.ide.ssh.ShellSession
import talkingshell.ide.ui.ConnectionsUiState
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
 * 渲染交给 JediTerm（终端插件自带），数据通路是我们自己的 shell 会话：
 * SSH 连接起系统 ssh，本机连接直接起本地 shell。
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

    /** 标签页关闭后置位；startSession 的异步回调据此丢弃迟到的会话。 */
    @Volatile private var disposed = false
    private var session: ShellSession? = null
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
        disposed = true
        // 先停 shell 会话：销毁 PTY 会让 JediTerm 读线程的阻塞 read() 拿到 EOF 退出，
        // 之后再 dispose 组件，避免组件等待一个还卡在 read() 上的线程。
        session?.close()
        widget?.let { JediTermBridge.dispose(it) }
        widget = null
        session = null
        runCatching { Disposer.dispose(terminalParent) }
    }

    private fun startSession() {
        val isLocal = file.connection.protocol == ConnectionProtocol.LOCAL
        val password = resolvePassword(isLocal)

        ApplicationManager.getApplication().executeOnPooledThread {
            // 进程启动期间顺便把终端组件的类先加载好，避免 EDT 上首次创建时卡一下
            JediTermBridge.preload()

            val connected = runCatching {
                // 用 resolvePassword() 的结果（可能是刚补录并保存到凭据库的密码），否则本次连接仍会缺密码
                ShellSession(
                    connection = file.connection.copy(password = password),
                    name = file.name,
                    password = password,
                    local = isLocal,
                ).also { it.connect() }
            }

            ApplicationManager.getApplication().invokeLater {
                connected.fold(
                    onSuccess = { shell ->
                        if (disposed) {
                            // 标签页已关闭：丢弃迟到的会话，关掉 PTY 避免泄漏和标签复活
                            shell.close()
                        } else {
                            session = shell
                            attachTerminal(shell)
                            setStatus("${if (isLocal) "local" else "ssh"} started · ${file.connection.endpoint}")
                        }
                    },
                    onFailure = { error ->
                        if (!disposed) {
                            LOG.info("TalkingShell: shell connect failed", error)
                            showMessage("! ${error.message ?: error.javaClass.simpleName}")
                            setStatus("failed · ${file.connection.endpoint}")
                        }
                    }
                )
            }
        }
    }

    private fun attachTerminal(shell: ShellSession) {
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

    /**
     * 取连接密码：本机连接不需要密码；SSH 连接里已保存（凭据库）就直接用，
     * 否则弹一次窗，输入后落凭据库，下次不再问。取消则留空，交给 ssh 自己在 PTY 里问。
     */
    private fun resolvePassword(isLocal: Boolean): String {
        if (isLocal) return ""
        if (file.connection.password.isNotBlank()) return file.connection.password
        val dialog = PasswordPromptDialog(project, file.connection)
        if (!dialog.showAndGet()) return ""
        val entered = dialog.password().takeIf { it.isNotBlank() } ?: return ""
        ConnectionsUiState.savePassword(file.connection, entered)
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
        val subtitle = JLabel(
            if (file.connection.protocol == ConnectionProtocol.LOCAL) "local · ${file.connection.name}"
            else "ssh · ${file.connection.endpoint}"
        ).apply {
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
