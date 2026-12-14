package com.maodouchat.security

import android.content.Context
import com.maodouchat.widget.ConversationWidgetData
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionPurgeTeardownTest {

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `encrypted database sequence stops runtime and workers before destroy`() {
        val events = mutableListOf<String>()

        SessionPurgeSequence(
            stopRuntime = { events += "stopRuntime" },
            cancelWorkers = { events += "cancelWorkers" },
            destroyDatabase = { events += "destroyDatabase" },
            refreshWidgets = { events += "refreshWidgets" },
        ).execute()

        assertEquals(
            listOf("stopRuntime", "cancelWorkers", "destroyDatabase", "refreshWidgets"),
            events,
        )
    }

    @Test
    fun `purge source stops runtime and workers before destroying database`() {
        val source = File("src/main/java/com/maodouchat/security/SecureSessionManager.kt").readText()
        val stopAt = source.indexOf("SessionPurgeTeardown.stopRuntime(")
        val cancelAt = source.indexOf("SessionPurgeTeardown.cancelWorkers(")
        val destroyAt = source.indexOf("AppDatabase.destroyDatabase(")

        assertTrue("登出必须先停止 runtime", stopAt >= 0)
        assertTrue("登出必须先取消后台 Worker", cancelAt >= 0)
        assertTrue("stopRuntime 必须早于 destroyDatabase", stopAt < destroyAt)
        assertTrue("cancelWorkers 必须早于 destroyDatabase", cancelAt < destroyAt)
        assertTrue(
            "登出不得无条件把 appInForeground 置 false",
            !source.contains("appInForeground = false"),
        )
    }

    @Test
    fun `purge source refreshes widget on logout`() {
        val source = File("src/main/java/com/maodouchat/security/SecureSessionManager.kt").readText()

        assertTrue(
            "登出必须刷新桌面小组件",
            source.contains("SessionPurgeTeardown.refreshWidgets("),
        )
    }

    @Test
    fun `refreshWidgets delegates to conversation widget refreshAll`() {
        val context = mockk<Context>(relaxed = true)
        mockkObject(ConversationWidgetData)
        every { ConversationWidgetData.refreshAll(context) } returns Unit

        SessionPurgeTeardown.refreshWidgets(context)

        verify(exactly = 1) { ConversationWidgetData.refreshAll(context) }
    }
}
