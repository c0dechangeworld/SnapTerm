package talkingshell.ide.ops

import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.FileEditorStateLevel
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import org.jetbrains.jewel.bridge.JewelToolWindowComposePanel
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import talkingshell.core.model.Connection
import talkingshell.ide.ui.OpsPanelContent
import talkingshell.ide.ui.PasswordPromptDialog
import java.beans.PropertyChangeListener
import javax.swing.JComponent

/** 打开运维面板时携带的连接上下文。 */
internal val OPS_PANEL_CONNECTION: Key<Connection> = Key.create("talkingshell.ops.connection")

/** 把 Compose 运维面板包装成编辑区的一个 FileEditor。 */
@OptIn(ExperimentalJewelApi::class)
internal class OpsPanelFileEditor(
    private val project: Project,
    private val virtualFile: VirtualFile,
) : FileEditor {

    private val userData = UserDataHolderBase()
    private val listeners = mutableListOf<PropertyChangeListener>()

    /** 标签页是否可见：不可见时暂停轮询，避免后台空转。 */
    private val editorVisible = mutableStateOf(true)

    private val panel: JComponent = JewelToolWindowComposePanel {
        val connection = virtualFile.getUserData(OPS_PANEL_CONNECTION)
        OpsPanelContent(
            connection = connection,
            savedPassword = connection?.password.orEmpty(),
            passwordProvider = { promptPassword(connection) },
            visible = editorVisible
        )
    }

    /** 点击 REFRESH 且没有保存过密码时弹窗索要；返回 null 表示用户取消。 */
    private fun promptPassword(connection: Connection?): String? {
        if (connection == null) return null
        val dialog = PasswordPromptDialog(project, connection)
        if (!dialog.showAndGet()) return null
        return dialog.password().takeIf { it.isNotBlank() }
    }

    override fun getComponent(): JComponent = panel

    // 平台要求显式提供，默认实现已废弃
    override fun getFile(): VirtualFile = virtualFile

    override fun getPreferredFocusedComponent(): JComponent = panel

    override fun getName(): String = "运维面板"

    override fun getState(level: FileEditorStateLevel): FileEditorState = FileEditorState.INSTANCE

    override fun setState(state: FileEditorState) = Unit

    override fun isModified(): Boolean = false

    override fun isValid(): Boolean = true

    override fun addPropertyChangeListener(listener: PropertyChangeListener) {
        listeners += listener
    }

    override fun removePropertyChangeListener(listener: PropertyChangeListener) {
        listeners -= listener
    }

    override fun <T> getUserData(key: Key<T>): T? = userData.getUserData(key)

    override fun <T> putUserData(key: Key<T>, value: T?) = userData.putUserData(key, value)

    override fun selectNotify() {
        editorVisible.value = true
    }

    override fun deselectNotify() {
        editorVisible.value = false
    }

    /**
     * 标签页被关闭时释放资源。
     *
     * Jewel 返回的是包装过的 JPanel，真正的 [ComposePanel] 在里面，
     * 必须显式 dispose，否则整个 composition（包括 SSH 轮询协程）会一直活着。
     */
    override fun dispose() {
        editorVisible.value = false
        listeners.clear()
        disposeComposePanel(panel)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun disposeComposePanel(component: JComponent) {
        if (component is ComposePanel) {
            runCatching { component.dispose() }
            return
        }
        component.components.forEach { child ->
            if (child is JComponent) disposeComposePanel(child)
        }
    }
}

/**
 * 让编辑区把 `*.ops` 虚拟文件交给 [OpsPanelFileEditor] 渲染，
 * `HIDE_DEFAULT_EDITOR` 避免再叠一个空的文本编辑器。
 */
internal class OpsPanelEditorProvider : FileEditorProvider, DumbAware {

    override fun accept(project: Project, file: VirtualFile): Boolean =
        file.fileType === OpsPanelFileType

    override fun createEditor(project: Project, file: VirtualFile): FileEditor =
        OpsPanelFileEditor(project, file)

    override fun getEditorTypeId(): String = "TalkingShell.OpsPanel"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}
