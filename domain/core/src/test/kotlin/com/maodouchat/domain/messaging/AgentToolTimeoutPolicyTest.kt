package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals

class AgentToolTimeoutPolicyTest {

    @Test
    fun `rewrite tool uses model timeout while others use default`() {
        assertEquals(
            AgentToolTimeoutPolicy.MODEL_TIMEOUT_MILLIS,
            AgentToolTimeoutPolicy.timeoutMillis(AgentToolHostPolicy.REWRITE_TOOL_NAME),
        )
        assertEquals(
            AgentToolTimeoutPolicy.DEFAULT_TIMEOUT_MILLIS,
            AgentToolTimeoutPolicy.timeoutMillis("list_chats"),
        )
    }

    @Test
    fun `timeout result includes tool name and millis`() {
        assertEquals(
            "Error: list_chats timed out after 20000ms; it was interrupted and its result is unavailable. " +
                "Retry or tell the user the action could not be completed.",
            AgentToolTimeoutPolicy.timeoutResult("list_chats", 20_000L),
        )
    }
}
