package talkingshell.core.agent

/**
 * Agent 自动执行命令的最低限度安全闸门。
 *
 * 目标是拦住不可逆的破坏性命令；它不能替代人工审查，也不是沙箱。
 */
object AgentCommandGuard {

    const val MAX_COMMAND_LENGTH = 2000

    private val blockedPatterns = listOf(
        Regex("""(?i)(^|[;&|]\s*)(sudo\s+)?rm\s+-[a-z]*[rf][a-z]*\s+/(?:\s|$|;)"""),
        Regex("""(?i)(^|[;&|]\s*)(sudo\s+)?rm\s+-[a-z]*[rf][a-z]*\s+/(etc|var|usr|bin|sbin|lib|home|root|System|Applications)(?:/|\s|$|;)"""),
        Regex("""(?i)\bmkfs(\.\w+)?\s+"""),
        Regex("""(?i)\bdd\s+if=.*\bof=/dev/"""),
        Regex("""(?i)\b(shutdown|reboot|halt|poweroff)\b"""),
        Regex("""(?i)\bchmod\s+-R\s+777\s+/(?:\s|$)"""),
        Regex("""(?i):\s*\(\s*\)\s*\{\s*\|"""),
        Regex("""(?i)\b(curl|wget)\b[^\n|]*\|\s*(sudo\s+)?(?:/bin/|/usr/bin/)?(sh|bash)\b"""),
    )

    /** 返回非空字符串表示拒绝执行，内容是给模型看的中文原因。 */
    fun reject(command: String): String? {
        val clean = command.trim()
        if (clean.isEmpty()) return "命令为空，请重新给出一条 shell 命令。"
        if (clean.contains('\n') || clean.contains('\r')) {
            return "命令必须是单行；叙述文字请写在 Thought 或 Final Answer 里，不要放进 Action Input。"
        }
        if (clean.length > MAX_COMMAND_LENGTH) return "命令过长（上限 $MAX_COMMAND_LENGTH 字符），请拆成多条。"
        blockedPatterns.firstOrNull { it.containsMatchIn(clean) }?.let {
            return "安全策略拒绝执行该破坏性命令；请改用只读排查命令。"
        }
        return null
    }

    private val readOnlyCommands = setOf(
        "cat", "head", "tail", "less", "more", "grep", "egrep", "fgrep", "rg", "find",
        "ls", "ll", "la", "pwd", "whoami", "id", "date", "uptime", "df", "du", "free",
        "ps", "top", "htop", "uname", "hostname", "env", "printenv", "echo", "printf",
        "wc", "sort", "uniq", "cut", "tr", "stat", "ss", "netstat", "ip", "ifconfig",
        "journalctl", "which", "whereis", "type", "test", "true", "false",
        "sleep", "clear",
    )
    private val redirection = Regex("""(?<!2)>|&>""")
    private val findMutation = Regex("""(?i)(-delete\b|-exec(?:dir)?\b)""")
    private val httpMutation = Regex("""(?i)(-X\s*(POST|PUT|PATCH|DELETE)\b|-d\b|--data\b|--post\b)""")
    private val sedMutation = Regex("""(?i)\bsed\s+[^\n]*-i\b""")
    private val statusOnly = Regex("""(?i)\s(status|is-active|is-enabled|list-units|cat|logs|ps|images|info|version|inspect)\b""")

    /**
     * 是否需要在执行前让用户确认。
     *
     * 白名单命令且无重定向时直接放行；其余（包括写操作、管道里的非白名单命令）都要确认。
     */
    fun requiresConfirmation(command: String): Boolean {
        val clean = command.trim()
        if (clean.isEmpty()) return false
        if (redirection.containsMatchIn(clean)) return true

        val normalized = clean.replace("2>&1", " ").replace("&>/dev/null", " ")
        val parts = normalized.split(Regex("""[;&|\n]""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false

        return parts.any { part ->
            val head = part.split(Regex("""\s"""), limit = 2).first().substringAfterLast('/').lowercase()
            when (head) {
                "systemctl", "service", "docker" -> !statusOnly.containsMatchIn(part)
                "curl", "wget" -> httpMutation.containsMatchIn(part)
                "find" -> findMutation.containsMatchIn(part)
                else -> head !in readOnlyCommands || sedMutation.containsMatchIn(part)
            }
        }
    }
}
