package com.maodouchat.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.core.model.MessageType
import com.maodouchat.security.ChatLockSession
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 自动 OCR 的读锁门禁：密聊 / 未解锁 PIN 会话的图片不参与识别；
 * 密聊/PIN 事实取不到时整轮放弃（fail-closed），不能回落成「没锁」继续读。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ImageOcrScopeGateTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        ChatLockSession.clearAll()
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() {
        ChatLockSession.clearAll()
        database.close()
    }

    private fun image(id: String, chatId: String) = MessageEntity(
        id = id,
        chatId = chatId,
        senderId = "u1",
        content = "https://example.invalid/$id.jpg",
        type = MessageType.IMAGE.name,
    ).toDomain()

    @Test
    fun `lock facts unavailable aborts the whole run`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-open", participantIds = "u1,u2"))
        )
        // 造一个真实 DAO 异常：锁表查不到时，旧实现会回落到空集合继续扫。
        database.openHelper.writableDatabase.execSQL("DROP TABLE chat_locks")

        assertNull(ImageOcrScan.readableScope(database))
    }

    @Test
    fun `locked and secret images are not eligible`() = runTest {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(id = "c-open", participantIds = "u1,u2"),
                ChatEntity(id = "c-locked", participantIds = "u1,u3"),
                ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u4"),
            )
        )
        database.chatLockDao().upsert(ChatLockEntity(chatId = "c-locked", pinHash = "h", salt = "s"))

        val scope = assertNotNull(ImageOcrScan.readableScope(database))

        assertTrue(ImageOcrScan.eligible(image("m-open", "c-open"), scope))
        assertFalse(ImageOcrScan.eligible(image("m-locked", "c-locked"), scope))
        assertFalse(ImageOcrScan.eligible(image("m-secret", "c-secret"), scope))
    }

    @Test
    fun `already indexed images are skipped`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-open", participantIds = "u1,u2"))
        )
        val scope = assertNotNull(ImageOcrScan.readableScope(database))
        val indexed = image("m-open", "c-open").let {
            com.maodouchat.domain.messaging.ImageOcrPolicy.withOcrResult(it, "已识别")
        }

        assertFalse(ImageOcrScan.eligible(indexed, scope))
    }
}
