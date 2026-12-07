package talkingshell.ide.terminal

import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.FileEditorStateLevel
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import talkingshell.core.model.Connection
import java.beans.PropertyChangeListener
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent

/**
 * 会话标签页的登记表：同一个目标复用同一个虚拟文件，
 * 再次 RUN 时直接把已有标签页激活，而不是不断堆新标签。
 */
internal object TerminalSessionRegistry {

    private val files = ConcurrentHashMap<String, TerminalSessionFile>()

    fun fileFor(name: String, connection: Connection, command: String): TerminalSessionFile =
        files.getOrPut(name) { TerminalSessionFile(name, connection, command) }

    fun remove(name: String, file: TerminalSessionFile) {
        files.remove(name, file)
    }
}

/** 只认领 [TerminalSessionFile]；必须 DumbAware，因为用了 HIDE_DEFAULT_EDITOR。 */
class TerminalSessionEditorProvider : FileEditorProvider, DumbAware {

    override fun accept(project: Project, file: VirtualFile): Boolean = file is TerminalSessionFile

    override fun createEditor(project: Project, file: VirtualFile): FileEditor =
        TerminalSessionEditor(project, file as TerminalSessionFile)

    override fun getEditorTypeId(): String = "talkingshell.terminal.session"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

/** 编辑器标签页：磷光外框 + JediTerm 交互终端。 */
internal class TerminalSessionEditor(
    private val project: Project,
    private val file: TerminalSessionFile,
) : UserDataHolderBase(), FileEditor {

    private val listeners = mutableListOf<PropertyChangeListener>()
    private var created: TerminalViewPanel? = null
    private var disposed = false

    override fun getComponent(): JComponent = panel()

    override fun getPreferredFocusedComponent(): JComponent? = panel().focusComponent() ?: panel()

    override fun getName(): String = file.name

    override fun getState(level: FileEditorStateLevel): FileEditorState = FileEditorState.INSTANCE

    override fun setState(state: FileEditorState) = Unit

    override fun isModified(): Boolean = false

    override fun isValid(): Boolean = !disposed

    override fun addPropertyChangeListener(listener: PropertyChangeListener) {
        listeners += listener
    }

    override fun removePropertyChangeListener(listener: PropertyChangeListener) {
        listeners -= listener
    }

    override fun getFile(): VirtualFile = file

    override fun dispose() {
        disposed = true
        listeners.clear()
        created?.dispose()
        created = null
        TerminalSessionRegistry.remove(file.name, file)
    }

    /** 首次真正显示时才建面板（建 SSH 连接），避免打开即连接。 */
    private fun panel(): TerminalViewPanel = created ?: TerminalViewPanel(project, file).also { created = it }
}
