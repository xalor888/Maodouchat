package com.maodouchat.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalStorageRebuildCoordinatorTest {

    private class FakeDatabase(var open: Boolean = true) {
        fun close() {
            open = false
        }
    }

    private class FakeRepository(val database: FakeDatabase)

    private class FakeRuntime {
        var started = false
        var syncNowCalls = 0

        fun start() {
            started = true
        }

        fun stop() {
            started = false
        }

        fun syncNow(): Boolean {
            if (!started) return false
            syncNowCalls++
            return true
        }
    }

    private class Holder {
        var runtime: FakeRuntime? = FakeRuntime().also { it.start() }
        var database: FakeDatabase? = FakeDatabase()
        var repository: FakeRepository? = FakeRepository(database!!)
    }

    @Test
    fun `rebuild runs stop close clear open start in explicit order`() {
        val holder = Holder()
        val calls = mutableListOf<String>()

        LocalStorageRebuildCoordinator(
            stopMessagingRuntime = {
                calls += "stop-runtime"
                holder.runtime?.stop()
            },
            stopSenderKeyRetry = { calls += "stop-sender-key" },
            cancelBackgroundWork = { calls += "cancel-work" },
            closeDatabase = {
                calls += "close-database"
                holder.database?.close()
            },
            clearReferences = {
                calls += "clear-references"
                holder.runtime = null
                holder.repository = null
                holder.database = null
            },
            openDatabase = {
                calls += "open-database"
                holder.database = FakeDatabase()
            },
            startRuntime = {
                calls += "start-runtime"
                holder.runtime = FakeRuntime().also { it.start() }
                holder.repository = FakeRepository(holder.database!!)
            },
        ).rebuild()

        assertEquals(
            listOf(
                "stop-runtime",
                "stop-sender-key",
                "cancel-work",
                "close-database",
                "clear-references",
                "open-database",
                "start-runtime",
            ),
            calls,
        )
    }

    @Test
    fun `rebuild replaces closed database and runtime syncNow no longer returns early`() {
        val holder = Holder()
        val oldDatabase = holder.database!!
        val oldRepository = holder.repository!!
        val oldRuntime = holder.runtime!!

        LocalStorageRebuildCoordinator(
            stopMessagingRuntime = { holder.runtime?.stop() },
            stopSenderKeyRetry = {},
            cancelBackgroundWork = {},
            closeDatabase = { holder.database?.close() },
            clearReferences = {
                holder.runtime = null
                holder.repository = null
                holder.database = null
            },
            openDatabase = { holder.database = FakeDatabase() },
            startRuntime = {
                holder.runtime = FakeRuntime().also { it.start() }
                holder.repository = FakeRepository(holder.database!!)
            },
        ).rebuild()

        assertFalse(oldDatabase.open, "旧库必须在 rebuild 中关闭")
        assertFalse(oldRuntime.started, "旧 runtime 必须停止")
        assertFalse(oldRepository.database.open, "旧仓库仍指向已关闭的旧库（证明为何必须清引用）")

        val rebuiltRuntime = holder.runtime
        val rebuiltRepository = holder.repository
        assertNotSame(oldDatabase, holder.database)
        assertTrue(holder.database!!.open)
        assertTrue(rebuiltRuntime!!.started)
        assertNotSame(oldRepository, rebuiltRepository)
        assertTrue(rebuiltRepository!!.database.open)
        assertTrue(rebuiltRuntime.syncNow(), "rebuild 后 syncNow 不得因 started=false 直接 return")
        assertEquals(1, rebuiltRuntime.syncNowCalls)
    }

    @Test
    fun `a failing stop step does not skip open and start`() {
        val holder = Holder()
        var opened = false
        var started = false

        LocalStorageRebuildCoordinator(
            stopMessagingRuntime = { error("stop failed") },
            stopSenderKeyRetry = {},
            cancelBackgroundWork = {},
            closeDatabase = { holder.database?.close() },
            clearReferences = {
                holder.repository = null
                holder.database = null
            },
            openDatabase = {
                opened = true
                holder.database = FakeDatabase()
            },
            startRuntime = {
                started = true
                holder.runtime = FakeRuntime().also { it.start() }
            },
        ).rebuild()

        assertTrue(opened)
        assertTrue(started)
        assertNull(holder.repository)
        assertTrue(holder.runtime!!.started)
    }
}
