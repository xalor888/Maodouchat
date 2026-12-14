package com.maodouchat.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.MaodouchatApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P0-09 真机回归：rebuildLocalStorage 后必须用新库重启 V2 runtime 与 sender-key 重试，
 * 应用级仓库也不再指向旧库。
 *
 * 该用例会关闭并重建真实本地库，默认不跑；用 instrumentation 参数显式开启：
 * `-e p009Rebuild true`（见 docs/evidence/p0-09-rebuild-runtime/green/README.md）。
 */
@RunWith(AndroidJUnit4::class)
class LocalStorageRebuildInstrumentedTest {

    @Test
    fun rebuildRestartsRuntimeOnFreshDatabase() {
        assumeTrue(
            "P0-09 destructive rebuild test is opt-in",
            InstrumentationRegistry.getArguments().getString("p009Rebuild") == "true",
        )
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as MaodouchatApp

        val oldRuntime = app.messagingV2Runtime.also { it.start() }
        val oldDatabase = app.database
        val oldNotificationCenter = app.notificationCenter
        val oldUsers = app.userRepository
        val oldChats = app.chatRepository
        assertTrue(oldRuntime.isStarted())
        app.ensureMessagingRuntimeStarted()

        app.rebuildLocalStorage()

        val rebuiltRuntime = app.messagingV2Runtime
        assertNotSame(oldRuntime, rebuiltRuntime)
        assertTrue("rebuild 后 V2 runtime 必须已 start", rebuiltRuntime.isStarted())
        assertNotSame(oldDatabase, app.database)
        assertTrue("rebuild 后必须打开新库", app.database.isOpen)
        assertNotSame(oldNotificationCenter, app.notificationCenter)
        assertNotSame(oldUsers, app.userRepository)
        assertNotSame(oldChats, app.chatRepository)

        runBlocking { rebuiltRuntime.syncNow() }
        runBlocking { app.chatRepository.getActiveChats().first() }
        app.notificationCenter.snapshot()
    }
}
