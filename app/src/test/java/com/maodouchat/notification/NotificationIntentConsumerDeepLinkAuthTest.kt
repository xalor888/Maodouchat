package com.maodouchat.notification

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.AppLinkAuthDecision
import com.maodouchat.core.model.AppLinkAuthGate
import com.maodouchat.core.model.AppLinkDestination
import com.maodouchat.domain.conversation.NotificationTarget
import com.maodouchat.domain.conversation.NotificationTargetReplayDecision
import com.maodouchat.domain.conversation.NotificationTargetReplayPolicy
import com.maodouchat.login.OidcCallbackBus
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P08 深链认证门闩：NotificationIntentConsumer 必须消费 AppLinkAuthGate 的结果。
 * - 未登录：RequireLogin → 入队 pending（owner 未知），登录后由 replay 策略回放，不直接丢弃；
 * - 已登录：Proceed → 正常导航目标（owner=当前用户）；
 * - requiresAuth=false（ExternalUrl）→ Proceed（免登录）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NotificationIntentConsumerDeepLinkAuthTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tokenManager = mockk<TokenManager>(relaxed = true)
    private val targets = mutableListOf<NotificationTarget?>()

    private val consumer = NotificationIntentConsumer(
        appContext = context,
        packageName = context.packageName,
        tokenManager = tokenManager,
        setTarget = { targets += it },
        applyCallLockScreenFlags = {},
    )

    @After
    fun tearDown() {
        OidcCallbackBus.clear(context)
        unmockkAll()
    }

    private fun viewIntent(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))

    @Test
    fun loggedOutChatDeepLinkIsPendingAndReplaysAfterLogin() {
        every { tokenManager.isLoggedIn() } returns false
        every { tokenManager.getUserId() } returns null
        val intent = viewIntent("maodouchat://chat/c1")

        consumer.consume(intent, callingPackage = "com.android.chrome", callingActivityPackage = null)

        val pending = targets.singleOrNull() as? NotificationTarget.Chat
        assertNotNull("未登录深链应入队 pending 目标", pending)
        assertEquals("c1", pending!!.id)
        assertEquals("", pending.ownerUserId)
        assertNull("消费后必须清掉 data，防重放", intent.data)

        assertEquals(
            NotificationTargetReplayDecision.ContinueWaiting,
            NotificationTargetReplayPolicy.evaluate(
                target = pending,
                isLoggedIn = false,
                currentRoute = "login",
                loginRoute = "login",
                liveSessionGeneration = pending.sessionGeneration,
                liveUserId = null,
            ),
        )
        assertEquals(
            "未登录深链 pending 登录后必须回放",
            NotificationTargetReplayDecision.Navigate,
            NotificationTargetReplayPolicy.evaluate(
                target = pending,
                isLoggedIn = true,
                currentRoute = "main",
                loginRoute = "login",
                liveSessionGeneration = pending.sessionGeneration,
                liveUserId = "u1",
            ),
        )
    }

    @Test
    fun loggedInChatDeepLinkProceedsWithCurrentOwner() {
        every { tokenManager.isLoggedIn() } returns true
        every { tokenManager.getUserId() } returns "u1"
        val intent = viewIntent("maodouchat://chat/c1")

        consumer.consume(intent, callingPackage = "com.android.chrome", callingActivityPackage = null)

        val target = targets.singleOrNull() as? NotificationTarget.Chat
        assertNotNull(target)
        assertEquals("u1", target!!.ownerUserId)
        assertEquals(
            NotificationTargetReplayDecision.Navigate,
            NotificationTargetReplayPolicy.evaluate(
                target = target,
                isLoggedIn = true,
                currentRoute = "main",
                loginRoute = "login",
                liveSessionGeneration = target.sessionGeneration,
                liveUserId = "u1",
            ),
        )
    }

    @Test
    fun authGateControlCases() {
        assertEquals(
            AppLinkAuthDecision.Proceed(AppLinkDestination.ChatDetail("c1")),
            AppLinkAuthGate.evaluate(AppLinkDestination.ChatDetail("c1"), isLoggedIn = true),
        )
        val external = AppLinkDestination.ExternalUrl("https://example.com/x")
        assertEquals(false, external.requiresAuth)
        assertEquals(
            AppLinkAuthDecision.Proceed(external),
            AppLinkAuthGate.evaluate(external, isLoggedIn = false),
        )
        assertEquals(
            AppLinkAuthDecision.RequireLogin(AppLinkDestination.ChatDetail("c1")),
            AppLinkAuthGate.evaluate(AppLinkDestination.ChatDetail("c1"), isLoggedIn = false),
        )
    }

    @Test
    fun oidcCallbackEmitsCodeWhenLoggedOutAndIgnoresWhenLoggedIn() {
        every { tokenManager.isLoggedIn() } returns false
        OidcCallbackBus.markStarted(context, ApiConfig.BASE_URL)
        val loggedOutIntent = viewIntent("maodouchat://oidc?oidc_code=abc_123")

        consumer.consume(loggedOutIntent, callingPackage = "com.android.chrome", callingActivityPackage = null)

        assertEquals("abc_123", OidcCallbackBus.pendingCode.value)
        assertEquals(emptyList<NotificationTarget?>(), targets)
        assertNull(loggedOutIntent.data)

        OidcCallbackBus.clear(context)
        every { tokenManager.isLoggedIn() } returns true
        val loggedInIntent = viewIntent("maodouchat://oidc?oidc_code=xyz_789")

        consumer.consume(loggedInIntent, callingPackage = "com.android.chrome", callingActivityPackage = null)

        assertNull(OidcCallbackBus.pendingCode.value)
        assertEquals(emptyList<NotificationTarget?>(), targets)
        assertNull(loggedInIntent.data)
    }

    @Test
    fun oidcCallbackRecoversPendingAttemptAfterProcessRestart() {
        every { tokenManager.isLoggedIn() } returns false
        OidcCallbackBus.markStarted(context, ApiConfig.BASE_URL)
        OidcCallbackBus.simulateProcessRestartForTest()

        val intent = viewIntent("maodouchat://oidc?oidc_code=restored_456")
        consumer.consume(intent, callingPackage = "com.android.chrome", callingActivityPackage = null)

        assertEquals("restored_456", OidcCallbackBus.pendingCode.value)
        assertEquals(emptyList<NotificationTarget?>(), targets)
        assertNull(intent.data)

        val prefs = context.getSharedPreferences(OidcCallbackBus.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals(false, prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertEquals(false, prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))
    }
}
