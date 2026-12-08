package talkingshell.core.agent

import talkingshell.core.model.ModelProfile

/**
 * Action 输入框里的模型 token：`@模型名 问题`。
 *
 * 名字允许带空格，因此按已知名字的最长前缀匹配，而不是简单取第一个单词。
 */
object AgentActionToken {

    fun token(profile: ModelProfile): String = "@${profile.name}"

    fun parse(action: String, profiles: List<ModelProfile>): Pair<ModelProfile, String>? {
        val text = action.trim()
        if (!text.startsWith("@")) return null
        val profile = profiles
            .filter { it.name.isNotBlank() }
            .sortedByDescending { it.name.length }
            .firstOrNull { candidate ->
                val prefix = token(candidate)
                text.equals(prefix, ignoreCase = true) ||
                    text.length > prefix.length && text[prefix.length].isWhitespace() &&
                    text.startsWith(prefix, ignoreCase = true)
            } ?: return null
        return profile to text.drop(1 + profile.name.length).trim()
    }
}
