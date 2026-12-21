package com.maodouchat.domain.conversation

// 评论输入上限与服务端 MAX_COMMENT_CONTENT_LENGTH 对齐，避免提交后才收到 400。
object ExploreCommentInputPolicy {
    const val MAX_COMMENT_LENGTH = 800

    enum class Rejection {
        BLANK,
        TOO_LONG,
    }

    data class Submission(
        val text: String,
        val rejection: Rejection?,
    )

    fun evaluate(raw: String): Submission {
        val text = raw.trim()
        val rejection = when {
            text.isBlank() -> Rejection.BLANK
            text.length > MAX_COMMENT_LENGTH -> Rejection.TOO_LONG
            else -> null
        }
        return Submission(text = text, rejection = rejection)
    }

    fun limit(text: String): String =
        if (text.length <= MAX_COMMENT_LENGTH) text else text.take(MAX_COMMENT_LENGTH)
}
