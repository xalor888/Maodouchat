package com.maodouchat.security

import android.content.Context
import android.util.Log
import com.maodouchat.domain.conversation.SecretChatSurfacePolicy
import com.maodouchat.MaodouchatApp
import com.maodouchat.util.MediaCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

// 进程级密聊 surface id 集合：纯记账已迁入 :domain:conversation 的
// SecretChatSurfacePolicy，这里只留带 Context 的磁盘/索引清除。
object SecretChatSession {

    fun markSurfaceActive(chatId: String) =
        SecretChatSurfacePolicy.markSurfaceActive(chatId)

    fun markSurfaceInactive(chatId: String, context: Context? = null) {
        if (chatId.isBlank()) return
        SecretChatSurfacePolicy.clearSurfaceMarker(chatId)
        if (context != null) MediaCache.deleteSecretChatMedia(context, chatId)
    }

    fun clearAllSurfaces(context: Context? = null) {
        if (context != null) {
            // 换卡/登出必须按库里的全部 SECRET 会话擦，而不是只擦当前活跃 surface：
            // 进程被杀后 activeSurfaceChatIds 为空，旧实现会把磁盘明文媒体与搜索索引留在原账号。
            MediaCache.deleteAllSecretChatMedia(context)
            val app = context.applicationContext as? MaodouchatApp
            if (app != null) {
                runCatching {
                    runBlocking(Dispatchers.IO) {
                        val secretChatIds = app.database.chatDao().listSecretChatIds()
                        secretChatIds.forEach { chatId ->
                            app.database.messageSearchDao().deleteChatIndex(chatId)
                        }
                    }
                }.onFailure { Log.w(TAG, "Failed to clear secret chat search indexes", it) }
            }
        }
        SecretChatSurfacePolicy.clearSurfaceMarkers()
    }

    fun clearSurfaceMarkers() = SecretChatSurfacePolicy.clearSurfaceMarkers()

    fun clearSurfaceMarker(chatId: String) =
        SecretChatSurfacePolicy.clearSurfaceMarker(chatId)

    fun clearSurfaceMarkersExcept(keepChatId: String?) =
        SecretChatSurfacePolicy.clearSurfaceMarkersExcept(keepChatId)

    fun hasActiveSecretSurface(): Boolean =
        SecretChatSurfacePolicy.hasActiveSecretSurface()

    fun activeSecretSurfaceChatIds(): Set<String> =
        SecretChatSurfacePolicy.activeSecretSurfaceChatIds()

    private const val TAG = "SecretChatSession"
}
