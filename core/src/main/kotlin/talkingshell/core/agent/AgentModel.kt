package talkingshell.core.agent

/** 发给模型的一条消息；role 保持小写，便于直接映射到各家 chat API。 */
data class AgentMessage(val role: String, val content: String) {
    companion object {
        fun system(content: String) = AgentMessage("system", content)
        fun user(content: String) = AgentMessage("user", content)
        fun assistant(content: String) = AgentMessage("assistant", content)
    }
}

enum class AgentStepKind {
    USER, THOUGHT, REASONING, MESSAGE, ACTION, OBSERVATION, FINAL, ERROR, CONFIRM, TURN,

    /** 瞬时状态提示（等待模型响应 / 命令执行中）：只推给界面，不写进轨迹历史。 */
    STATUS,
}

/**
 * 一次模型调用的 token 用量。
 *
 * [cachedInputTokens] 是输入里命中前缀缓存的部分（OpenAI 的 `cached_tokens`、
 * Anthropic 的 `cache_read_input_tokens`、DeepSeek 的 `prompt_cache_hit_tokens`），
 * 它是 [inputTokens] 的子集，用来看缓存有没有生效。
 */
data class LlmUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedInputTokens: Int = 0,
) {
    val isEmpty: Boolean get() = inputTokens == 0 && outputTokens == 0 && cachedInputTokens == 0

    operator fun plus(other: LlmUsage) = LlmUsage(
        inputTokens = inputTokens + other.inputTokens,
        outputTokens = outputTokens + other.outputTokens,
        cachedInputTokens = cachedInputTokens + other.cachedInputTokens,
    )
}

/**
 * 一次模型回复。
 *
 * [reasoning] 是模型自己给的深度思考内容（OpenAI 兼容接口里的 `reasoning_content`，
 * Anthropic 的 thinking 块），[content] 是正文，也就是 ReAct 协议里要解析的那段。
 * 两者分开保留，界面才能把“它怎么想的”和“它说了什么”分开展示。
 * [usage] 是这次调用的 token 用量，接口没给时为 null。
 */
data class LlmResponse(
    val reasoning: String = "",
    val content: String = "",
    val usage: LlmUsage? = null,
)

/**
 * 流式增量：模型边生成边回调，[reasoning] 与 [content] 通常只有一项非空。
 *
 * 非流式的实现也可以在拿到完整回复后回调一次全文，消费方统一按增量追加，
 * 不必再区分“一次到底”和“逐字到达”两条路径。
 */
data class LlmDelta(
    val reasoning: String = "",
    val content: String = "",
)

/**
 * Agent 执行轨迹中的一步，UI 按 kind 决定前缀和颜色。
 *
 * [append] 为 true 表示这段文本是流式增量，应接到同类上一步的尾部；
 * 消费方（运行总线、工具窗口）据此合并，历史重放时仍是完整文本。
 */
data class AgentStep(val kind: AgentStepKind, val text: String, val append: Boolean = false)

/** 一次 ReAct 运行的产物；[usage] 是全部轮次累加的 token 用量。 */
data class AgentResult(
    val answer: String,
    val steps: List<AgentStep>,
    val exhausted: Boolean = false,
    val cancelled: Boolean = false,
    val usage: LlmUsage = LlmUsage(),
)

/** 模型调用端口，由 ide 层用具体 HTTP 客户端实现。 */
interface LlmClient {

    /**
     * 请求一次回复；[onDelta] 用于把流式增量尽早交给界面。
     *
     * 返回值仍是完整回复：正文用于解析 ReAct 协议，增量只负责展示。
     */
    fun complete(messages: List<AgentMessage>, onDelta: (LlmDelta) -> Unit = {}): LlmResponse
}

/** Agent 可调用的工具端口；出错应返回描述性文本而不是抛异常。 */
interface AgentTool {
    val name: String
    fun execute(input: String): String

    /** 返回 true 时 ReActAgent 会在执行前向用户确认；允许用户在确认时改写命令。 */
    fun requiresConfirmation(input: String): Boolean = false
}

class AgentException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
