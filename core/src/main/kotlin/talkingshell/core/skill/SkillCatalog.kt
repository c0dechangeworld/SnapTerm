package talkingshell.core.skill

import talkingshell.core.model.Skill

/**
 * 内置技能目录。
 *
 * 技能在 UI 上可点击填入操作输入框，运行时按 [Skill.command] 解析并派发到具体实现。
 */
object SkillCatalog {

    const val ID_OPS_PANEL = "ops-panel"
    const val COMMAND_OPS_PANEL = "/ops"

    val skills: List<Skill> = listOf(
        Skill(
            id = ID_OPS_PANEL,
            name = "运维面板",
            command = COMMAND_OPS_PANEL,
            summary = "在编辑区打开服务器信息面板"
        ),
    )

    /**
     * 从操作输入解析技能：只看第一个词，忽略大小写与多余空白，
     * 因此 `/ops` 与 `/ops 额外说明` 都能命中。
     */
    fun resolve(input: String): Skill? {
        val command = input.trim().substringBefore(' ')
        if (command.isEmpty()) return null
        return skills.firstOrNull { it.command.equals(command, ignoreCase = true) }
    }
}
