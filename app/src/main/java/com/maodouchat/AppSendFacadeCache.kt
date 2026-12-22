package com.maodouchat

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.RoomSendIdempotencyStore
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.data.repository.MessageSearchRepository
import com.maodouchat.domain.messaging.DefaultConversationCommandFacade
import com.maodouchat.domain.messaging.QuickReplyUseCase
import com.maodouchat.messaging.v2.MessagingV2MessageGateway
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.quickreply.DefaultQuickReplyUseCase
import com.maodouchat.security.DefaultSecretConversationController
import com.maodouchat.util.TextWatermarkPreferences
import com.maodouchat.watermark.TextWatermarkPolicyFactory

/**
 * App 作用域发送门面缓存。主聊天、Agent、快捷回复共用同一实例，
 * 幂等台账持久化在 Room；删库重建时由 [clear] 整体丢弃旧库引用。
 */
internal class AppSendFacadeCache(
    private val app: MaodouchatApp,
    private val databaseProvider: () -> AppDatabase,
    private val outboxProvider: () -> MessagingV2Outbox,
    private val secretConversationController: () -> DefaultSecretConversationController,
    private val currentUserId: () -> String,
) {
    @Volatile private var facade: DefaultConversationCommandFacade? = null
    @Volatile private var quickReply: QuickReplyUseCase? = null
    @Volatile private var searchIndexer: MessageSearchRepository? = null
    @Volatile private var facadeWatermarkEnabled: Boolean = false
    @Volatile private var facadeWatermarkOwner: String = ""
    @Volatile private var facadeWatermarkVersion: Int = -1

    private val indexer: MessageSearchRepository
        get() = searchIndexer ?: synchronized(this) {
            searchIndexer ?: MessageSearchRepository(databaseProvider()).also { searchIndexer = it }
        }

    val conversationCommandFacade: DefaultConversationCommandFacade
        get() {
            val watermarkEnabled = TextWatermarkPreferences.isEnabled(app)
            val watermarkVersion = TextWatermarkPreferences.version
            val owner = currentUserId()
            val existing = facade
            if (existing != null &&
                facadeWatermarkEnabled == watermarkEnabled &&
                facadeWatermarkVersion == watermarkVersion &&
                facadeWatermarkOwner == owner
            ) {
                return existing
            }
            return synchronized(this) {
                val enabledNow = TextWatermarkPreferences.isEnabled(app)
                val versionNow = TextWatermarkPreferences.version
                val ownerNow = currentUserId()
                val cached = facade
                if (cached != null &&
                    facadeWatermarkEnabled == enabledNow &&
                    facadeWatermarkVersion == versionNow &&
                    facadeWatermarkOwner == ownerNow
                ) {
                    return@synchronized cached
                }
                val database = databaseProvider()
                DefaultConversationCommandFacade(
                    gateway = MessagingV2MessageGateway(
                        database = database,
                        messageStore = LocalMessageStore(database.messageDao(), database),
                        outbox = outboxProvider(),
                        indexMessage = { message -> indexer.indexMessage(message) },
                        watermarkPolicy = TextWatermarkPolicyFactory.create(app),
                    ),
                    resolveChat = { chatId -> database.chatDao().getChatById(chatId)?.toDomain() },
                    getMessage = { messageId -> database.messageDao().getMessageById(messageId)?.toDomain() },
                    ownerUserId = currentUserId,
                    idempotencyStore = RoomSendIdempotencyStore(database.sendIdempotencyDao()),
                ).also {
                    facade = it
                    facadeWatermarkEnabled = enabledNow
                    facadeWatermarkVersion = versionNow
                    facadeWatermarkOwner = ownerNow
                    quickReply = null
                }
            }
        }

    val quickReplyUseCase: QuickReplyUseCase
        get() = quickReply ?: synchronized(this) {
            quickReply ?: DefaultQuickReplyUseCase(
                context = app,
                commandFacade = conversationCommandFacade,
                secretConversationController = secretConversationController(),
                tokenManager = com.maodouchat.network.TokenManager.getInstance(app),
            ).also { quickReply = it }
        }

    fun clear() {
        synchronized(this) {
            facade = null
            facadeWatermarkEnabled = false
            facadeWatermarkOwner = ""
            facadeWatermarkVersion = -1
            quickReply = null
            searchIndexer = null
        }
    }
}
