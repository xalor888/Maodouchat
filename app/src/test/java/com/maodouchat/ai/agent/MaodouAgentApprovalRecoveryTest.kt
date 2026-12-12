package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AgentPendingApprovalEntity
import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.data.local.entity.encodeAgentMessages
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentServiceMessagePolicy
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.PendingAgentApproval
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 审批卡的跨进程残留：进程被杀后 `MaodouAgentService` 的内存态归零，
 * 落库行必须在重建时读回；恢复行没有原一次性凭证，只能拒绝。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentApprovalRecoveryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var dbFile: File
    private lateinit var database: AppDatabase

    private val owner = "u1"
    private val sessionId = "s-approval"

    @Before
    fun setUp() {
        dbFile = File(context.cacheDir, "approval-recovery.db").also { if (it.exists()) it.delete() }
        database = open()
        MaodouAgentApprovalPersistence.databaseProvider = { database }
        MaodouAgentApprovalPersistence.ownerProvider = { owner }
        MaodouAgentApprovalPersistence.clock = { NOW }
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
    }

    @After
    fun tearDown() {
        MaodouAgentApprovalPersistence.databaseProvider = MaodouAgentApprovalPersistence.defaultDatabaseProvider
        MaodouAgentApprovalPersistence.ownerProvider = MaodouAgentApprovalPersistence.defaultOwnerProvider
        MaodouAgentApprovalPersistence.clock = { System.currentTimeMillis() }
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        database.close()
        dbFile.delete()
    }

    private fun open(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()

    private fun seedSession() {
        database.agentSessionDao().upsertAllBlocking(
            listOf(
                AgentSessionEntity(
                    ownerUserId = owner,
                    id = sessionId,
                    title = "审批恢复",
                    createdAt = 1L,
                    messagesJson = encodeAgentMessages(emptyList()),
                    sortOrder = 0,
                )
            )
        )
    }

    private fun pending(callId: String = "call-1", expiresAt: Long = NOW + 60_000L) =
        AgentPendingApprovalEntity(
            id = callId,
            ownerUserId = owner,
            sessionId = sessionId,
            toolName = "send_text_message",
            argsJson = """{"chatId":"c-1","text":"晚上见"}""",
            createdAt = NOW - 1_000L,
            expiresAt = expiresAt,
        )

    private fun simulateProcessRecreate() {
        database.close()
        database = open()
        MaodouAgentApprovalPersistence.databaseProvider = { database }
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
    }

    @Test
    fun pendingApprovalSurvivesProcessRecreateAndCanBeRejected() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())

        simulateProcessRecreate()
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        val restored = MaodouAgentService.pendingApproval.value
        assertNotNull("重建后必须重新展示待审批卡", restored)
        assertEquals("call-1", restored!!.call.id)
        assertTrue("恢复行必须标记为来自磁盘", restored.restoredFromDisk)
        assertEquals(BallState.PENDING_APPROVAL, MaodouAgentService.ballState.value)

        MaodouAgentService.rejectPending(context)

        assertNull(MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
        val receipt = MaodouAgentService.messages.last()
        assertEquals("tool", receipt.role)
        assertEquals("call-1", receipt.toolCallId)
    }

    @Test
    fun restoredApprovalRejectionWritesToolReceiptAndRejectedAudit() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())

        simulateProcessRecreate()
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        val restored = MaodouAgentService.pendingApproval.value
        assertTrue("恢复行必须来自磁盘", restored!!.restoredFromDisk)
        MaodouAgentService.rejectPending(context)

        val receipt = MaodouAgentService.messages.single { it.role == "tool" }
        assertEquals("call-1", receipt.toolCallId)
        assertEquals("send_text_message", receipt.toolName)
        assertEquals(
            AgentServiceMessagePolicy.rejectTool("send_text_message"),
            receipt.content,
        )

        val rejected = database.agentToolAuditDao().listRecent(owner, 10)
            .single { it.reason == MaodouAgentApprovalPersistence.REASON_REJECTED }
        assertEquals("send_text_message", rejected.toolName)
        assertEquals("call-1", rejected.chatId)
        assertEquals(sessionId, rejected.sessionId)
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
    }

    @Test
    fun staleRedeliveryOfSettledRestoredApprovalAddsNoSecondReceipt() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())

        simulateProcessRecreate()
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)
        MaodouAgentService.rejectPending(context)

        // 另一处恢复入口把同一张已结算的卡又交付了一次：回执只能有一条。
        MaodouAgentService.pendingApproval.value =
            MaodouAgentService.pendingApproval.value ?: PendingAgentApproval(
                call = AgentToolCall(
                    id = "call-1",
                    name = "send_text_message",
                    argumentsJson = """{"chatId":"c-1","text":"晚上见"}""",
                ),
                preview = "发送",
                restoredFromDisk = true,
            )
        MaodouAgentService.rejectPending(context)

        assertEquals(
            1,
            MaodouAgentService.messages.count { it.role == "tool" && it.toolCallId == "call-1" },
        )
        assertEquals(
            1,
            database.agentToolAuditDao().listRecent(owner, 10)
                .count { it.reason == MaodouAgentApprovalPersistence.REASON_REJECTED },
        )
    }

    @Test
    fun restoredApprovalCannotBeApproved() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())

        simulateProcessRecreate()
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        MaodouAgentService.approvePending(context)

        assertNotNull("恢复行被拒绝批准后仍留在屏幕上，直到用户拒绝/过期", MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.PENDING_APPROVAL, MaodouAgentService.ballState.value)
        assertNotNull(MaodouAgentService.errorMessage.value)
        assertEquals(
            AgentServiceMessagePolicy.APPROVAL_RESTORED_APPROVE_BLOCKED,
            MaodouAgentService.errorMessage.value,
        )
        assertNotNull("原审批行必须保留到用户显式拒绝/过期", database.agentPendingApprovalDao().byId(owner, "call-1"))
    }

    @Test
    fun expiredApprovalIsNotRestoredAndIsAudited() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending(expiresAt = NOW - 1L))
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        assertNull(MaodouAgentService.pendingApproval.value)
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
        val expired = database.agentToolAuditDao().listRecent(owner, 10)
            .single { it.reason == MaodouAgentApprovalPersistence.REASON_EXPIRED }
        assertEquals("send_text_message", expired.toolName)
        assertEquals(sessionId, expired.sessionId)
        assertTrue(
            "过期清理只写审计，不能凭空造一条工具回执",
            MaodouAgentService.messages.none { it.role == "tool" },
        )
        assertTrue("刚过期的审批必须给出一次提示", MaodouAgentService.expiredApprovalNotice.value)

        MaodouAgentService.dismissExpiredApprovalNotice()
        MaodouAgentService.switchSession(context, sessionId)
        assertFalse(
            "同一行只能提示一次：再次打开会话不应重复弹",
            MaodouAgentService.expiredApprovalNotice.value,
        )
        assertEquals(
            1,
            database.agentToolAuditDao().listRecent(owner, 10)
                .count { it.reason == MaodouAgentApprovalPersistence.REASON_EXPIRED },
        )
    }

    @Test
    fun approvalExpiredLongerThanNoticeWindowIsCleanedWithoutNotice() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(
            pending(expiresAt = NOW - MaodouAgentApprovalPersistence.NOTICE_WINDOW_MS - 1L)
        )
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        assertFalse("超过 24 小时才清理的过期行不应再提示", MaodouAgentService.expiredApprovalNotice.value)
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
        assertEquals(
            1,
            database.agentToolAuditDao().listRecent(owner, 10)
                .count { it.reason == MaodouAgentApprovalPersistence.REASON_EXPIRED },
        )
    }

    @Test
    fun concurrentApprovalsOnlySettleOnce() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        MaodouAgentService.rejectPending(context)
        MaodouAgentService.rejectPending(context)

        assertEquals(1, MaodouAgentService.messages.count { it.role == "tool" })
        assertEquals(
            1,
            database.agentToolAuditDao().listRecent(owner, 10)
                .count { it.reason == MaodouAgentApprovalPersistence.REASON_REJECTED },
        )
    }

    @Test
    fun corruptArgsRowIsDroppedWithoutCrash() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(
            pending(callId = "call-bad").copy(argsJson = "{not-json")
        )
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "审批恢复",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        MaodouAgentService.switchSession(context, sessionId)

        assertNull(MaodouAgentService.pendingApproval.value)
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-bad"))
    }

    @Test
    fun sessionDeletionCascadesPendingApprovalRows() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())

        assertTrue(LocalAiSessionStorage.purgeSessionRows(database, owner, sessionId))
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
    }

    @Test
    fun clearForUserRemovesOnlyThatAccountsRows() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())
        database.agentPendingApprovalDao().insert(
            pending(callId = "call-2").copy(ownerUserId = "u2")
        )

        assertEquals(1, MaodouAgentApprovalPersistence.clearForUser(context, owner))
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
        assertNotNull(database.agentPendingApprovalDao().byId("u2", "call-2"))
    }

    @Test
    fun accountCleanupClearsInboxAndApprovalState() = runBlocking {
        seedSession()
        database.agentPendingApprovalDao().insert(pending())
        MaodouAgentService.pendingApproval.value = PendingAgentApproval(
            call = AgentToolCall(
                id = "call-1",
                name = "send_text_message",
                argumentsJson = "{}",
            ),
            preview = "发送",
        )
        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL

        MaodouAgentAccountCleanup.clearForUser(context, owner)

        assertNull("登出后内存卡片必须消失", MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertNull(database.agentPendingApprovalDao().byId(owner, "call-1"))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
