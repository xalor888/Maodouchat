package com.maodouchat.messaging.v2

import com.maodouchat.core.session.SessionContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SessionScopedFlowTest {

    @Test
    fun `cold start without login emits empty value and never queries blank owner`() = runTest {
        val contexts = MutableStateFlow<SessionContext?>(null)
        val queries = mutableListOf<String>()
        val values = mutableListOf<Int>()
        val flow = sessionScopedFlow(contexts, emptyValue = 0) { owner ->
            queries += owner
            flowOf(owner.length)
        }

        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            flow.collect { values += it }
        }
        runCurrent()

        assertEquals(listOf(0), values)
        assertTrue(queries.isEmpty(), "未登录时不得用空 owner 查询")
        job.cancel()
    }

    @Test
    fun `login and account switch resubscribe to the new owner`() = runTest {
        val contexts = MutableStateFlow<SessionContext?>(null)
        val queries = mutableListOf<String>()
        val values = mutableListOf<Int>()
        val flow = sessionScopedFlow(contexts, emptyValue = 0) { owner ->
            queries += owner
            flowOf(owner.length)
        }

        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            flow.collect { values += it }
        }

        contexts.value = SessionContext(ownerUserId = "u1", generation = 1)
        runCurrent()
        assertEquals(listOf("u1"), queries)
        assertEquals(2, values.last())

        contexts.value = SessionContext(ownerUserId = "owner-two", generation = 2)
        runCurrent()
        assertEquals(listOf("u1", "owner-two"), queries)
        assertEquals(9, values.last())

        contexts.value = null
        runCurrent()
        assertEquals(listOf("u1", "owner-two"), queries, "登出后不得再查旧 owner")
        assertEquals(0, values.last())
        job.cancel()
    }
}
