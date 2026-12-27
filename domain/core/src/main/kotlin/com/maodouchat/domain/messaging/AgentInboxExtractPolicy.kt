package com.maodouchat.domain.messaging

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class InboxExtractKind { MENTION, QUESTION, COMMITMENT }

/** 模型输出的一条候选，只带类型、来源行号与时间原文，正文以源消息为准。 */
data class InboxExtractCandidate(
    val kind: InboxExtractKind,
    val lineIndex: Int,
    val dueText: String?,
)

/** 送进提示词的一条未读消息事实（编号从 1 开始）。 */
data class InboxExtractSource(
    val index: Int,
    val chatId: String,
    val chatTitle: String,
    val sender: String,
    val text: String,
    val sentAtMillis: Long,
)

data class InboxExtractItem(
    val key: String,
    val kind: InboxExtractKind,
    val chatId: String,
    val chatTitle: String,
    val sender: String,
    val text: String,
    val dueRaw: String?,
    val due: AgentResolvedTime?,
)

sealed interface InboxExtractParse {
    data class Candidates(val items: List<InboxExtractCandidate>) : InboxExtractParse

    /** 模型明确回答没有。 */
    data object None : InboxExtractParse

    /** 模型输出无法解析；调用方按失败呈现，不能当成「没有」。 */
    data object Invalid : InboxExtractParse
}

/**
 * 「@我 / 问题 / 时间约定」提取的纯规则。
 *
 * 模型只负责挑行与抄时间原文，行号回到本地查源消息，所以会话 id、发送者、
 * 正文都来自本机取数，不采信模型转述；时间解析也在本地做，解析不出保留原文。
 */
object AgentInboxExtractPolicy {

    const val MAX_ITEMS: Int = 40
    const val MAX_ITEM_TEXT_CHARS: Int = 240

    /** 提示词每行的编号与发送时间开销，计入 12k 单次预算。 */
    const val LINE_OVERHEAD_CHARS: Int = 24

    private const val MAX_DUE_CHARS = 60

    private val stampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val noneWords = setOf("无", "没有", "none", "null", "-", "—")
    private val lineBreakOrTabRegex = Regex("[\\r\\n\\t]+")
    private val whitespaceRegex = Regex("\\s+")

    fun instruction(truncated: Boolean): String = buildString {
        append(
            "下面是机主若干会话的未读消息，每行格式为「[编号] 会话/发送者 (发送时间): 内容」。\n" +
                "请只挑出三类内容：\n" +
                "- mention：明确 @机主，或点名让机主看到的消息；\n" +
                "- question：直接向机主提问、请求确认或请求帮忙的消息；\n" +
                "- commitment：和机主约定了具体时间或截止时间的安排。\n" +
                "每条输出一行，用制表符分隔三个字段：类型\\t编号\\t时间原文。\n" +
                "类型只能是 mention / question / commitment；编号必须来自上面的方括号数字；\n" +
                "时间原文只填消息里真实出现的时间说法（例如「明天下午3点」「周五前」），必须逐字抄写，没有就留空；\n" +
                "不要改写、不要补全、不要编造时间，也不要输出解释或编号之外的文字。\n" +
                "同一编号最多输出两次（例如既是问题又是约定）；没有任何命中就只输出「无」。\n" +
                "只依据给定内容，不要声称你已在聊天里执行了任何操作。"
        )
        if (truncated) {
            append("\n注意：未读太多，本次只覆盖最近一部分，请不要据此断言更早的消息里没有事项。")
        }
    }

    fun sourceLine(
        index: Int,
        chatTitle: String,
        sender: String,
        text: String,
        sentAtMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val stamp = Instant.ofEpochMilli(sentAtMillis).atZone(zoneId).format(stampFormatter)
        val singleLine = text.replace(lineBreakOrTabRegex, " ")
        return "[$index] $chatTitle/$sender ($stamp): $singleLine"
    }

    fun parse(raw: String): InboxExtractParse {
        val cleaned = raw.replace("```", "").trim()
        if (cleaned.isBlank()) return InboxExtractParse.Invalid
        if (cleaned.lowercase().trimEnd('。', '.', '!', '！') in noneWords) {
            return InboxExtractParse.None
        }

        val seen = mutableSetOf<InboxExtractCandidate>()
        val candidates = mutableListOf<InboxExtractCandidate>()
        for (line in cleaned.lineSequence()) {
            val trimmed = line.trim().trimStart('-', '*', '•', ' ').trim()
            if (trimmed.isBlank() || trimmed.lowercase().trimEnd('。', '.') in noneWords) continue
            val fields = trimmed.split('\t')
            if (fields.size < 2) continue
            val kind = parseKind(fields[0]) ?: continue
            val index = parseIndex(fields[1]) ?: continue
            val due = fields.getOrNull(2)
                ?.trim()
                ?.trim('"', '“', '”', '\'')
                ?.take(MAX_DUE_CHARS)
                ?.takeIf { it.isNotBlank() && it.lowercase() !in noneWords }
            val candidate = InboxExtractCandidate(kind, index, due)
            if (seen.add(candidate)) candidates += candidate
            if (candidates.size >= MAX_ITEMS) break
        }
        return if (candidates.isEmpty()) InboxExtractParse.Invalid else InboxExtractParse.Candidates(candidates)
    }

    fun assemble(
        sources: List<InboxExtractSource>,
        candidates: List<InboxExtractCandidate>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<InboxExtractItem> {
        val byIndex = sources.associateBy { it.index }
        val seen = mutableSetOf<String>()
        val items = mutableListOf<InboxExtractItem>()
        for (candidate in candidates) {
            val source = byIndex[candidate.lineIndex] ?: continue
            val text = source.text.trim().replace(whitespaceRegex, " ")
            if (text.isBlank()) continue
            val display = if (text.length > MAX_ITEM_TEXT_CHARS) {
                text.take(MAX_ITEM_TEXT_CHARS - 1).trimEnd() + "…"
            } else {
                text
            }
            val dueRaw = candidate.dueText?.takeIf { it.isNotBlank() }
            val key = "${candidate.kind.name}|${source.chatId}|$display|${dueRaw.orEmpty()}"
            if (!seen.add(key)) continue
            val reference = Instant.ofEpochMilli(source.sentAtMillis).atZone(zoneId).toLocalDateTime()
            items += InboxExtractItem(
                key = key,
                kind = candidate.kind,
                chatId = source.chatId,
                chatTitle = source.chatTitle,
                sender = source.sender,
                text = display,
                dueRaw = dueRaw,
                due = dueRaw?.let { AgentTimeExpressionParser.parse(it, reference) },
            )
            if (items.size >= MAX_ITEMS) break
        }
        return items
    }

    private fun parseKind(raw: String): InboxExtractKind? = when (raw.trim().lowercase()) {
        "mention", "at", "@", "提及" -> InboxExtractKind.MENTION
        "question", "ask", "问题", "提问", "疑问" -> InboxExtractKind.QUESTION
        "commitment", "deadline", "schedule", "约定", "时间" -> InboxExtractKind.COMMITMENT
        else -> null
    }

    private fun parseIndex(raw: String): Int? =
        raw.trim()
            .removePrefix("编号")
            .trim()
            .trim('[', ']', '#', ':', '：', ' ')
            .toIntOrNull()
}
