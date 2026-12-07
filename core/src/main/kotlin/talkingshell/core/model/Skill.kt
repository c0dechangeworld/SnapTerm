package talkingshell.core.model

/**
 * 内置技能（固定功能）：在操作的输入框里用 [command] 触发。
 *
 * 例如 `/ops` 会在编辑区打开运维面板。
 */
data class Skill(
    val id: String,
    val name: String,
    val command: String,
    val summary: String,
)
