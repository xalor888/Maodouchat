package com.maodouchat.ui.screen.chatdetail

/**
 * P0-02：密聊 UI 表面的统一门禁。
 *
 * `SECRET_EXTERNAL_LINK_BLOCK` / `SECRET_COPY_BLOCK` 是运行时开关；开关关闭时保留旧行为，
 * 打开时密聊内容不得离开 App（外部查看器、系统分享、剪贴板）。
 */
internal object SecretChatUiPrivacyPolicy {
    fun canOpenExternalContent(isSecretChat: Boolean, blockEnabled: Boolean): Boolean =
        !isSecretChat || !blockEnabled

    fun canCopyContent(isSecretChat: Boolean, copyBlockEnabled: Boolean): Boolean =
        !isSecretChat || !copyBlockEnabled
}
