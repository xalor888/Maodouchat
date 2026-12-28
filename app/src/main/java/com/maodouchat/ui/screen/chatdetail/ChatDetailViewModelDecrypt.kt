package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType

/**
 * 解密状态判定的 ViewModel 转发。抽到独立文件以给 [ChatDetailViewModel] 热点行数腾位。
 *
 * 判定本身在 [com.maodouchat.core.crypto.ChatDetailDecryptStatus]（纯 JVM 可测）；
 * 这里只保留同名转发，调用点不变。
 */
internal fun ChatDetailViewModel.isSyncDecryptFailurePlaceholder(message: Message): Boolean =
    decryptStatus.isSyncFailurePlaceholder(message)

internal fun ChatDetailViewModel.canAdvancePastSyncDecryptFailure(message: Message): Boolean =
    decryptStatus.canAdvancePastSyncFailure(message)

internal fun ChatDetailViewModel.mediaDecryptFailedTextForType(type: MessageType): String =
    decryptStatus.failedTextFor(type)

internal fun ChatDetailViewModel.mediaDecryptFailedText(message: Message): String =
    mediaDecryptFailedTextForType(message.type)

internal val ChatDetailViewModel.decryptStatus
    get() = deps.decryptStatus
