package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message

/**
 * 长按菜单「分享到系统」的准入判定（P1-UI-09）。
 *
 * 分享会把内容交给外部应用，因此不能只按消息类型判断：阅后即焚媒体一旦以明文
 * 文件或可读 URI 离开本应用，就等于绕过「看一次」限制，未打开与已打开都必须拦截；
 * 密聊则沿用既有的 SECRET_COPY_BLOCK 口径（由调用方传入 textCopyable）。
 */
object MessageSharePolicy {

    /** 阅后即焚媒体（图片/视频/GIF）不得经系统分享入口外泄，无论是否已打开。 */
    fun blocksViewOnceMedia(message: Message): Boolean {
        val meta = message.parsedMeta()
        return meta.viewOnce && ViewOncePolicy.supports(message.type)
    }

    /** 文本分享是否可用：类型可复制 + 非密聊门禁 + 非阅后即焚媒体。 */
    fun canShareText(textCopyable: Boolean, blocksViewOnceMedia: Boolean): Boolean =
        textCopyable && !blocksViewOnceMedia

    /** 媒体文件分享是否可用：存在文件 MIME + 非密聊 + 非阅后即焚媒体。 */
    fun canShareMedia(hasFileMime: Boolean, isSecretChat: Boolean, blocksViewOnceMedia: Boolean): Boolean =
        hasFileMime && !isSecretChat && !blocksViewOnceMedia
}
