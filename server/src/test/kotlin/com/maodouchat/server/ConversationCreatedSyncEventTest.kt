package com.maodouchat.server

import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.GROUP_EVENT_SCOPE_USER_ID
import com.maodouchat.server.repository.UserEventKind
import com.maodouchat.server.repository.UserEventPayloadRef
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.getOrCreateDirect
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteAll
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Phase 4：**新建会话必须进统一事件流**（`payloadRef = created`）。
 *
 * 背景：`POST /api/chats` 此前完全不写 `user_events`，导致「A 新建与 B 的会话」时，
 * B 的 `/api/v2/sync` 流永远学不到这个会话（真实 HTTP 联调时实测发现）。
 * 现在私聊/密聊按参与者各写 1 条、群/频道写 1 条 `user_id="*"` 哨兵事件。
 */
class ConversationCreatedSyncEventTest : ServerAuthzMatrixSupport() {

    private val creationRepo = ConversationCreationRepository()

    private fun withDb() {
        io.ktor.server.testing.testApplication { application { moduleUnderTest() } }
        transaction { UserEvents.deleteAll() }
    }

    private fun createdEvents() = transaction {
        UserEvents.selectAll()
            .where { UserEvents.kind eq UserEventKind.CONVERSATION }
            .filter { it[UserEvents.payloadRef] == UserEventPayloadRef.CREATED }
            .map {
                Triple(
                    it[UserEvents.userId],
                    it[UserEvents.conversationId],
                    it[UserEvents.payloadRef],
                )
            }
    }

    @Test
    fun `creating a direct conversation writes one created event per participant`() = runBlocking {
        withDb()
        val created = creationRepo.create(participantIds = listOf("u1", "u2"), creatorId = "u1")

        val events = createdEvents()
        assertEquals(2, events.size, "私聊应有 2 条 created 事件，实际 $events")
        assertEquals(setOf("u1", "u2"), events.map { it.first }.toSet())
        assertTrue(events.all { it.second == created.id }, "事件必须指向新会话 ${created.id}，实际 $events")
        assertTrue(events.all { it.third == UserEventPayloadRef.CREATED })
    }

    @Test
    fun `creating a group writes a single sentinel created event`() = runBlocking {
        withDb()
        val created = creationRepo.create(
            participantIds = listOf("u1"),
            isGroup = true,
            groupName = "created-event-group",
            creatorId = "u1",
        )

        val events = createdEvents()
        assertEquals(1, events.size, "群聊应只写 1 条哨兵事件，实际 $events")
        assertEquals(GROUP_EVENT_SCOPE_USER_ID, events.single().first)
        assertEquals(created.id, events.single().second)
    }

    @Test
    fun `getOrCreateDirect writes created events only on first creation`() = runBlocking {
        withDb()
        val first = creationRepo.getOrCreateDirect("u3", "u4")
        val afterFirst = createdEvents()
        assertEquals(2, afterFirst.size, "首次创建应写 2 条 created 事件，实际 $afterFirst")
        assertTrue(afterFirst.all { it.second == first.id })

        val second = creationRepo.getOrCreateDirect("u3", "u4")
        assertEquals(first.id, second.id, "重复调用应复用同一会话")
        assertEquals(2, createdEvents().size, "重复调用不得重复写 created 事件")
    }
}
