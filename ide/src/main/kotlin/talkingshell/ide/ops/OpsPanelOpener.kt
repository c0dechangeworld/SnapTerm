package talkingshell.ide.ops

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightVirtualFile
import talkingshell.ide.ui.ConnectionsUiState

/**
 * 在编辑区打开运维面板。
 *
 * 同一个目标连接只会开一个标签页：已存在时直接激活，避免每次 Run 都堆标签。
 */
object OpsPanelOpener {

    fun open(project: Project, target: String) {
        val manager = FileEditorManager.getInstance(project)
        val fileName = fileNameFor(target)

        val existing = manager.openFiles.firstOrNull {
            it.fileType === OpsPanelFileType && it.name == fileName
        }
        if (existing != null) {
            manager.openFile(existing, true)
            return
        }

        val file = LightVirtualFile(fileName, OpsPanelFileType, "")
        ConnectionsUiState.findByTarget(target)?.let { file.putUserData(OPS_PANEL_CONNECTION, it) }
        manager.openFile(file, true)
    }

    private fun fileNameFor(target: String): String {
        val suffix = target.trim().ifBlank { "local" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return "ops-$suffix.ops"
    }
}
