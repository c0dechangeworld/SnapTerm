package talkingshell.ide.agent

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import talkingshell.core.agent.AgentStep
import talkingshell.core.agent.AgentStepKind
import talkingshell.core.agent.LlmUsage
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 一轮运行的收尾统计：token 用量（含缓存命中）与整轮耗时。
 *
 * 由发起运行的编辑区标签页在结束时发出，工具窗口底部按终端语法显示一行。
 */
data class AgentRunSummary(
    val usage: LlmUsage = LlmUsage(),
    val elapsedMillis: Long = 0,
)

/** 一轮运行的回放快照：订阅晚于运行开始时用它补齐界面状态。 */
data class AgentRunSnapshot(
    val runId: Long,
    val steps: List<AgentStep>,
    val summary: AgentRunSummary?,
    val running: Boolean,
)

/** 一轮 Agent 运行的订阅端。 */
interface AgentRunListener {
    fun onRunStarted(runId: Long)
    fun onStep(runId: Long, step: AgentStep)
    fun onRunFinished(runId: Long, summary: AgentRunSummary)
}

/**
 * 项目级的 Agent 运行事件总线。
 *
 * 一轮 ReAct 由左边编辑区的 Agent 标签页发起并执行（那里显示命令与执行结果），
 * 右边工具窗口只负责展示模型的深度思考与正文，通过这里拿到同一轮的步骤（含流式增量）
 * 以及结束时的 token 用量与耗时。
 *
 * 按项目隔离：两个项目同时开着插件也不会互相串流，project 关闭时随之释放。
 *
 * 订阅时会先回放最近一轮的步骤与统计，避免订阅晚于运行开始时丢内容；
 * 每个事件带序号，订阅者只接收订阅之后发生的事件，避免回放与排队中的实时回调重复。
 * 所有回调统一切回 EDT，订阅方可以直接改界面状态。
 */
@Service(Service.Level.PROJECT)
class AgentRunHub {

    /** 回放保留的轮数，够工具窗口晚订阅时补上最近一次运行。 */
    private val maxHistory = 8

    private val lock = Any()
    private data class Subscriber(val listener: AgentRunListener, val minSeq: Long)
    private val subscribers = CopyOnWriteArrayList<Subscriber>()
    private val history = LinkedHashMap<Long, MutableList<AgentStep>>()
    private val summaries = LinkedHashMap<Long, AgentRunSummary>()
    private val running = mutableSetOf<Long>()
    private var lastRunId = 0L
    private var seq = 0L

    /** 订阅并回放最近一轮：步骤与统计在锁内取快照，运行中订阅也能拿到正确的 running 状态。 */
    fun subscribe(listener: AgentRunListener): AgentRunSnapshot = synchronized(lock) {
        subscribers += Subscriber(listener, seq)
        AgentRunSnapshot(
            runId = lastRunId,
            steps = history[lastRunId].orEmpty().toList(),
            summary = summaries[lastRunId],
            running = lastRunId in running,
        )
    }

    fun unsubscribe(listener: AgentRunListener) {
        subscribers.removeAll { it.listener === listener }
    }

    fun publishStarted(runId: Long) {
        val eventSeq = synchronized(lock) {
            history[runId] = mutableListOf()
            lastRunId = runId
            running += runId
            while (history.size > maxHistory) {
                val oldest = history.keys.firstOrNull() ?: break
                history.remove(oldest)
                summaries.remove(oldest)
                running.remove(oldest)
            }
            summaries.remove(runId)
            ++seq
        }
        notifyListeners(eventSeq) { it.onRunStarted(runId) }
    }

    fun publishStep(runId: Long, step: AgentStep) {
        val eventSeq = synchronized(lock) {
            // 状态提示是瞬时信息：只推给当前订阅者，不写进历史，重放时不会看到过期的“执行中”
            if (step.kind != AgentStepKind.STATUS) {
                val steps = history.getOrPut(runId) { mutableListOf() }
                // 流式增量合并进同类上一步：重放的是整段文本，历史不会膨胀成几千条
                val last = steps.lastOrNull()
                if (step.append && last != null && last.kind == step.kind) {
                    steps[steps.lastIndex] = last.copy(text = last.text + step.text)
                } else {
                    steps += step.copy(append = false)
                }
            }
            ++seq
        }
        notifyListeners(eventSeq) { it.onStep(runId, step) }
    }

    fun publishFinished(runId: Long, summary: AgentRunSummary) {
        val eventSeq = synchronized(lock) {
            summaries[runId] = summary
            running.remove(runId)
            ++seq
        }
        notifyListeners(eventSeq) { it.onRunFinished(runId, summary) }
    }

    /**
     * 回调一律放到 EDT：订阅方直接改 Compose 状态，不用自己切线程。
     * 只通知事件序号晚于订阅时刻的订阅者，回放已经覆盖的旧事件不再重复投递。
     */
    private fun notifyListeners(eventSeq: Long, action: (AgentRunListener) -> Unit) {
        val app = ApplicationManager.getApplication()
        val snapshot = subscribers.filter { it.minSeq < eventSeq }.map { it.listener }
        if (app == null) {
            snapshot.forEach(action)
            return
        }
        app.invokeLater { snapshot.forEach(action) }
    }
}
