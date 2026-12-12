package com.maodouchat.domain.messaging

/** 参与本次摘要的一个会话（只带展示用标题与条数，不带正文）。 */
data class UnreadDigestChat(
    val chatId: String,
    val title: String,
    val unreadCount: Int,
    val includedMessages: Int,
)

/** 一次未读摘要的取数结果；正文只放在 [contextMessages] 里，供单次模型调用。 */
data class UnreadDigest(
    val chats: List<UnreadDigestChat>,
    val contextMessages: List<AiContextMessage>,
    val totalUnread: Int,
    val includedMessages: Int,
    val truncated: Boolean,
)

/**
 * 未读摘要的纯规则：取数上限、12k 单次输入预算、提示词与转录行。
 *
 * 取数与门闩在 app 侧（必须经 `AgentReadableScopes`）；这里只定「读多少、
 * 用什么形状交给模型」，方便单测钉住预算与截断语义。
 */
object AgentUnreadDigestPolicy {

    /** 单次模型调用的输入预算；与既有本机模型 12k 单次预算一致。 */
    const val MAX_INPUT_CHARS: Int = 12_000

    /** 一次最多覆盖多少个会话，避免会话入口很多时逐会话读库过久。 */
    const val MAX_CHATS: Int = 20

    /** 单会话最多取多少条未读，避免一个 999+ 的群吃掉全部预算。 */
    const val MAX_MESSAGES_PER_CHAT: Int = 30

    /** 一次最多取多少条消息。 */
    const val MAX_TOTAL_MESSAGES: Int = 120

    /** 单条消息进入提示词前的截断长度。 */
    const val MAX_MESSAGE_CHARS: Int = 800

    fun perChatLimit(unreadCount: Int): Int =
        unreadCount.coerceIn(1, MAX_MESSAGES_PER_CHAT)

    fun transcriptLine(chatTitle: String, sender: String, text: String): String =
        "$chatTitle/$sender: $text"

    fun lineChars(chatTitle: String, sender: String, text: String): Int =
        transcriptLine(chatTitle, sender, text).length + 1

    fun instruction(truncated: Boolean): String = buildString {
        append(
            "下面是机主若干会话的未读消息，每行格式为「会话/发送者: 内容」。请用中文输出：\n" +
                "1. 两三句话的总览；\n" +
                "2. 「需要回复」：谁在等机主回复、需要回什么，没有就写「无」；\n" +
                "3. 「时间敏感」：带时间的约定、截止或提醒，没有就写「无」。\n" +
                "只依据给定内容，不要编造，不要声称你已在聊天里执行了任何操作。"
        )
        if (truncated) {
            append("\n注意：未读太多，本次只覆盖最近一部分；请在总览开头说明这一点。")
        }
    }
}
