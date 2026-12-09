package talkingshell.ide.agent

import talkingshell.core.agent.AgentActionToken
import talkingshell.core.agent.AgentException
import talkingshell.core.agent.AgentResult
import talkingshell.core.agent.AgentStep
import talkingshell.core.agent.AgentTool
import talkingshell.core.agent.ReActAgent
import talkingshell.core.model.Connection
import talkingshell.core.model.ModelProfile
import talkingshell.ide.ui.TalkingShellSettings

/** 一次 Agent 运行的完整上下文；runId 用来区分同一标签页里的多次提问。 */
internal data class AgentRunRequest(
    val runId: Long,
    val target: String,
    val connection: Connection?,
    val profile: ModelProfile,
    val question: String,
    val password: String = "",
)

internal object AgentRunner {

    /** 从 action 输入框解析 `@模型名 问题`，模型列表来自当前设置。 */
    fun resolveActionToken(action: String): Pair<ModelProfile, String>? =
        AgentActionToken.parse(action, TalkingShellSettings.modelProfiles)

    /**
     * 跑一轮 ReAct。
     *
     * [tool] 由调用方提供：Agent 标签页把命令写进编辑区那个交互式 shell，
     * 因此这里是端口注入而不是自己造进程。
     */
    fun run(
        request: AgentRunRequest,
        tool: AgentTool,
        onStep: (AgentStep) -> Unit,
        isCancelled: () -> Boolean,
        confirm: ((command: String) -> String?)? = null,
    ): AgentResult {
        // 运行在后台线程：缓存未命中时允许阻塞读一次，并回填给 UI 使用
        val apiKey = TalkingShellSettings.apiKeyForRun(request.profile.id)
        if (!TalkingShellSettings.isModelConfigured(request.profile, apiKey)) {
            throw AgentException("模型配置不完整：请在设置里填写 library / model / base url / api key")
        }

        val context = buildString {
            append("目标连接：").append(request.target)
            request.connection?.let {
                append("；协议=").append(it.protocol)
                append("；端点=").append(it.endpoint)
            }
        }

        return ReActAgent(
            llm = LlmChatClient(request.profile, apiKey),
            tool = tool,
            maxSteps = 8,
            onStep = onStep,
            isCancelled = isCancelled,
            confirm = confirm,
        ).run(request.question, context)
    }
}
