package talkingshell.core.model

/**
 * 首页 compose 分区里保存的一条「目标 + 操作」组合。
 *
 * target / action 各自分两部分：从列表点选的整体 token，以及输入框里剩余的手输文本。
 * 点击组合时这两部分原样回填，因此重放的仍是同一个 token，而不是拼好的字符串。
 */
data class ComposePreset(
    val id: String,
    val targetTokens: List<String> = emptyList(),
    val target: String = "",
    val actionTokens: List<String> = emptyList(),
    val action: String = "",
) {
    /** 列表行里展示的目标摘要，过长时截断，避免撑破一行。 */
    val targetLabel: String get() = label(targetTokens, target)

    /** 列表行里展示的操作摘要。 */
    val actionLabel: String get() = label(actionTokens, action)

    fun isBlank(): Boolean =
        targetTokens.all { it.isBlank() } && target.isBlank() &&
            actionTokens.all { it.isBlank() } && action.isBlank()

    private fun label(tokens: List<String>, text: String): String {
        val joined = (tokens + text)
            .joinToString(" ") { it.trim() }
            .replace(Regex("\\s+"), " ")
            .trim()
        return when {
            joined.isEmpty() -> "—"
            joined.length > 48 -> joined.take(47) + "…"
            else -> joined
        }
    }
}
