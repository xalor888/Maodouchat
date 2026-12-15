package com.maodouchat.security

import android.content.Context
import android.util.Log
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.maodouchat.MaodouchatApp
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.ChatDao
import com.maodouchat.data.local.dao.MessageSearchDao
import com.maodouchat.data.local.dao.SecretChatDao
import com.maodouchat.network.TokenManager
import com.maodouchat.util.SecretSimChangePrefs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * P1-PRIV-05：换卡（SIM 变更）路径必须擦除磁盘上的全部密聊明文媒体与搜索索引，
 * 而不是只清进程内 surface 标记。
 */
class SecretSurfaceWatchdogWorkerTest {

    private val app = mockk<MaodouchatApp>(relaxed = true)
    private val database = mockk<AppDatabase>()
    private val chatDao = mockk<ChatDao>()
    private val secretChatDao = mockk<SecretChatDao>()
    private val messageSearchDao = mockk<MessageSearchDao>()
    private val tokenManager = mockk<TokenManager>()
    private val controller = mockk<DefaultSecretConversationController>(relaxed = true)
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.v(any(), any()) } returns 0
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<Throwable>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0

        cacheDir = Files.createTempDirectory("watchdog-cache").toFile()
        every { app.cacheDir } returns cacheDir
        every { app.applicationContext } returns app
        every { app.getSystemService(Context.TELEPHONY_SERVICE) } returns null
        every { app.database } returns database
        every { app.secretConversationController } returns controller
        every { database.chatDao() } returns chatDao
        every { database.secretChatDao() } returns secretChatDao
        every { database.messageSearchDao() } returns messageSearchDao
        coEvery { chatDao.listSecretChatIds() } returns listOf("secret-a", "secret-b")
        coEvery { secretChatDao.listActivity() } returns emptyList()
        coEvery { messageSearchDao.deleteChatIndex(any()) } returns Unit
        coEvery { controller.purgeExpiredMessages(any()) } returns emptyList()

        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(app) } returns tokenManager
        every { tokenManager.getUserId() } returns "owner-1"

        mockkObject(SecretSimChangePrefs)
        every { SecretSimChangePrefs.isEnabled(app) } returns true
        every { SecretSimChangePrefs.lastSimId(app) } returns "sim-old"
        every { SecretSimChangePrefs.setLastSimId(app, any()) } just runs

        mockkObject(SecretSessionTtl)
        every { SecretSessionTtl.sweepExpired(app, any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        unmockkAll()
        cacheDir.deleteRecursively()
    }

    @Test
    fun `sim change wipes all secret chat media on disk and search indexes`() = runBlocking {
        val secretRoot = File(cacheDir, "maodouchat_media_secret")
        val mediaA = File(secretRoot, "secret-a/photo.bin").apply {
            parentFile?.mkdirs()
            writeText("plain-a")
        }
        val mediaB = File(secretRoot, "secret-b/voice.bin").apply {
            parentFile?.mkdirs()
            writeText("plain-b")
        }
        assertTrue("前置条件：换卡前磁盘上应存在密聊明文媒体", mediaA.exists() && mediaB.exists())

        val worker = SecretSurfaceWatchdogWorker(app, mockk<WorkerParameters>(relaxed = true))
        val result = worker.doWork()

        assertTrue("看门狗应正常完成", result is ListenableWorker.Result.Success)
        assertFalse("换卡后 secret-a 的磁盘密聊媒体必须被删除", mediaA.exists())
        assertFalse("换卡后 secret-b 的磁盘密聊媒体必须被删除", mediaB.exists())
        assertFalse("换卡后密聊媒体根目录必须被整体擦除", secretRoot.exists())
        coVerify(exactly = 1) { messageSearchDao.deleteChatIndex("secret-a") }
        coVerify(exactly = 1) { messageSearchDao.deleteChatIndex("secret-b") }

        val second = worker.doWork()
        assertTrue("重复执行换卡清理应幂等成功", second is ListenableWorker.Result.Success)
        assertFalse("重复执行后密聊媒体仍应不存在", mediaA.exists() || mediaB.exists() || secretRoot.exists())
        coVerify(exactly = 2) { messageSearchDao.deleteChatIndex("secret-a") }
        coVerify(exactly = 2) { messageSearchDao.deleteChatIndex("secret-b") }
    }
}
