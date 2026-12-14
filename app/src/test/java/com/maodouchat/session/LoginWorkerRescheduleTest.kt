package com.maodouchat.session

import android.content.Context
import com.maodouchat.security.SecretSurfaceWatchdogWorker
import com.maodouchat.sync.BacklogSyncWorker
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LoginWorkerRescheduleTest {

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `login reschedules both periodic workers`() {
        val context = mockk<Context>(relaxed = true)
        mockkObject(SecretSurfaceWatchdogWorker.Companion)
        mockkObject(BacklogSyncWorker.Companion)
        every { SecretSurfaceWatchdogWorker.schedule(context) } returns Unit
        every { BacklogSyncWorker.schedule(context) } returns Unit

        LoginWorkerReschedule.schedule(context)

        verify(exactly = 1) { SecretSurfaceWatchdogWorker.schedule(context) }
        verify(exactly = 1) { BacklogSyncWorker.schedule(context) }
    }

    @Test
    fun `login flow invokes worker reschedule`() {
        val source = File("src/main/java/com/maodouchat/ui/screen/login/LoginViewModel.kt").readText()

        assertTrue(
            "登录成功后必须重排周期 Worker，否则同进程重登后同步/看门狗全停",
            source.contains("LoginWorkerReschedule.schedule("),
        )
    }
}
