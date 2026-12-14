package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.domain.messaging.ConversationMessageStagingGateway
import com.maodouchat.domain.messaging.DecodedContentPayload
import com.maodouchat.domain.messaging.DefaultConversationCommandFacade
import com.maodouchat.domain.messaging.MessagingV2MessageGatewayOutcome
import com.maodouchat.core.model.Message
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.network.TokenManager
import com.maodouchat.security.DefaultSecretConversationController
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentMessagingSendFacadeTest {

    private lateinit var database: AppDatabase
    private lateinit var ports: AgentToolPorts
    private val gateway = RecordingGateway()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        ports = AgentToolPorts(
            database = database,
            messagingV2Outbox = MessagingV2Outbox(
                database = database,
                dao = database.messagingV2Dao(),
                ownerUserId = { "u1" },
                deviceId = { 1 },
                wakeTransport = {},
                clock = { 0L },
            ),
            secretConversationController = DefaultSecretConversationController(
                context = context,
                database = database,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
            notificationCenter = NotificationCenterRepository(
                context = context,
                tokenManagerProvider = { TokenManager.getInstance(context) },
                databaseProvider = { database },
                persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
            userId = "u1",
            token = "token",
            getString = { "" },
            commandFacade = DefaultConversationCommandFacade(
                gateway = gateway,
                resolveChat = { id -> database.chatDao().getChatById(id)?.toDomain() },
                ownerUserId = { "u1" },
            ),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `agent send uses shared facade and same idempotency key sends once`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID, participantIds = "u1,u2")))
        val args = mapOf(
            "chatId" to CHAT_ID,
            "text" to "hello from agent",
            "idempotencyKey" to "agent-key-1",
        )

        val first = AgentToolHost.execute(ports, "send_text_message", args)
        val second = AgentToolHost.execute(ports, "send_text_message", args)

        assertTrue(first.startsWith("Queued "))
        assertEquals(first, second)
        assertEquals(1, gateway.messages.size)
    }

    private class RecordingGateway : ConversationMessageStagingGateway {
        val messages = mutableListOf<Message>()

        override suspend fun stage(
            message: Message,
            payload: DecodedContentPayload,
            groupRevision: Long?,
        ): MessagingV2MessageGatewayOutcome {
            messages += message
            return MessagingV2MessageGatewayOutcome.Staged(message)
        }

        override suspend fun retry(
            message: Message,
            payload: DecodedContentPayload,
            groupRevision: Long?,
        ): MessagingV2MessageGatewayOutcome = stage(message, payload, groupRevision)
    }

    private companion object {
        const val CHAT_ID = "c-agent"
    }
}
