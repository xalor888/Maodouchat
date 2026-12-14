package com.maodouchat

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.repository.ChatRepository
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.data.repository.UserRepository
import com.maodouchat.network.TokenManager
import kotlinx.coroutines.CoroutineScope

/**
 * P0-09：应用级仓库缓存必须能随 [MaodouchatApp.rebuildLocalStorage] 整体丢弃。
 *
 * 缓存实例只保存「构造时用哪份 DB」的选择器，不保存 AppDatabase/DAO 本身；
 * 清空后下一次访问会用重建后的新库重新创建。
 */
internal class AppRepositoryCache(
    private val app: MaodouchatApp,
    private val databaseProvider: () -> AppDatabase,
    private val persistScope: CoroutineScope,
) {
    @Volatile private var notificationCenterCache: NotificationCenterRepository? = null
    @Volatile private var userCache: UserRepository? = null
    @Volatile private var chatCache: ChatRepository? = null

    val notificationCenter: NotificationCenterRepository
        get() = notificationCenterCache ?: synchronized(this) {
            notificationCenterCache ?: NotificationCenterRepository(
                context = app,
                tokenManagerProvider = { TokenManager.getInstance(app) },
                databaseProvider = databaseProvider,
                persistScope = persistScope,
            ).also { notificationCenterCache = it }
        }

    val user: UserRepository
        get() = userCache ?: synchronized(this) {
            userCache ?: UserRepository(databaseProvider().userDao()).also { userCache = it }
        }

    val chat: ChatRepository
        get() = chatCache ?: synchronized(this) {
            chatCache ?: ChatRepository(databaseProvider().chatDao(), databaseProvider().userDao())
                .also { chatCache = it }
        }

    fun clear() {
        synchronized(this) {
            notificationCenterCache = null
            userCache = null
            chatCache = null
        }
    }
}
