package talkingshell.ide.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.jewel.ui.component.Text
import talkingshell.core.agent.AgentStep
import talkingshell.core.agent.AgentStepKind
import talkingshell.ide.ui.BlinkingCursor
import talkingshell.ide.ui.CollapsibleLabel
import talkingshell.ide.ui.Style
import java.util.Locale

/**
 * 工具窗口右侧的模型交互区。
 *
 * 左边编辑区跑那一轮 ReAct 并显示命令与执行结果，这里显示模型这一轮说了什么：
 * 深度思考（模型自己的推理，默认折叠，可点展开）与正文（直接展开）。
 * 两块都按流式增量长出来，滚动跟着文本长度走。
 * 空窗期（等模型、跑命令）显示一行状态提示，整轮结束后底部补一行 token 用量与耗时。
 */
@Composable
internal fun AgentConsole(
    modelName: String,
    target: String,
    running: Boolean,
    steps: List<AgentStep>,
    status: String?,
    summary: AgentRunSummary?,
    style: Style,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    // 深度思考默认折叠：展开状态按步骤序号记录，换一轮（步骤清空）后一起复位
    var expandedReasoning by remember { mutableStateOf(setOf<Int>()) }
    // 趁流式输出时被点开的块：输出结束后自动收回，避免占着地方
    var collapseAfterStream by remember { mutableStateOf(setOf<Int>()) }
    // 流式增量只改最后一条的文本、不改变条数，滚动要跟着总字数走
    val streamedChars = steps.sumOf { it.text.length }
    // 只在用户本来就贴着底部时才跟随输出：往上翻看历史时不能把人一次次拽回底部
    LaunchedEffect(scroll.maxValue, streamedChars, steps.size) {
        val slack = (scroll.viewportSize / 3).coerceAtLeast(24)
        if (scroll.maxValue - scroll.value <= slack) scroll.scrollTo(scroll.maxValue)
    }
    LaunchedEffect(steps.size, streamedChars, running) {
        if (steps.isEmpty()) {
            expandedReasoning = emptySet()
            collapseAfterStream = emptySet()
            return@LaunchedEffect
        }
        // 只有最后一条还在长；整轮停了就都算输出结束（索引 -1 让全部块结算）
        val streamingIndex = if (running) steps.lastIndex else -1
        val settled = collapseAfterStream.filter { it != streamingIndex }.toSet()
        if (settled.isNotEmpty()) {
            expandedReasoning = expandedReasoning - settled
            collapseAfterStream = collapseAfterStream - settled
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CollapsibleLabel(
                text = "model",
                style = style,
                expanded = true,
                onToggle = null,
                summary = "@$modelName → ${target.ifBlank { "(未选目标)" }}",
                modifier = Modifier.weight(1f),
            )
            Text(
                if (running) "RUNNING" else "READY",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = if (running) style.accent else style.muted
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
        ) {
            if (steps.isEmpty()) {
                Text(
                    "// 在 action 里输入问题回车，这里会显示问题、深度思考与正文",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.muted.copy(alpha = 0.8f)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    steps.forEachIndexed { index, step ->
                        when (step.kind) {
                            // 用户这一轮提的问题：`$` 提示符，和编辑区手输命令同一套视觉语言
                            AgentStepKind.USER -> QuestionBlock(step.text, style)

                            AgentStepKind.REASONING -> ReasoningBlock(
                                text = step.text,
                                style = style,
                                expanded = index in expandedReasoning,
                                onToggle = {
                                    if (index in expandedReasoning) {
                                        expandedReasoning = expandedReasoning - index
                                        collapseAfterStream = collapseAfterStream - index
                                    } else {
                                        expandedReasoning = expandedReasoning + index
                                        // 这块还在长出字就被点开：写完自动收起；已写完的则保持打开
                                        if (running && index == steps.lastIndex) {
                                            collapseAfterStream = collapseAfterStream + index
                                        }
                                    }
                                },
                            )

                            // 正文里混着 ReAct 协议（Thought / Action / Action Input）：
                            // 只留 Thought（次要色）与 Final Answer（正文），Action 那两行交给终端
                            AgentStepKind.MESSAGE -> replyBody(step.text)?.let { body ->
                                if (body.isThought) ThoughtLine(body.text, style) else ContentBlock(body.text, style)
                            }

                            AgentStepKind.ERROR -> Text(
                                "! ${step.text}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = style.danger,
                            )

                            else -> Unit
                        }
                    }
                }
            }
        }

        // 空窗期的活动提示：等模型、跑命令时面板不至于看起来像卡住
        status?.let { ActivityLine(it, style) }

        // 对话底部：整轮结束后给一行 token 用量与耗时，跑的过程中不占位
        summary?.let { UsageLine(it, style) }
    }
}

/**
 * 运行中的状态行：`// 等待模型响应...`，末尾带一个闪烁方块表示还在动。
 *
 * 只在“等模型”与“跑命令”这两段空窗期出现；深度思考或正文一开始输出就让位给真实内容。
 */
@Composable
private fun ActivityLine(text: String, style: Style) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "//",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted.copy(alpha = 0.8f),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent.copy(alpha = 0.85f),
        )
        Spacer(Modifier.width(6.dp))
        BlinkingCursor(style, width = 6.dp, height = 11.dp)
    }
}

/**
 * 底部统计行：`▸ usage  in 12.3k · out 456 · cache 8.1k (66%) · 4.3s`
 *
 * 与上面的 `▸` 标题、等宽数字保持同一套终端语法，数字用正文色、标签用次要色，
 * 时长用荧光色收尾。接口没给用量时（部分网关不返回 usage）只留耗时。
 */
@Composable
private fun UsageLine(summary: AgentRunSummary, style: Style) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "▸ usage",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.muted,
            letterSpacing = 1.5.sp,
        )
        Spacer(Modifier.width(10.dp))

        val usage = summary.usage
        if (!usage.isEmpty) {
            Metric("in", compactTokens(usage.inputTokens), style)
            MetricDivider(style)
            Metric("out", compactTokens(usage.outputTokens), style)
            if (usage.cachedInputTokens > 0) {
                MetricDivider(style)
                val hitRate = if (usage.inputTokens > 0) {
                    "${usage.cachedInputTokens * 100 / usage.inputTokens}%"
                } else {
                    "-"
                }
                Metric("cache", "${compactTokens(usage.cachedInputTokens)} ($hitRate)", style)
            }
            MetricDivider(style)
        }
        Text(
            formatDuration(summary.elapsedMillis),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = style.accent.copy(alpha = 0.9f),
        )
    }
}

/** 统计行里的一个 `label value` 片段。 */
@Composable
private fun Metric(label: String, value: String, style: Style) {
    Text(
        label,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted.copy(alpha = 0.8f),
    )
    Spacer(Modifier.width(4.dp))
    Text(
        value,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        color = style.primary,
    )
}

/** 统计片段之间的 `·` 分隔符。 */
@Composable
private fun MetricDivider(style: Style) {
    Text(
        "·",
        modifier = Modifier.padding(horizontal = 6.dp),
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        color = style.muted.copy(alpha = 0.6f),
    )
}

/** 大数字收成 k：45231 → 45.2k，够看量级又不占宽。 */
private fun compactTokens(value: Int): String =
    if (value < 1000) value.toString() else String.format(Locale.ROOT, "%.1fk", value / 1000.0)

private fun formatDuration(millis: Long): String = when {
    millis < 1000L -> "${millis}ms"
    millis < 60_000L -> String.format(Locale.ROOT, "%.1fs", millis / 1000.0)
    else -> "${millis / 60_000L}m ${(millis % 60_000L) / 1000L}s"
}

/** 用户提问：`$` 提示符 + 问题原文，和编辑区的手输命令保持同一套终端符号。 */
@Composable
private fun QuestionBlock(text: String, style: Style) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            "$",
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = style.accent,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = style.primary,
        )
    }
}

/**
 * 深度思考：走终端折叠语法 `▾ 深度思考   120 chars`，正文缩进一级并挂一条竖线。
 *
 * 默认折叠；是否展开由调用方按步骤序号管理（流式中点开的块写完会自动收回）。
 * 不套卡片边框：编辑区里的输出行也是“缩进 + 竖线”，两处保持同一种层级表达，
 * 思考用次要色压住，不跟正文抢注意力。
 */
@Composable
private fun ReasoningBlock(
    text: String,
    style: Style,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (expanded) "▾" else "▸",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "深度思考",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted,
                letterSpacing = 1.5.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${text.length} chars",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = style.muted.copy(alpha = 0.7f),
            )
        }
        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(style.muted.copy(alpha = 0.4f)),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = style.primary.copy(alpha = 0.65f),
                )
            }
        }
    }
}

/** 一轮里模型给出的 Thought：协议内的可见推理，用次要色压住，不跟最终回复抢视觉权重。 */
@Composable
private fun ThoughtLine(text: String, style: Style) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            "·",
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = style.accent.copy(alpha = 0.8f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = style.primary.copy(alpha = 0.6f),
        )
    }
}

/**
 * 回复：终端提示符 `>` 起头，正文直接排布，不加边框也不加标题。
 *
 * 正文里的 Markdown 标记按最小集渲染：`# 标题` 与 `**加粗**` 变粗体，
 * 其余语法（列表、代码块）原样保留等宽排布，避免把终端输出渲染成富文本页面。
 */
@Composable
private fun ContentBlock(text: String, style: Style) {
    // 流式增量每 60ms 变一次文本，按文本 remember，避免无关重组时重复解析
    val formatted = remember(text, style) { replyMarkdown(text, style) }

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            ">",
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = style.accent,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            formatted,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = style.primary,
        )
    }
}

/** 行首 1~6 个 `#` 后跟空白的标题行；行尾的 `#` 一并丢掉。 */
private val headingLine = Regex("""^\s*#{1,6}\s+(.+?)\s*#*\s*$""")

/** 中文小标题：`一、结论` / `四、建议` 这类独立成行、结尾不带标点的短行。 */
private val chineseHeading = Regex("""^\s*([一二三四五六七八九十]+、\s*\S[^。；，]{0,30})$""")

/** 无序列表项：`- ` / `* ` / `+ ` 缩进后接内容。 */
private val bulletItem = Regex("""^(\s*)[-*+]\s+(.+)$""")

/** 有序列表项：`1. ` / `1、` / `1) `，编号后接内容。 */
private val orderedItem = Regex("""^(\s*)(\d+[.、)])\s+(.+)$""")

/** 行内标记：`**加粗**` 与 `` `行内代码` ``，非贪婪、可混排。 */
private val inlineMarks = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")

/**
 * 模型正文 → 等宽富文本。
 *
 * 只解析让结构立起来的几种标记，不做完整 Markdown：
 * `## 标题` 放大加粗并用荧光色、`- ` 列表换成 `· `、`1.` 编号染色，
 * 行内 `` `命令` `` 去掉反引号并加淡底色，`**重点**` 加粗。
 * 其余语法（表格、引用、围栏）原样保留，避免把终端输出渲染成网页。
 */
internal fun replyMarkdown(raw: String, style: Style): AnnotatedString = buildAnnotatedString {
    raw.replace("\r\n", "\n").lines().forEachIndexed { index, line ->
        if (index > 0) append('\n')

        headingLine.matchEntire(line)?.let { heading ->
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, color = style.accent)) {
                appendInline(heading.groupValues[1], style)
            }
            return@forEachIndexed
        }
        chineseHeading.matchEntire(line)?.let { section ->
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, color = style.accent)) {
                appendInline(section.groupValues[1], style)
            }
            return@forEachIndexed
        }
        bulletItem.matchEntire(line)?.let { bullet ->
            append(bullet.groupValues[1])
            withStyle(SpanStyle(color = style.accent, fontWeight = FontWeight.Bold)) { append("· ") }
            appendInline(bullet.groupValues[2], style)
            return@forEachIndexed
        }
        orderedItem.matchEntire(line)?.let { item ->
            append(item.groupValues[1])
            withStyle(SpanStyle(color = style.accent, fontWeight = FontWeight.Bold)) {
                append(item.groupValues[2])
                append(' ')
            }
            appendInline(item.groupValues[3], style)
            return@forEachIndexed
        }
        appendInline(line, style)
    }
}

/** 逐段搬运一行，命中行内标记的片段换样式并丢掉标记符号。 */
private fun AnnotatedString.Builder.appendInline(line: String, style: Style) {
    var cursor = 0
    inlineMarks.findAll(line).forEach { match ->
        append(line.substring(cursor, match.range.first))
        val bold = match.groupValues[1]
        val code = match.groupValues[2]
        when {
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
            code.isNotEmpty() -> withStyle(SpanStyle(color = style.accent)) { append(code) }
        }
        cursor = match.range.last + 1
    }
    append(line.substring(cursor))
}

/** 正文里抽出来可显示的部分：[isThought] 为 true 时是协议内的 Thought，否则是最终回复。 */
internal data class ReplyBody(val text: String, val isThought: Boolean)

/** `Final Answer:` / `**Final Answer:**` 行首标记。 */
private val finalLabel = Regex("""(?im)^\s*(?:\*\*)?final\s+answer(?:\*\*)?\s*[:：]\s*""")

/** `Thought:` 行首标记。 */
private val thoughtLabel = Regex("""(?im)^\s*(?:\*\*)?thought(?:\*\*)?\s*[:：]\s*""")

/** `Action:` / `Action Input:` 行首标记：用来截断 Thought，并识别只有协议的行。 */
private val actionLabel = Regex("""(?im)^\s*(?:\*\*)?(?:action|action\s+input)(?:\*\*)?\s*[:：]""")

/**
 * 从一轮正文里抽出该显示的内容。
 *
 * 走 ReAct 协议时，模型的正文就是 `Thought / Action / Action Input` 三段本身，
 * 原样展示会把思考、命令、参数糊成一大片，也和终端里已经滚过的命令重复。这里只挑两条：
 * - 有 `Final Answer:` → 只显示答案部分，交给 Markdown 渲染成结构化结论；
 * - 否则有 `Thought:` → 只显示那句思考（次要色），让用户知道模型在想什么；
 * - 只有 `Action` / `Action Input` → 不显示（命令与输出都在编辑区终端里）。
 */
internal fun replyBody(raw: String): ReplyBody? {
    val text = raw.trim()
    if (text.isEmpty()) return null

    finalLabel.find(text)?.let { match ->
        val answer = text.substring(match.range.last + 1).trim()
        if (answer.isNotEmpty()) return ReplyBody(answer, isThought = false)
    }

    thoughtLabel.find(text)?.let { match ->
        val rest = text.substring(match.range.last + 1)
        val boundary = actionLabel.find(rest)?.range?.first ?: rest.length
        val thought = rest.substring(0, boundary).trim()
        if (thought.isNotEmpty()) return ReplyBody(thought, isThought = true)
    }

    if (actionLabel.containsMatchIn(text)) return null
    // 没有协议标记：整段当答案（有些模型直接给正文）
    return ReplyBody(text, isThought = false)
}
