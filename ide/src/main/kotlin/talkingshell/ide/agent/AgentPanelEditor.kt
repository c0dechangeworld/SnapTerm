package talkingshell.ide.agent

import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.FileEditorStateLevel
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import talkingshell.core.model.Connection
import talkingshell.core.model.ModelProfile
import java.beans.PropertyChangeListener
import java.util.concurrent.ConcurrentHashMap
import javax.swing.Icon
import javax.swing.JComponent

/**
 * 一个目标对应的虚拟文件：同一个目标复用同一个文件，
 * 再次提问时 `openFile` 只是把已有标签页激活，而不是再堆一个会话。
 */
internal class AgentCommandFile(
    name: String,
    val target: String,
    val panel: AgentCommandPanel,
) : LightVirtualFile(name, AgentFileType, "") {

    init {
        isWritable = false
    }
}

/** 目标级登记表：一个项目里的一个目标只留一条会话。 */
internal object AgentCommandRegistry {

    private data class Key(val project: Project, val target: String)

    private val panels = ConcurrentHashMap<Key, AgentCommandPanel>()

    fun panelFor(
        project: Project,
        target: String,
        connection: Connection?,
        password: String,
    ): AgentCommandPanel {
        val key = Key(project, target.trim().ifBlank { "local" })
        val panel = panels.getOrPut(key) { AgentCommandPanel(project, key.target, connection, password) }
        // 凭据可能刚被补录过：同步给已有会话，避免它拿着空密码一直卡在登录
        panel.refreshCredentials(connection, password)
        return panel
    }

    fun remove(project: Project, target: String, panel: AgentCommandPanel) {
        panels.remove(Key(project, target.trim().ifBlank { "local" }), panel)
    }
}

/**
 * Agent 标签页：命令清单面板，ReAct 跑在同一条 shell 上。
 *
 * 面板由 [AgentCommandRegistry] 按目标复用，标签页关闭时才释放；
 * 这里只负责把面板挂进编辑器并转发聚焦请求。
 */
internal class AgentPanelFileEditor(
    private val project: Project,
    private val file: AgentCommandFile,
) : FileEditor {

    private val userData = UserDataHolderBase()
    private val listeners = mutableListOf<PropertyChangeListener>()

    private var disposed = false

    override fun getComponent(): JComponent = file.panel

    override fun getPreferredFocusedComponent(): JComponent =
        file.panel.focusComponent() ?: file.panel

    override fun getFile(): VirtualFile = file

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

    override fun <T> getUserData(key: Key<T>): T? = userData.getUserData(key)

    override fun <T> putUserData(key: Key<T>, value: T?) = userData.putUserData(key, value)

    override fun dispose() {
        disposed = true
        listeners.clear()
        // 关标签页就结束这条会话：下次提问重新连接，避免复用已经断掉的 PTY
        AgentCommandRegistry.remove(project, file.target, file.panel)
        file.panel.dispose()
    }
}

internal class AgentPanelEditorProvider : FileEditorProvider, DumbAware {

    override fun accept(project: Project, file: VirtualFile): Boolean = file is AgentCommandFile

    override fun createEditor(project: Project, file: VirtualFile): FileEditor =
        AgentPanelFileEditor(project, file as AgentCommandFile)

    override fun getEditorTypeId(): String = "TalkingShell.ReActAgent"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

internal object AgentPanelOpener {

    /**
     * 打开（或激活）目标对应的 Agent 标签页，并把这轮问题投进去。
     *
     * [question] 为空时只把会话准备出来，不调模型：用户之后可以在对话底部继续提问。
     */
    fun open(
        project: Project,
        target: String,
        connection: Connection?,
        profile: ModelProfile,
        question: String,
    ): AgentAskResult {
        val panel = AgentCommandRegistry.panelFor(
            project = project,
            target = target,
            connection = connection,
            password = connection?.password.orEmpty(),
        )
        FileEditorManager.getInstance(project).openFile(panel.file, true)
        return panel.ask(profile, question)
    }
}

/** 仅用于在编辑区承载 Agent 会话面板，不落盘。 */
internal object AgentFileType : FileType {

    /** 懒加载，避免在 object 类初始化阶段访问平台服务。 */
    val tabIcon: Icon by lazy {
        IconLoader.getIcon("/icons/model-command.svg", AgentFileType::class.java)
    }

    override fun getName(): String = "TalkingShell ReAct Agent"

    override fun getDescription(): String = "TalkingShell ReAct Agent 对话会话"

    override fun getDefaultExtension(): String = "agent"

    override fun getIcon(): Icon = tabIcon

    override fun isBinary(): Boolean = false
}
