package com.maodouchat.login

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginPostAuthInitializerTest {

    private val dispatcher = StandardTestDispatcher()

    private fun initializer(
        scope: CoroutineScope,
        steps: List<LoginPostAuthInitializer.Step>,
        warnings: MutableList<String> = mutableListOf(),
    ) = LoginPostAuthInitializer(
        steps = steps,
        scope = scope,
        logWarning = { message, _ -> warnings += message },
    )

    /**
     * 登录成功后登录页会立刻 popUpTo 销毁 LoginViewModel（viewModelScope 取消）。
     * 后置初始化挂在应用级 scope 上，必须继续跑完全部步骤。
     */
    @Test
    fun `post auth steps finish after the login screen scope is cancelled`() = runTest(dispatcher) {
        val applicationScope = CoroutineScope(SupervisorJob() + dispatcher)
        val loginScreenScope = CoroutineScope(SupervisorJob() + dispatcher)
        val gate = CompletableDeferred<Unit>()
        val completed = mutableListOf<String>()
        val task = initializer(
            scope = applicationScope,
            steps = listOf(
                LoginPostAuthInitializer.Step {
                    gate.await()
                    completed += "push-registration"
                },
                LoginPostAuthInitializer.Step { completed += "sender-key" },
            ),
        )
        try {
            task.start()
            runCurrent()
            assertEquals("步骤应停在挂起点", emptyList<String>(), completed)

            // 导航 popUpTo(LOGIN) { inclusive = true } 销毁 VM。
            loginScreenScope.cancel()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                listOf("push-registration", "sender-key"),
                completed,
            )
        } finally {
            applicationScope.cancel()
            loginScreenScope.cancel()
        }
    }

    @Test
    fun `start returns without waiting for the steps to finish`() = runTest(dispatcher) {
        val applicationScope = CoroutineScope(SupervisorJob() + dispatcher)
        val gate = CompletableDeferred<Unit>()
        val completed = mutableListOf<String>()
        val task = initializer(
            scope = applicationScope,
            steps = listOf(
                LoginPostAuthInitializer.Step {
                    gate.await()
                    completed += "attachment-reconcile"
                },
            ),
        )
        try {
            task.start()
            runCurrent()
            assertTrue("start 必须在挂起点前返回", completed.isEmpty())

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("attachment-reconcile"), completed)
        } finally {
            applicationScope.cancel()
        }
    }

    @Test
    fun `cancellation raised by a step propagates instead of being logged away`() = runTest(dispatcher) {
        val applicationScope = CoroutineScope(SupervisorJob() + dispatcher)
        val warnings = mutableListOf<String>()
        var laterStepRan = false
        val task = initializer(
            scope = applicationScope,
            warnings = warnings,
            steps = listOf(
                LoginPostAuthInitializer.Step { throw CancellationException("owner switched") },
                LoginPostAuthInitializer.Step { laterStepRan = true },
            ),
        )
        val job = applicationScope.launch { task.runSteps() }
        advanceUntilIdle()

        assertTrue("CancellationException 必须让协程进入取消态", job.isCancelled)
        assertFalse(laterStepRan)
        assertTrue("取消不应被当成普通失败记日志", warnings.isEmpty())
        applicationScope.cancel()
    }

    @Test
    fun `a failing step does not stop later steps`() = runTest(dispatcher) {
        val applicationScope = CoroutineScope(SupervisorJob() + dispatcher)
        val warnings = mutableListOf<String>()
        val completed = mutableListOf<String>()
        val task = initializer(
            scope = applicationScope,
            warnings = warnings,
            steps = listOf(
                LoginPostAuthInitializer.Step { error("push registry unavailable") },
                LoginPostAuthInitializer.Step { completed += "attachment-reconcile" },
            ),
        )
        try {
            task.start()
            advanceUntilIdle()
            assertEquals(listOf("attachment-reconcile"), completed)
            assertEquals(listOf("login post-auth step #0 failed"), warnings)
        } finally {
            applicationScope.cancel()
        }
    }
}
