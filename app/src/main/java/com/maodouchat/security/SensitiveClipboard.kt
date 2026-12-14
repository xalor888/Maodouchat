package com.maodouchat.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/**
 * P1-SEC-03：全 app 剪贴板写入口。
 *
 * 敏感凭据（TOTP 密钥/otpauth URI/恢复码、Bot Bearer Token、安全码、群邀请码）
 * 在 Android 13+ 会被系统剪贴板预览浮层与输入法历史直接展示；复制时必须携带
 * [ClipDescription.EXTRA_IS_SENSITIVE]，让系统按敏感内容处理。
 *
 * 非敏感文本也必须经过 [copyNonSensitive] 并显式给出 [NonSensitiveReason]，
 * 禁止 UI 层再裸调 [ClipboardManager.setPrimaryClip]。
 */
object SensitiveClipboard {

    // 与 ClipDescription.EXTRA_IS_SENSITIVE 同值；用字面量避免 minSdk 26 上的 InlinedApi 警告。
    private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    /** 非敏感复制的原因；新增调用点必须在这里选一个最贴近的分类。 */
    enum class NonSensitiveReason {
        /** 用户主动复制的聊天/公告/星标/搜索结果正文（保留系统预览）。 */
        CHAT_MESSAGE,
        /** 消息 ID、会话 ID：仅用于定位，不包含正文。 */
        MESSAGE_ID,
        /** 会话名称。 */
        CHAT_NAME,
        /** 用户自己的账号 ID。 */
        ACCOUNT_ID,
        /** 公开资料页链接。 */
        PROFILE_LINK,
        /** 用户主动复制的动态/评论正文。 */
        POST_CONTENT,
        /** AI 回复正文。 */
        AI_MESSAGE,
        /** 通知中心文本。 */
        NOTIFICATION_TEXT,
    }

    fun copySensitive(context: Context, label: CharSequence, text: CharSequence) {
        copy(context = context, label = label, text = text, sensitive = true)
    }

    @Suppress("UNUSED_PARAMETER")
    fun copyNonSensitive(
        context: Context,
        label: CharSequence,
        text: CharSequence,
        reason: NonSensitiveReason,
    ) {
        copy(context = context, label = label, text = text, sensitive = false)
    }

    internal fun buildClip(
        label: CharSequence,
        text: CharSequence,
        sensitive: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): ClipData {
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
            }
        }
        return clip
    }

    private fun copy(context: Context, label: CharSequence, text: CharSequence, sensitive: Boolean) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(buildClip(label = label, text = text, sensitive = sensitive))
    }
}
