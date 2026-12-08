package talkingshell.ide.agent

import talkingshell.core.agent.AgentException
import talkingshell.core.agent.AgentMessage
import talkingshell.core.agent.LlmClient
import talkingshell.core.agent.LlmDelta
import talkingshell.core.agent.LlmResponse
import talkingshell.core.agent.LlmUsage
import talkingshell.core.agent.MiniJson
import talkingshell.core.model.ModelProfile
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * 用 JDK 内置 HttpClient 调用 chat API。
 *
 * openai / ollama / custom 走 OpenAI 兼容的 `/chat/completions`；
 * anthropic 走 `/v1/messages`，并把 system 消息提到顶层字段。
 *
 * 一律带 `stream: true` 请求，用 SSE 边收边把增量交给界面；
 * 少数网关会忽略该参数直接返回整段 JSON，此时按整段回调一次，行为保持一致。
 */
internal class LlmChatClient(
    private val profile: ModelProfile,
    private val apiKey: String,
) : LlmClient {

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()

    override fun complete(messages: List<AgentMessage>, onDelta: (LlmDelta) -> Unit): LlmResponse {
        val anthropic = profile.library.equals("anthropic", ignoreCase = true)
        val uri = URI.create(if (anthropic) anthropicEndpoint(profile.baseUrl) else openAiEndpoint(profile.baseUrl))
        val body = if (anthropic) anthropicBody(messages) else openAiBody(messages)

        val builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        if (anthropic) {
            builder.header("x-api-key", apiKey).header("anthropic-version", "2023-06-01")
        } else if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer $apiKey")
        }

        val response = try {
            http.send(
                builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw AgentException("模型请求被中断", e)
        } catch (e: Exception) {
            throw AgentException("无法连接模型服务：${e.message.orEmpty()}", e)
        }

        val stream = response.body()
        if (response.statusCode() !in 200..299) {
            val text = stream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
            throw AgentException("模型返回 HTTP ${response.statusCode()}：${preview(text)}")
        }

        val sse = response.headers().firstValue("content-type").orElse("")
            .contains("text/event-stream", ignoreCase = true)

        return try {
            if (sse) {
                readStream(stream, anthropic, onDelta)
            } else {
                // 网关忽略了 stream=true：整段 JSON 当一次增量回调，界面照常显示
                val text = stream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
                extractContent(text, anthropic).also { parsed ->
                    if (parsed.reasoning.isNotEmpty()) onDelta(LlmDelta(reasoning = parsed.reasoning))
                    if (parsed.content.isNotEmpty()) onDelta(LlmDelta(content = parsed.content))
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw AgentException("模型请求被中断", e)
        } catch (e: AgentException) {
            throw e
        } catch (e: Exception) {
            throw AgentException("读取模型流式输出失败：${e.message.orEmpty()}", e)
        }
    }

    private fun openAiBody(messages: List<AgentMessage>): String = MiniJson.stringify(
        mapOf(
            "model" to profile.model,
            "messages" to messages.map { mapOf("role" to it.role, "content" to it.content) },
            "temperature" to 0.2,
            "max_tokens" to MAX_TOKENS,
            "stream" to true,
            // 流式下用量只在最后一个空 choices 的块里给，必须显式索要
            "stream_options" to mapOf("include_usage" to true),
        )
    )

    private fun anthropicBody(messages: List<AgentMessage>): String = MiniJson.stringify(
        mapOf(
            "model" to profile.model,
            "max_tokens" to MAX_TOKENS,
            "system" to messages.filter { it.role == "system" }.joinToString("\n\n") { it.content },
            "messages" to messages.filterNot { it.role == "system" }
                .map { mapOf("role" to it.role, "content" to it.content) },
            "stream" to true,
        )
    )

    /**
     * 逐行读 SSE：两种协议的事件都放在 `data:` 行里，按各自的结构分流。
     *
     * 增量先攒 60ms 再回调：每个 token 都触发一次界面重组会明显拖慢 EDT，
     * 攒批之后观感仍是流式，事件量降一个数量级。
     */
    private fun readStream(
        raw: InputStream,
        anthropic: Boolean,
        onDelta: (LlmDelta) -> Unit,
    ): LlmResponse {
        val reasoning = StringBuilder()
        val content = StringBuilder()
        val pendingReasoning = StringBuilder()
        val pendingContent = StringBuilder()
        var lastFlush = System.nanoTime()
        var failure: String? = null
        // 流式用量分散在不同事件里，按字段各自取最大值后合并
        var usageInput = 0
        var usageOutput = 0
        var usageCached = 0

        fun applyUsage(value: Any?) {
            val parsed = usageOf(value, anthropic) ?: return
            usageInput = maxOf(usageInput, parsed.inputTokens)
            usageOutput = maxOf(usageOutput, parsed.outputTokens)
            usageCached = maxOf(usageCached, parsed.cachedInputTokens)
        }

        fun flush() {
            if (pendingReasoning.isNotEmpty()) {
                onDelta(LlmDelta(reasoning = pendingReasoning.toString()))
                pendingReasoning.setLength(0)
            }
            if (pendingContent.isNotEmpty()) {
                onDelta(LlmDelta(content = pendingContent.toString()))
                pendingContent.setLength(0)
            }
            lastFlush = System.nanoTime()
        }

        raw.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty()) continue
                if (payload == "[DONE]") break
                val event = runCatching { MiniJson.map(MiniJson.parse(payload)) }.getOrNull() ?: continue

                var reasoningDelta: String? = null
                var contentDelta: String? = null
                if (anthropic) {
                    val type = MiniJson.string(event["type"]).orEmpty()
                    val delta = MiniJson.map(event["delta"])
                    when {
                        type == "content_block_delta" &&
                            MiniJson.string(delta?.get("type")) == "thinking_delta" ->
                            reasoningDelta = MiniJson.string(delta?.get("thinking"))

                        type == "content_block_delta" ->
                            contentDelta = MiniJson.string(delta?.get("text"))

                        // 输入用量在 message_start，输出用量在最后的 message_delta
                        type == "message_start" ->
                            applyUsage(MiniJson.map(event["message"])?.get("usage"))

                        type == "message_delta" -> applyUsage(event["usage"])

                        type == "error" -> failure = errorMessage(event)
                    }
                } else {
                    failure = errorMessage(event) ?: failure
                    applyUsage(event["usage"])
                    val choice = MiniJson.list(event["choices"])?.firstOrNull()?.let { MiniJson.map(it) }
                    val delta = MiniJson.map(choice?.get("delta"))
                    // 推理内容各家字段名不统一：reasoning_content（DeepSeek 等）、reasoning（部分网关）
                    reasoningDelta = MiniJson.string(delta?.get("reasoning_content"))
                        ?: MiniJson.string(delta?.get("reasoning"))
                    contentDelta = textOf(delta?.get("content"))
                }

                if (!reasoningDelta.isNullOrEmpty()) {
                    reasoning.append(reasoningDelta)
                    pendingReasoning.append(reasoningDelta)
                }
                if (!contentDelta.isNullOrEmpty()) {
                    content.append(contentDelta)
                    pendingContent.append(contentDelta)
                }
                if (System.nanoTime() - lastFlush >= FLUSH_INTERVAL_NANOS) flush()
            }
        }
        flush()

        failure?.let { message ->
            if (content.isBlank()) throw AgentException("模型返回流式错误：$message")
        }
        if (content.isBlank()) {
            throw AgentException("模型返回无内容：${preview(reasoning.toString().ifBlank { "流式响应为空" })}")
        }
        return LlmResponse(
            reasoning = reasoning.toString(),
            content = content.toString().trim(),
            usage = LlmUsage(usageInput, usageOutput, usageCached).takeUnless { it.isEmpty },
        )
    }

    /**
     * 把接口返回的 `usage` 归一成 [LlmUsage]。
     *
     * 三家字段名不同：OpenAI 是 `prompt_tokens` / `completion_tokens`，
     * 缓存命中藏在 `prompt_tokens_details.cached_tokens`（DeepSeek 另有 `prompt_cache_hit_tokens`）；
     * Anthropic 是 `input_tokens` / `output_tokens` / `cache_read_input_tokens`。
     */
    private fun usageOf(value: Any?, anthropic: Boolean): LlmUsage? {
        val usage = MiniJson.map(value) ?: return null

        fun number(key: String): Int = (usage[key] as? Number)?.toInt() ?: 0

        return if (anthropic) {
            LlmUsage(
                inputTokens = number("input_tokens"),
                outputTokens = number("output_tokens"),
                cachedInputTokens = number("cache_read_input_tokens"),
            )
        } else {
            val cached = MiniJson.map(usage["prompt_tokens_details"])
                ?.let { (it["cached_tokens"] as? Number)?.toInt() }
                ?: number("prompt_cache_hit_tokens")
            LlmUsage(
                inputTokens = number("prompt_tokens"),
                outputTokens = number("completion_tokens"),
                cachedInputTokens = cached,
            )
        }
    }

    private fun extractContent(body: String, anthropic: Boolean): LlmResponse {
        val root = MiniJson.map(MiniJson.parse(body))
            ?: throw AgentException("模型返回不是 JSON 对象：${preview(body)}")

        var reasoning = ""
        var content: String?
        if (anthropic) {
            // Anthropic 把思考放在 type=thinking 的内容块里，正文在 type=text 的块里
            val blocks = MiniJson.list(root["content"]).orEmpty().mapNotNull { MiniJson.map(it) }
            reasoning = blocks
                .filter { it["type"] == "thinking" }
                .mapNotNull { MiniJson.string(it["thinking"]) }
                .joinToString("\n")
            content = blocks
                .filterNot { it["type"] == "thinking" }
                .mapNotNull { MiniJson.string(it["text"]) ?: MiniJson.string(it["content"]) }
                .joinToString("\n")
        } else {
            val choice = MiniJson.list(root["choices"])?.firstOrNull()?.let { MiniJson.map(it) }
            val message = choice?.get("message")?.let { MiniJson.map(it) }
            // 推理内容各家字段名不统一：reasoning_content（DeepSeek 等）、reasoning（部分网关）
            reasoning = MiniJson.string(message?.get("reasoning_content"))
                ?: MiniJson.string(message?.get("reasoning"))
                ?: MiniJson.string(choice?.get("reasoning_content"))
                ?: ""
            content = textOf(message?.get("content"))
        }

        val text = content
        if (text.isNullOrBlank()) {
            val error = errorMessage(root)
            throw AgentException("模型返回无内容：${error ?: preview(body)}")
        }
        return LlmResponse(
            reasoning = reasoning,
            content = text,
            usage = usageOf(root["usage"], anthropic)?.takeUnless { it.isEmpty },
        )
    }

    /** `content` 既可能是纯字符串，也可能是分段数组，两种都摊平成文本。 */
    private fun textOf(value: Any?): String? = when (value) {
        is String -> value
        is List<*> -> value.mapNotNull { part ->
            MiniJson.map(part)?.let { MiniJson.string(it["text"]) ?: MiniJson.string(it["content"]) }
        }.joinToString("\n")
        else -> null
    }

    private fun errorMessage(root: Map<*, *>): String? =
        MiniJson.map(root["error"])?.let { MiniJson.string(it["message"]) ?: MiniJson.string(it["type"]) }

    private fun openAiEndpoint(base: String): String {
        val root = base.trim().trimEnd('/')
        return if (root.endsWith("/chat/completions", ignoreCase = true)) root else "$root/chat/completions"
    }

    private fun anthropicEndpoint(base: String): String {
        val root = base.trim().trimEnd('/')
        return if (root.endsWith("/v1", ignoreCase = true)) "$root/messages" else "$root/v1/messages"
    }

    private fun preview(body: String): String =
        body.replace('\n', ' ').replace('\r', ' ').take(300)

    private companion object {
        const val MAX_TOKENS = 4096

        /** 流式增量的攒批间隔：60ms 约等于一帧多一点，观感连续且事件不多。 */
        const val FLUSH_INTERVAL_NANOS = 60_000_000L
    }
}
