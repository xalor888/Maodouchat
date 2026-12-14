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
        // P1-UI-07：登录页在 isLoggedIn=true 后立即销毁，后置步骤归应用级协调器执行；
        // 这里同时锁住「LoginViewModel 接协调器」与「协调器内重排 Worker」两段。
        val loginSource = File("src/main/java/com/maodouchat/ui/screen/login/LoginViewModel.kt").readText()
        assertTrue(
            "登录成功后置初始化必须交给应用级协调器（不能挂在登录页 viewModelScope 上）",
            loginSource.contains("loginPostAuthInitializer(getApplication()).start()"),
        )
        val initializerSource = File("src/main/java/com/maodouchat/login/LoginPostAuthInitializer.kt").readText()

        assertTrue(
            "登录成功后必须重排周期 Worker，否则同进程重登后同步/看门狗全停",
            initializerSource.contains("LoginWorkerReschedule.schedule("),
        )
    }
}
