package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.DeviceTarget
import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.messaging.v2.OutboundEnvelope
import com.maodouchat.server.messaging.v2.SendMessageV2Command
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserSyncRepositoryTest {

    private lateinit var repo: UserSyncRepository
    private var nowMs = 1_000L

    @BeforeTest
    fun setUp() {
        Database.connect(
            "jdbc:h2:mem:user_sync_repo_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        nowMs = 1_000L
        repo = UserSyncRepository(clock = { nowMs })
    }

    @Test
    fun `recordEvent and eventsSince return ascending pts and track currentPts`() = runBlocking {
        assertEquals(0L, repo.currentPts("u1"))
        val p1 = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "m1", nowMs = 100L)
        val p2 = repo.recordEvent("u1", UserEventKind.PRESENCE, null, "online", nowMs = 200L)
        val p3 = repo.recordEvent("u1", UserEventKind.CONVERSATION, "c1", "renamed", nowMs = 300L)

        assertTrue(p1 < p2 && p2 < p3)
        assertEquals(p3, repo.currentPts("u1"))

        val page = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10)
        assertFalse(page.hasMore)
        assertEquals(p3, page.nextPts)
        assertEquals(listOf(p1, p2, p3), page.events.map { it.pts })
        assertEquals(listOf("MESSAGE", "PRESENCE", "CONVERSATION"), page.events.map { it.kind })
        assertEquals(listOf("m1", "online", "renamed"), page.events.map { it.payloadRef })

        val incremental = repo.eventsSince("u1", deviceId = 1, sincePts = p1, limit = 10)
        assertFalse(incremental.hasMore)
        assertEquals(p3, incremental.nextPts)
        assertEquals(listOf(p2, p3), incremental.events.map { it.pts })
    }

    @Test
    fun `advanceSyncPoint is strictly monotonic`() = runBlocking {
        assertEquals(0L, repo.syncPoint("u1", deviceId = 1))
        assertEquals(5L, repo.advanceSyncPoint("u1", deviceId = 1, pts = 5L, nowMs = 100L))
        assertEquals(5L, repo.syncPoint("u1", deviceId = 1))

        // 更小或相等的 pts 不得回退
        assertEquals(5L, repo.advanceSyncPoint("u1", deviceId = 1, pts = 3L, nowMs = 200L))
        assertEquals(5L, repo.advanceSyncPoint("u1", deviceId = 1, pts = 5L, nowMs = 250L))
        assertEquals(5L, repo.syncPoint("u1", deviceId = 1))

        // 更大值正常推进；另一台设备独立维护游标
        assertEquals(9L, repo.advanceSyncPoint("u1", deviceId = 1, pts = 9L, nowMs = 300L))
        assertEquals(0L, repo.syncPoint("u1", deviceId = 2))
        assertEquals(4L, repo.advanceSyncPoint("u1", deviceId = 2, pts = 4L, nowMs = 310L))
        assertEquals(9L, repo.syncPoint("u1", deviceId = 1))
        assertEquals(4L, repo.syncPoint("u1", deviceId = 2))
    }

    @Test
    fun `eventsSince paginates cleanly with limit and hasMore without skipping events`() = runBlocking {
        val pts = (1..5).map { idx ->
            repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "m$idx", nowMs = idx * 100L)
        }

        val page1 = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 2)
        assertTrue(page1.hasMore)
        assertEquals(pts.take(2), page1.events.map { it.pts })
        assertEquals(pts[1], page1.nextPts)

        val page2 = repo.eventsSince("u1", deviceId = 1, sincePts = page1.nextPts, limit = 2)
        assertTrue(page2.hasMore)
        assertEquals(pts.subList(2, 4), page2.events.map { it.pts })
        assertEquals(pts[3], page2.nextPts)

        val page3 = repo.eventsSince("u1", deviceId = 1, sincePts = page2.nextPts, limit = 2)
        assertFalse(page3.hasMore)
        assertEquals(listOf(pts[4]), page3.events.map { it.pts })
        assertEquals(pts[4], page3.nextPts)

        val empty = repo.eventsSince("u1", deviceId = 1, sincePts = page3.nextPts, limit = 2)
        assertFalse(empty.hasMore)
        assertEquals(emptyList(), empty.events)
        assertEquals(pts[4], empty.nextPts)
    }

    @Test
    fun `events are isolated across users and group events follow membership`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedUserWithDevice("u3", deviceId = 1)
        seedChat(chatId = "g1", isGroup = true, memberIds = listOf("u1", "u2"))
        val pU1Direct = repo.recordEvent("u1", UserEventKind.MESSAGE, "d1", "m_direct_u1")
        val pU2Direct = repo.recordEvent("u2", UserEventKind.MESSAGE, "d2", "m_direct_u2")
        val pGroup = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "g1", "m_group_1")

        val u1Page = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(listOf(pU1Direct, pGroup), u1Page.events.map { it.pts })
        assertEquals(pGroup, repo.currentPts("u1"))

        val u2Page = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(listOf(pU2Direct, pGroup), u2Page.events.map { it.pts })
        assertEquals(pGroup, repo.currentPts("u2"))

        // 非成员 u3 既看不到 u1/u2 的私聊事件，也看不到群 g1 的共享事件
        val u3Page = repo.eventsSince("u3", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(emptyList(), u3Page.events)
        assertEquals(0L, u3Page.nextPts)
        assertEquals(0L, repo.currentPts("u3"))

        // conversationFilter 过滤且不越权、不跳过其他会话的未拉取事件
        val filteredU1 = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "d1")
        assertEquals(listOf(pU1Direct), filteredU1.events.map { it.pts })
        assertEquals(pU1Direct, filteredU1.nextPts)

        val outsiderFiltered = repo.eventsSince("u3", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "g1")
        assertEquals(emptyList(), outsiderFiltered.events)
        assertEquals(0L, outsiderFiltered.nextPts)
    }

    @Test
    fun `messaging v2 send writes O(1) events in transaction and skips duplicates on replay`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedUserWithDevice("u3", deviceId = 1)
        seedChat(chatId = "dm_12", isGroup = false, memberIds = listOf("u1", "u2"))
        seedChat(chatId = "grp_123", isGroup = true, memberIds = listOf("u1", "u2", "u3"))

        val v2 = MessagingV2Repository(clock = { nowMs })
        val directCmd = SendMessageV2Command(
            id = "m_dm_1",
            conversationId = "dm_12",
            senderUserId = "u1",
            senderDeviceId = 1,
            kind = "DATA",
            clientTimestamp = 100L,
            groupRevision = null,
            envelopes = listOf(
                OutboundEnvelope(DeviceTarget("u2", 1), "SIGNAL", "ct-peer"),
            ),
        )
        v2.send(directCmd)
        // 幂等重放不得重复写 user_events
        val replay = v2.send(directCmd)
        assertTrue(replay.idempotentReplay)

        val afterDmRows = transaction { UserEvents.selectAll().toList() }
        assertEquals(2, afterDmRows.size, "私聊消息只应写 2 条（收发双方各 1 条），重放不重复写")

        val groupCmd = SendMessageV2Command(
            id = "m_grp_1",
            conversationId = "grp_123",
            senderUserId = "u1",
            senderDeviceId = 1,
            kind = "DATA",
            clientTimestamp = 200L,
            groupRevision = 1L,
            envelopes = listOf(
                OutboundEnvelope(DeviceTarget("u2", 1), "SENDER_KEY", "ct-g-2"),
                OutboundEnvelope(DeviceTarget("u3", 1), "SENDER_KEY", "ct-g-3"),
            ),
        )
        v2.send(groupCmd)

        val allRows = transaction { UserEvents.selectAll().toList() }
        assertEquals(3, allRows.size, "3 人群消息应只额外写 1 条共享 GROUP_MESSAGE 事件（O(1)）")

        val u1Events = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10).events
        val u2Events = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10).events
        val u3Events = repo.eventsSince("u3", deviceId = 1, sincePts = 0L, limit = 10).events
        assertEquals(listOf("m_dm_1", "m_grp_1"), u1Events.map { it.payloadRef })
        assertEquals(listOf("m_dm_1", "m_grp_1"), u2Events.map { it.payloadRef })
        assertEquals(listOf("m_grp_1"), u3Events.map { it.payloadRef })
        assertEquals(UserEventKind.GROUP_MESSAGE, u3Events.single().kind)
    }

    @Test
    fun `group sentinel CONVERSATION events are visible to members only and respect conversationFilter`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedUserWithDevice("u3", deviceId = 1)
        seedChat(chatId = "g1", isGroup = true, memberIds = listOf("u1", "u2"))

        val pConv = repo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.CONVERSATION,
            conversationId = "g1",
            payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
            nowMs = 500L,
        )
        val pOtherKindSentinel = repo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.MESSAGE,
            conversationId = "g1",
            payloadRef = "should_not_leak",
            nowMs = 510L,
        )

        val u1Events = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10).events
        assertEquals(listOf(pConv), u1Events.map { it.pts })
        assertEquals(UserEventKind.CONVERSATION, u1Events.single().kind)
        assertEquals(UserEventPayloadRef.MEMBERSHIP_CHANGED, u1Events.single().payloadRef)
        assertEquals("g1", u1Events.single().conversationId)

        val u2Filtered = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "g1")
        assertEquals(listOf(pConv), u2Filtered.events.map { it.pts })
        assertEquals(pConv, u2Filtered.nextPts)

        // 非成员 u3 不可见群哨兵 CONVERSATION 事件（含带 conversationFilter 的查询）
        val u3Page = repo.eventsSince("u3", deviceId = 1, sincePts = 0L, limit = 10)
        assertTrue(u3Page.events.isEmpty())
        assertEquals(0L, u3Page.nextPts)
        assertEquals(0L, repo.currentPts("u3"))

        val u3Filtered = repo.eventsSince("u3", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "g1")
        assertTrue(u3Filtered.events.isEmpty())
        assertEquals(0L, u3Filtered.nextPts)

        // 其他非群哨兵白名单 kind（如 MESSAGE）不得经 "*" 泄露给群成员
        assertFalse(u1Events.any { it.pts == pOtherKindSentinel })
    }

    @Test
    fun `PRESENCE events are isolated per user and excluded by conversationFilter`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedChat(chatId = "g1", isGroup = true, memberIds = listOf("u1", "u2"))

        val pPresence = repo.recordEvent(
            userId = "u1",
            kind = UserEventKind.PRESENCE,
            conversationId = null,
            payloadRef = UserEventPayloadRef.PRESENCE,
            nowMs = 1_000L,
        )
        val u1Events = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10).events
        assertEquals(listOf(pPresence), u1Events.map { it.pts })
        assertNull(u1Events.single().conversationId)
        assertEquals(UserEventPayloadRef.PRESENCE, u1Events.single().payloadRef)

        // 其他用户不可见 u1 的 PRESENCE 事件
        val u2Events = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10).events
        assertTrue(u2Events.isEmpty())

        // 按会话过滤时排除 conversationId == null 的 PRESENCE 事件
        val u1Filtered = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "g1").events
        assertTrue(u1Filtered.isEmpty())
    }

    @Test
    fun `setOnline writes throttled PRESENCE events only on state flip beyond min interval`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        val userRepo = UserRepository()

        // 首次 false -> true 翻转：写入第 1 条 PRESENCE 事件
        userRepo.setOnline("u1", online = true, nowMs = 10_000L)
        // 1 秒后快速抖动 true -> false：未满 30s，应被节流
        userRepo.setOnline("u1", online = false, nowMs = 11_000L)
        // 10 秒后再次 false -> true：仍未满 30s，应被节流
        userRepo.setOnline("u1", online = true, nowMs = 20_000L)
        // 60 秒后同态 true -> true 心跳：未发生翻转，应被抑制
        userRepo.setOnline("u1", online = true, nowMs = 70_000L)

        val afterThrottle = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10).events
        assertEquals(1, afterThrottle.size, "短时间反复翻转与同态心跳只应产生 1 条 PRESENCE 事件")
        assertEquals(UserEventKind.PRESENCE, afterThrottle.single().kind)
        assertNull(afterThrottle.single().conversationId)
        assertEquals(UserEventPayloadRef.PRESENCE, afterThrottle.single().payloadRef)
        assertEquals(10_000L, afterThrottle.single().createdAt)

        // 满 30s 后真实翻转 true -> false：写入第 2 条 PRESENCE 事件
        userRepo.setOnline("u1", online = false, nowMs = 10_000L + PRESENCE_EVENT_MIN_INTERVAL_MS)
        val afterWindow = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10).events
        assertEquals(2, afterWindow.size)
        assertEquals(10_000L + PRESENCE_EVENT_MIN_INTERVAL_MS, afterWindow.last().createdAt)

        // 其他用户不可见 u1 的在线事件
        assertTrue(repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10).events.isEmpty())
    }

    @Test
    fun `purgeEventsOlderThan deletes only events strictly older than cutoff and is idempotent`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedChat("g1", isGroup = true, memberIds = listOf("u1"))
        val cutoff = 10_000L

        val oldDirect = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "m-old", nowMs = cutoff - 500L)
        val oldSentinel = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "g1", "gm-old", nowMs = cutoff - 1L)
        val atCutoff = repo.recordEvent("u1", UserEventKind.PRESENCE, null, UserEventPayloadRef.PRESENCE, nowMs = cutoff)
        val freshDirect = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "m-new", nowMs = cutoff + 1L)
        val freshSentinel = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.CONVERSATION, "g1", UserEventPayloadRef.METADATA_CHANGED, nowMs = cutoff + 5_000L)

        // 记录一个停留在已清理区间的旧水位，验证清理后拉取会安全跳过已删事件
        repo.advanceSyncPoint("u1", deviceId = 1, pts = oldDirect, nowMs = cutoff - 400L)

        val firstDeleted = repo.purgeEventsOlderThan(cutoff)
        assertEquals(2, firstDeleted)

        // 重复执行幂等
        assertEquals(0, repo.purgeEventsOlderThan(cutoff))

        val remainingIds = transaction {
            UserEvents.selectAll().map { it[UserEvents.id] }.sorted()
        }
        assertEquals(listOf(atCutoff, freshDirect, freshSentinel), remainingIds)

        val synced = repo.eventsSince("u1", deviceId = 1, sincePts = oldDirect, limit = 10)
        assertEquals(listOf(atCutoff, freshDirect, freshSentinel), synced.events.map { it.pts })
        assertFalse(synced.events.any { it.pts == oldSentinel })
        assertEquals(freshSentinel, synced.nextPts)
    }

    @Test
    fun `purgeEventsOlderThan deletes across multiple batches and rejects invalid batch size`() = runBlocking {
        val cutoff = 50_000L
        // 7 条过期事件（跨 3 批：3 + 3 + 1），另有 2 条保留事件
        repeat(7) { idx ->
            repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "old-$idx", nowMs = 1_000L + idx)
        }
        val kept1 = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "new-1", nowMs = cutoff)
        val kept2 = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "new-2", nowMs = cutoff + 100L)

        assertFailsWith<IllegalArgumentException> {
            repo.purgeEventsOlderThan(cutoff, batchSize = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            repo.purgeEventsOlderThan(cutoff, batchSize = UserSyncRepository.MAX_PURGE_BATCH_SIZE + 1)
        }

        val deleted = repo.purgeEventsOlderThan(cutoff, batchSize = 3)
        assertEquals(7, deleted)
        val remainingIds = transaction {
            UserEvents.selectAll().map { it[UserEvents.id] }.sorted()
        }
        assertEquals(listOf(kept1, kept2), remainingIds)
        assertEquals(0, repo.purgeEventsOlderThan(cutoff, batchSize = 3))

        // 恰好为 batchSize 整数倍时也能正常收敛（6 条过期，每批 3 条）
        repeat(6) { idx ->
            repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "exact-$idx", nowMs = 2_000L + idx)
        }
        assertEquals(6, repo.purgeEventsOlderThan(cutoff, batchSize = 3))
        assertEquals(0, repo.purgeEventsOlderThan(cutoff, batchSize = 3))
        val afterExact = transaction {
            UserEvents.selectAll().map { it[UserEvents.id] }.sorted()
        }
        assertEquals(listOf(kept1, kept2), afterExact)
    }

    private fun seedUserWithDevice(userId: String, deviceId: Int) {
        transaction {
            Users.insert {
                it[id] = userId
                it[name] = userId
                it[username] = userId
                it[email] = "$userId@example.com"
                it[passwordHash] = "hash"
            }
            SignalDevices.insert {
                it[SignalDevices.userId] = userId
                it[SignalDevices.deviceId] = deviceId
                it[deviceName] = "$userId-$deviceId"
                it[status] = "CONFIRMED"
                it[confirmedAt] = 1L
                it[confirmedByDeviceId] = deviceId
                it[createdAt] = 1L
                it[lastSeenAt] = 1L
            }
            listOf("identity_key", "registration_id", "signed_pre_key", "signed_pre_key_signature")
                .forEach { keyType ->
                    SignalKeys.insert {
                        it[id] = "$userId-$deviceId-$keyType"
                        it[SignalKeys.userId] = userId
                        it[SignalKeys.deviceId] = deviceId
                        it[SignalKeys.keyType] = keyType
                        it[keyData] = "x"
                        it[createdAt] = 1L
                    }
                }
        }
    }

    @Test
    fun `group sentinel events before member joinedAt are hidden while own join and direct events stay visible`() = runBlocking {
        seedUserWithDevice("old_member", deviceId = 1)
        seedUserWithDevice("new_member", deviceId = 1)
        seedChat(chatId = "g1", isGroup = true, memberIds = listOf("old_member"), joinedAtMs = 1_000L)

        // new_member 入群前的本人专属事件（私聊/在线状态/个人会话设置）不得受入群时间限制
        val pDirectMsg = repo.recordEvent("new_member", UserEventKind.MESSAGE, "dm1", "m_dm_early", nowMs = 500L)
        val pDirectPresence = repo.recordEvent("new_member", UserEventKind.PRESENCE, null, UserEventPayloadRef.PRESENCE, nowMs = 600L)
        val pDirectConv = repo.recordEvent("new_member", UserEventKind.CONVERSATION, "dm1", UserEventPayloadRef.METADATA_CHANGED, nowMs = 700L)

        // new_member 入群前（< 3_000L）的群哨兵事件
        val pPreMsg = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "g1", "gm_before", nowMs = 2_000L)
        val pPreMeta = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.CONVERSATION, "g1", UserEventPayloadRef.METADATA_CHANGED, nowMs = 2_500L)
        val pPreMembership = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.CONVERSATION, "g1", UserEventPayloadRef.MEMBERSHIP_CHANGED, nowMs = 2_999L)

        // new_member 于 3_000L 入群，且同事务产生 created_at == joined_at 的入群事件
        addParticipant(chatId = "g1", userId = "new_member", joinedAtMs = 3_000L)
        val pOwnJoin = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.CONVERSATION, "g1", UserEventPayloadRef.MEMBERSHIP_CHANGED, nowMs = 3_000L)
        val pPostMsg = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "g1", "gm_after", nowMs = 4_000L)

        // 老成员可见全部 5 条群事件
        val oldPage = repo.eventsSince("old_member", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(listOf(pPreMsg, pPreMeta, pPreMembership, pOwnJoin, pPostMsg), oldPage.events.map { it.pts })
        assertEquals(pPostMsg, oldPage.nextPts)
        assertEquals(pPostMsg, repo.currentPts("old_member"))

        // 新成员可见本人入群前直连事件 + 自己的入群事件（== 边界）+ 入群后群事件，看不到入群前 3 条群哨兵事件
        val newPage = repo.eventsSince("new_member", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(
            listOf(pDirectMsg, pDirectPresence, pDirectConv, pOwnJoin, pPostMsg),
            newPage.events.map { it.pts },
        )
        assertFalse(newPage.events.any { it.pts in setOf(pPreMsg, pPreMeta, pPreMembership) })
        assertEquals(pPostMsg, newPage.nextPts)
        assertEquals(pPostMsg, repo.currentPts("new_member"))

        // 带 conversationFilter 查询群会话时同样只返回入群边界及之后的群事件
        val newFiltered = repo.eventsSince("new_member", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "g1")
        assertEquals(listOf(pOwnJoin, pPostMsg), newFiltered.events.map { it.pts })
        assertEquals(pPostMsg, newFiltered.nextPts)
    }

    @Test
    fun `currentPts and nextPts stay consistent with joinedAt visibility across multiple groups`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedChat(chatId = "g1", isGroup = true, memberIds = listOf("u1"), joinedAtMs = 1_000L)
        seedChat(chatId = "g2", isGroup = true, memberIds = listOf("u1"), joinedAtMs = 1_000L)
        // u2 在 g1 入群较晚（5_000L），在 g2 入群较早（1_000L）
        addParticipant(chatId = "g1", userId = "u2", joinedAtMs = 5_000L)
        addParticipant(chatId = "g2", userId = "u2", joinedAtMs = 1_000L)

        // 只有一条不可见的 g1 历史事件时，u2 的 currentPts 与 nextPts 必须仍为 0
        val pG1Early = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "g1", "g1_before", nowMs = 2_000L)
        assertEquals(0L, repo.currentPts("u2"))
        val emptyForU2 = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10)
        assertTrue(emptyForU2.events.isEmpty())
        assertEquals(0L, emptyForU2.nextPts)

        // 写入 g2 的事件（t=2_000L >= u2 在 g2 的 joinedAt=1_000L），u2 可见
        val pG2Visible = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "g2", "g2_visible", nowMs = 2_000L)
        // 再写入一条 pts 更大但时间仍早于 u2 在 g1 的 joinedAt 的事件
        val pG1StillEarly = repo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.CONVERSATION, "g1", UserEventPayloadRef.METADATA_CHANGED, nowMs = 4_999L)
        assertTrue(pG2Visible < pG1StillEarly)

        // u1 可见全部 3 条，最大 pts 为 pG1StillEarly
        assertEquals(pG1StillEarly, repo.currentPts("u1"))
        val u1Page = repo.eventsSince("u1", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(listOf(pG1Early, pG2Visible, pG1StillEarly), u1Page.events.map { it.pts })
        assertEquals(pG1StillEarly, u1Page.nextPts)

        // u2 仅可见 pG2Visible，且 currentPts / nextPts 不得跳到不可见的 pG1StillEarly
        assertEquals(pG2Visible, repo.currentPts("u2"))
        val u2Page = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10)
        assertEquals(listOf(pG2Visible), u2Page.events.map { it.pts })
        assertEquals(pG2Visible, u2Page.nextPts)

        // 带 conversationFilter=g1 查 u2 同样返回空且 nextPts 不越界
        val u2G1Filtered = repo.eventsSince("u2", deviceId = 1, sincePts = 0L, limit = 10, conversationFilter = "g1")
        assertTrue(u2G1Filtered.events.isEmpty())
        assertEquals(0L, u2G1Filtered.nextPts)
    }

    @Test
    fun `recordEvents batches distinct non-blank recipients and skips empty input`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedUserWithDevice("u3", deviceId = 1)

        assertEquals(0, repo.recordEvents(listOf("", "   "), UserEventKind.CHANNEL_COMMENT, "ch1", "cmt-0"))
        val written = repo.recordEvents(
            userIds = listOf("u1", " ", "u2", "u1", "", "u2"),
            kind = UserEventKind.CHANNEL_COMMENT,
            conversationId = "ch1",
            payloadRef = "cmt-1",
            nowMs = 2_000L,
        )
        assertEquals(2, written)

        val totalRows = transaction { UserEvents.selectAll().toList() }
        assertEquals(2, totalRows.size)
        assertEquals(listOf("cmt-1"), repo.eventsSince("u1", deviceId = 1, sincePts = 0L).events.map { it.payloadRef })
        assertEquals(listOf("cmt-1"), repo.eventsSince("u2", deviceId = 1, sincePts = 0L).events.map { it.payloadRef })
        assertTrue(repo.eventsSince("u3", deviceId = 1, sincePts = 0L).events.isEmpty())
    }

    @Test
    fun `eventsSince returns max visible pts on empty tail beyond cursor`() = runBlocking {
        val p1 = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "m1", nowMs = 100L)
        val p2 = repo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "m2", nowMs = 200L)
        assertTrue(p1 < p2)

        val nonEmptyTail = repo.eventsSince("u1", deviceId = 1, sincePts = p1, limit = 10)
        assertFalse(nonEmptyTail.hasMore)
        assertEquals(listOf(p2), nonEmptyTail.events.map { it.pts })
        assertEquals(p2, nonEmptyTail.nextPts)

        val emptyBeyondCursor = repo.eventsSince("u1", deviceId = 1, sincePts = p2 + 500L, limit = 10)
        assertFalse(emptyBeyondCursor.hasMore)
        assertTrue(emptyBeyondCursor.events.isEmpty())
        assertEquals(p2, emptyBeyondCursor.nextPts)
    }

    @Test
    fun `findIdsByUsernames batches normalization and skips deleted or unknown users`() = runBlocking {
        seedUserWithDevice("u1", deviceId = 1)
        seedUserWithDevice("u2", deviceId = 1)
        seedUserWithDevice("u3", deviceId = 1)
        transaction {
            Users.insert {
                it[id] = "u_deleted"
                it[name] = "deleted"
                it[username] = "ghost_user"
                it[email] = "ghost@example.com"
                it[passwordHash] = "hash"
                it[deletedAt] = 999L
            }
        }
        val userRepo = UserRepository()
        assertEquals(emptyMap(), userRepo.findIdsByUsernames(listOf("", "  ")))

        val resolved = userRepo.findIdsByUsernames(listOf("@U1", " u2 ", "u1", "ghost_user", "missing"))
        assertEquals(mapOf("u1" to "u1", "u2" to "u2"), resolved)
    }

    private fun seedChat(
        chatId: String,
        isGroup: Boolean,
        memberIds: List<String>,
        joinedAtMs: Long = 0L,
    ) {
        transaction {
            Chats.insert {
                it[id] = chatId
                it[Chats.isGroup] = isGroup
                it[memberRevision] = 1L
                it[chatType] = if (isGroup) "GROUP" else "DIRECT"
            }
            memberIds.forEach { memberId ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[userId] = memberId
                    it[role] = "MEMBER"
                    it[joinedAt] = joinedAtMs
                }
            }
        }
    }

    private fun addParticipant(chatId: String, userId: String, joinedAtMs: Long) {
        transaction {
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = userId
                it[role] = "MEMBER"
                it[joinedAt] = joinedAtMs
            }
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
