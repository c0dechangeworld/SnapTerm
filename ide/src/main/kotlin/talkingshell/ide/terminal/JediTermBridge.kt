package talkingshell.ide.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import talkingshell.ide.ssh.SshShellSession
import java.awt.Dimension
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import javax.swing.JComponent

/**
 * 把 SSH shell 会话接到 JediTerm 渲染组件上。
 *
 * 用到的两类都在不可直接依赖的模块里，所以全走反射：
 * - `com.intellij.terminal.JBTerminalWidget`（execution.impl）
 * - `com.jediterm.terminal.TtyConnector`（jediterm.core，接口，用动态代理实现）
 *
 * settings provider 用 terminal 插件里公开的 `JBTerminalSystemSettingsProvider`，
 * 它有无参构造，能直接实例化。
 */
internal object JediTermBridge {

    private val LOG = Logger.getInstance(JediTermBridge::class.java)

    private const val WIDGET = "com.intellij.terminal.JBTerminalWidget"
    private const val SETTINGS_BASE = "com.intellij.terminal.JBTerminalSystemSettingsProviderBase"
    private const val SETTINGS_IMPL = "org.jetbrains.plugins.terminal.JBTerminalSystemSettingsProvider"
    private const val TTY_CONNECTOR = "com.jediterm.terminal.TtyConnector"

    /** 创建终端组件并接通 [session]；调用方负责在释放时调用 [dispose]。 */
    fun create(project: Project, session: SshShellSession, parent: Disposable): JComponent {
        val loader = TerminalToolWindowManager::class.java.classLoader

        val widgetClass = Class.forName(WIDGET, true, loader)
        val settingsBaseClass = Class.forName(SETTINGS_BASE, true, loader)
        val settings = Class.forName(SETTINGS_IMPL, true, loader)
            .getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()

        val widget = widgetClass
            .getConstructor(Project::class.java, settingsBaseClass, Disposable::class.java)
            .apply { isAccessible = true }
            .newInstance(project, settings, parent)

        val ttyClass = Class.forName(TTY_CONNECTOR, true, loader)
        val connector = Proxy.newProxyInstance(loader, arrayOf(ttyClass), TtyHandler(session))

        widgetClass
            .getMethod("start", ttyClass)
            .apply { isAccessible = true }
            .invoke(widget, connector)

        // 关掉光标闪烁：终端每闪一次就整块重绘，编辑器区面积大时这笔开销并不小
        runCatching {
            val panel = widgetClass.getMethod("getTerminalPanel").invoke(widget) ?: return@runCatching
            panel.javaClass
                .getMethod("setBlinkingPeriod", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
                .invoke(panel, 0)
        }.onFailure { LOG.info("TalkingShell: cannot disable cursor blinking", it) }

        LOG.info("TalkingShell: jedi term widget started, ${session.name}")
        return widget as JComponent
    }

    /**
     * 预加载反射用到的类。
     *
     * 首次点 RUN 时，这些类（连同 jediterm 的一大串依赖）都要在类加载器里现找现解析，
     * 而创建 widget 发生在 EDT 上，会把标签页出现的那一下拖慢。放到后台线程先摸一遍，
     * EDT 上的创建就只剩实例化。
     */
    fun preload() {
        val loader = TerminalToolWindowManager::class.java.classLoader
        runCatching {
            Class.forName(WIDGET, true, loader)
            Class.forName(SETTINGS_BASE, true, loader)
            Class.forName(SETTINGS_IMPL, true, loader)
            Class.forName(TTY_CONNECTOR, true, loader)
            Class.forName("com.jediterm.terminal.ui.JediTermWidget", true, loader)
        }.onFailure { LOG.info("TalkingShell: preload terminal classes failed", it) }
    }

    fun dispose(widget: JComponent) {
        runCatching {
            widget.javaClass.getMethod("dispose").apply { isAccessible = true }.invoke(widget)
        }
    }

    /** TtyConnector 的动态实现：读写直接落到 SSH 通道上。 */
    private class TtyHandler(private val session: SshShellSession) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? =
            when (method.name) {
                "read" -> {
                    val chars = args!![0] as CharArray
                    session.read(chars, args[1] as Int, args[2] as Int)
                }
                "write" -> {
                    when (val data = args!![0]) {
                        is ByteArray -> session.write(data)
                        is String -> session.write(data)
                    }
                    null
                }
                "isConnected", "ready" -> session.isConnected()
                "waitFor" -> session.waitFor()
                "getName" -> session.name
                "close" -> {
                    session.close()
                    null
                }
                "resize" -> {
                    resize(session, args?.firstOrNull())
                    null
                }
                "init" -> true
                "toString" -> "TalkingShell-TtyConnector(${session.name})"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> null
            }

        private fun resize(session: SshShellSession, target: Any?) {
            when {
                target == null -> Unit
                target is Dimension -> session.resizeFromPixels(target.width, target.height)
                else -> runCatching {
                    val columns = target.javaClass.getMethod("getColumns").invoke(target) as Int
                    val rows = target.javaClass.getMethod("getRows").invoke(target) as Int
                    session.resize(columns, rows)
                }
            }
        }
    }
}
