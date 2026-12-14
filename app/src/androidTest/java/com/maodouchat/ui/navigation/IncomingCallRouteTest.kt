package com.maodouchat.ui.navigation

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallState
import com.maodouchat.domain.calls.CallUiState
import com.maodouchat.domain.calls.IncomingCallCoordinator
import com.maodouchat.domain.calls.PendingIncomingCall
import com.maodouchat.navigation.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P0-12 回归：来电页接听后不得因 pending 被消费而 pop 销毁 CallViewModel。
 * 同时覆盖来电页的返回键：响铃中按返回 = 拒接并退回上一页。
 */
@RunWith(AndroidJUnit4::class)
class IncomingCallRouteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var navController: NavHostController

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Before
    fun grantCallPermissions() {
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.RECORD_AUDIO,
            )
        }
    }

    @After
    fun clearPending() {
        IncomingCallCoordinator.clear()
    }

    @Test
    fun acceptingIncomingCallKeepsRouteOnScreen() {
        val fake = FakeController()
        IncomingCallCoordinator.setPending(pendingCall())
        launchRoute(fake)

        compose.onNodeWithContentDescription(str(R.string.call_accept)).performClick()
        compose.waitForIdle()

        assertEquals("接听必须真的触发 CallViewModel.answerCall", 1, fake.answerCount)
        assertEquals("接听后 callState 必须进入 CONNECTED", CallState.CONNECTED, fake.uiState.value.callState)
        assertNull("接听后 pending 必须被消费", IncomingCallCoordinator.peekPending())
        assertEquals(
            "接听成功后不得 pop 来电路由（pop 会销毁 ViewModel 并挂断通话）",
            Routes.INCOMING_CALL,
            navController.currentDestination?.route,
        )
        assertEquals("接听后不得自动挂断", 0, fake.hangUpCount)
        compose.onNodeWithContentDescription(str(R.string.call_hang_up)).assertIsDisplayed()
    }

    @Test
    fun failedAcceptReturnsHomeAfterCallReturnsIdle() {
        val fake = FakeController(answeredState = CallState.IDLE)
        IncomingCallCoordinator.setPending(pendingCall())
        launchRoute(fake)

        compose.onNodeWithContentDescription(str(R.string.call_accept)).performClick()
        compose.waitForIdle()

        assertEquals("接听仍然必须调用 answerCall", 1, fake.answerCount)
        assertEquals(CallState.IDLE, fake.uiState.value.callState)
        assertNull(IncomingCallCoordinator.peekPending())
        assertEquals(
            "接听失败回 IDLE 且 pending 已消费后，应回到上一页",
            HOME,
            navController.currentDestination?.route,
        )
    }

    @Test
    fun backWhileRingingRejectsCallAndReturns() {
        val fake = FakeController()
        IncomingCallCoordinator.setPending(pendingCall())
        launchRoute(fake)

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertEquals("响铃中按返回应拒接", 1, fake.rejectCount)
        assertNull(IncomingCallCoordinator.peekPending())
        assertEquals(HOME, navController.currentDestination?.route)
    }

    private fun launchRoute(fake: FakeController) {
        compose.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = HOME) {
                composable(HOME) { Text(HOME) }
                composable(Routes.INCOMING_CALL) { entry ->
                    IncomingCallRoute(
                        navController = navController,
                        entryId = entry.id,
                        controller = fake,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { navController.navigate(Routes.INCOMING_CALL) }
        compose.waitForIdle()
    }

    private fun str(id: Int): String = instrumentation.targetContext.getString(id)

    private fun pendingCall() = PendingIncomingCall(
        contactId = "u1",
        contactName = "Bob",
        callType = CallType.AUDIO,
        offerSdp = "v=0\r\n",
        callId = "call-p0-12",
    )

    private class FakeController(
        private val answeredState: CallState = CallState.CONNECTED,
    ) : IncomingCallRouteController {
        private val state = MutableStateFlow(
            CallUiState(
                contactId = "u1",
                contactName = "Bob",
                callType = CallType.AUDIO,
                callState = CallState.RINGING,
                isIncoming = true,
            )
        )
        override val uiState: StateFlow<CallUiState> = state

        var answerCount = 0
            private set
        var rejectCount = 0
            private set
        var hangUpCount = 0
            private set

        override fun prepareIncomingCall(
            contactId: String,
            contactName: String,
            contactAvatar: String?,
            callType: CallType,
            offerSdp: String,
            callId: String,
            groupId: String,
            groupMemberIds: List<String>,
        ) = Unit

        override fun answerCall(contactId: String, contactName: String, callType: CallType, offerSdp: String) {
            answerCount++
            // 对齐 CallViewModel.answerCall：接听后进入 CONNECTED（或接听失败回 IDLE）。
            state.value = state.value.copy(callState = answeredState)
        }

        override fun rejectIncomingCall() {
            rejectCount++
        }

        override fun hangUp() {
            hangUpCount++
        }
    }

    private companion object {
        const val HOME = "home"
    }
}
