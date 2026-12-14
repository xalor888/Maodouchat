package com.maodouchat.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.entity.AgentSessionEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentSessionDaoTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun row(
        owner: String,
        id: String,
        sortOrder: Int = 0,
        updatedAt: Long = 0L,
        titleOverride: String = ""
    ) = AgentSessionEntity(
        ownerUserId = owner,
        id = id,
        title = "title-$id",
        createdAt = 10L + sortOrder,
        messagesJson = "[]",
        sortOrder = sortOrder,
        updatedAt = updatedAt,
        titleOverride = titleOverride
    )

    @Test
    fun `sessions are scoped per owner and ordered by sortOrder`() {
        db.agentSessionDao().upsertAllBlocking(listOf(row("u1", "a", 1), row("u1", "b", 0), row("u2", "c", 0)))
        assertEquals(listOf("b", "a"), db.agentSessionDao().sessionsForOwnerBlocking("u1").map { it.id })
        assertEquals(listOf("c"), db.agentSessionDao().sessionsForOwnerBlocking("u2").map { it.id })
    }

    @Test
    fun `deleteSessionBlocking only removes the matching owner row`() {
        db.agentSessionDao().upsertAllBlocking(listOf(row("u1", "a"), row("u1", "b"), row("u2", "a")))
        assertEquals(1, db.agentSessionDao().deleteSessionBlocking("u1", "a"))
        assertEquals(listOf("b"), db.agentSessionDao().sessionsForOwnerBlocking("u1").map { it.id })
        assertEquals(listOf("a"), db.agentSessionDao().sessionsForOwnerBlocking("u2").map { it.id })
        assertEquals(0, db.agentSessionDao().deleteSessionBlocking("u1", "missing"))
    }

    @Test
    fun `updateTitleOverrideBlocking is owner scoped`() {
        db.agentSessionDao().upsertAllBlocking(listOf(row("u1", "a"), row("u2", "a")))
        assertEquals(1, db.agentSessionDao().updateTitleOverrideBlocking("u1", "a", "我的标题"))
        assertEquals("我的标题", db.agentSessionDao().sessionsForOwnerBlocking("u1").single().titleOverride)
        assertEquals("", db.agentSessionDao().sessionsForOwnerBlocking("u2").single().titleOverride)
        assertEquals(0, db.agentSessionDao().updateTitleOverrideBlocking("u1", "missing", "x"))
    }

    @Test
    fun `updatedAt survives round trip`() {
        db.agentSessionDao().upsertAllBlocking(listOf(row("u1", "a", updatedAt = 4242L)))
        assertEquals(4242L, db.agentSessionDao().sessionsForOwnerBlocking("u1").single().updatedAt)
    }
}
