package com.maodouchat.ai.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「@我 / 问题 / 约定」勾掉状态必须跨进程存活：杀进程后重进仍应显示已处理。
 * 只持久化已带 chatId 与正文摘要的 key，不落消息明文；按 userId 分区。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouInboxHandledPersistenceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tokenManager = mockk<TokenManager>(relaxed = true)

    @Before
    fun setUp() {
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
        every { tokenManager.getUserId() } returns "u1"
        clearStore()
        MaodouInboxExtract.clearHandled()
    }

    @After
    fun tearDown() {
        MaodouInboxExtract.clearHandled()
        clearStore()
        unmockkAll()
    }

    private fun clearStore() {
        context.getSharedPreferences("ai_inbox_handled", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `handled keys survive a simulated process restart`() {
        MaodouInboxExtract.toggleHandled(context, "mention|c1|在吗|")
        MaodouInboxExtract.toggleHandled(context, "question|c2|能帮我看看吗|明天下午3点")

        // 进程重建：内存状态全丢，只剩磁盘。
        MaodouInboxExtract.clearHandled()
        assertTrue(MaodouInboxExtract.handled.value.isEmpty())

        MaodouInboxExtract.restoreHandled(context)

        assertEquals(
            setOf("mention|c1|在吗|", "question|c2|能帮我看看吗|明天下午3点"),
            MaodouInboxExtract.handled.value,
        )
    }

    @Test
    fun `unchecking removes the key from disk too`() {
        MaodouInboxExtract.toggleHandled(context, "mention|c1|在吗|")
        MaodouInboxExtract.toggleHandled(context, "mention|c1|在吗|")

        MaodouInboxExtract.clearHandled()
        MaodouInboxExtract.restoreHandled(context)

        assertTrue(MaodouInboxExtract.handled.value.isEmpty())
    }

    @Test
    fun `handled keys are isolated per account`() {
        MaodouInboxExtract.toggleHandled(context, "mention|c1|u1 的消息|")

        every { tokenManager.getUserId() } returns "u2"
        MaodouInboxExtract.clearHandled()
        MaodouInboxExtract.restoreHandled(context)

        assertTrue("换账号后不得看到上一账号的勾选", MaodouInboxExtract.handled.value.isEmpty())
    }

    @Test
    fun `handled store keeps at most 500 keys`() {
        repeat(520) { index -> MaodouInboxExtract.toggleHandled(context, "mention|c1|消息$index|") }

        MaodouInboxExtract.clearHandled()
        MaodouInboxExtract.restoreHandled(context)

        assertEquals(500, MaodouInboxExtract.handled.value.size)
        assertTrue("保留最近的 key", "mention|c1|消息519|" in MaodouInboxExtract.handled.value)
    }

    @Test
    fun `logout clears the account keys from disk and memory`() {
        MaodouInboxExtract.toggleHandled(context, "mention|c1|在吗|")

        // 登出清理走 SecureSessionManager 叫到的 store 入口；内存由下次 open() 重新加载刷新。
        MaodouInboxHandledStore.clearForUser(context, "u1")
        MaodouInboxExtract.clearHandled()
        assertTrue(MaodouInboxExtract.handled.value.isEmpty())

        MaodouInboxExtract.restoreHandled(context)
        assertTrue("登出后磁盘上也不得残留该账号的勾选", MaodouInboxExtract.handled.value.isEmpty())
    }
}
