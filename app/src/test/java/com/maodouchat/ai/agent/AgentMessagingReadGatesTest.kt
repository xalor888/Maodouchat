package com.maodouchat.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.domain.messaging.AgentReadGatePolicy
import com.maodouchat.domain.messaging.AgentSecretGatePolicy
import com.maodouchat.domain.messaging.ConversationPrivacyCapabilities
import com.maodouchat.domain.messaging.SecretConversationController
import com.maodouchat.security.ChatLockSession
import com.maodouchat.security.DefaultSecretConversationController
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 读工具门闩的接线测试：用真实 DAO + 真实控制器（未初始化时走数据库兜底），
 * 证明密聊/未解锁 PIN 会话在工具层就被拒绝，而不是只靠 UI 打码。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentMessagingReadGatesTest {

    private lateinit var database: AppDatabase
    private lateinit var controller: DefaultSecretConversationController
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun setUp() {
        ChatLockSession.clearAll()
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        controller = DefaultSecretConversationController(
            ApplicationProvider.getApplicationContext(),
            database,
            scope,
            Dispatchers.Unconfined,
        )
    }

    @After
    fun tearDown() {
        ChatLockSession.clearAll()
        database.close()
    }

    @Test
    fun `secret chat is denied`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u2"))
        )
        assertEquals(
            AgentReadGatePolicy.secretChatError(),
            AgentMessagingReadGates.requireReadableChat(database, controller, "c-secret"),
        )
    }

    @Test
    fun `locked chat is denied until unlocked`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c-locked", participantIds = "u1,u2")))
        database.chatLockDao().upsert(ChatLockEntity(chatId = "c-locked", pinHash = "h", salt = "s"))

        assertEquals(
            AgentSecretGatePolicy.PIN_DENIED,
            AgentMessagingReadGates.requireReadableChat(database, controller, "c-locked"),
        )

        ChatLockSession.markUnlocked("c-locked")
        assertNull(AgentMessagingReadGates.requireReadableChat(database, controller, "c-locked"))
    }

    @Test
    fun `stale controller cache cannot expose a secret chat`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u2"))
        )
        // 控制器缓存没跟上（初始化失败/观察者滞后）时，门闩仍以数据库为准。
        val stale = object : SecretConversationController {
            override fun capabilities(conversationId: String) =
                ConversationPrivacyCapabilities(isSecretChat = false, isLocked = false)

            override suspend fun armOnRead(conversationId: String) = Unit
            override suspend fun destroy(conversationId: String) = Unit
        }
        assertEquals(
            AgentReadGatePolicy.secretChatError(),
            AgentMessagingReadGates.requireReadableChat(database, stale, "c-secret"),
        )
    }

    @Test
    fun `ordinary chat is readable`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c-1", participantIds = "u1,u2")))
        assertNull(AgentMessagingReadGates.requireReadableChat(database, controller, "c-1"))
    }

    @Test
    fun `blank chat id is rejected`() = runTest {
        assertEquals(
            AgentReadGatePolicy.blankChatIdError(),
            AgentMessagingReadGates.requireReadableChat(database, controller, "  "),
        )
    }
}
