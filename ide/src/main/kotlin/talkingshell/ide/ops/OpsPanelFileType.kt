package talkingshell.ide.ops

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileType
import javax.swing.Icon

/** 运维面板专用的虚拟文件类型：只用来在编辑区承载 Compose 面板，不落盘。 */
internal object OpsPanelFileType : FileType {

    override fun getName(): String = "TalkingShell Ops Panel"

    override fun getDescription(): String = "TalkingShell 运维面板"

    override fun getDefaultExtension(): String = "ops"

    override fun getIcon(): Icon = AllIcons.Nodes.Console

    override fun isBinary(): Boolean = false
}
