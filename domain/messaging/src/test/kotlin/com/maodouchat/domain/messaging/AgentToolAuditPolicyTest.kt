package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AgentToolAuditPolicyTest {

    @Test
    fun `multi line result counts data rows`() {
        assertEquals(3, AgentToolAuditPolicy.resultCount("row-a\nrow-b\nrow-c"))
        assertEquals(2, AgentToolAuditPolicy.resultCount("row-a\n\n  \nrow-b\n"))
    }

    @Test
    fun `empty result and empty sentinels count zero`() {
        assertEquals(0, AgentToolAuditPolicy.resultCount(""))
        assertEquals(0, AgentToolAuditPolicy.resultCount("   "))
        assertEquals(0, AgentToolAuditPolicy.resultCount(AgentReadEmptyLinePolicy.NO_CHATS))
        assertEquals(0, AgentToolAuditPolicy.resultCount(AgentReadEmptyPolicy.noDrafts()))
    }

    @Test
    fun `error lines are not data rows`() {
        assertEquals(0, AgentToolAuditPolicy.resultCount(AgentToolHostPolicy.NOT_SIGNED_IN))
        assertEquals(0, AgentToolAuditPolicy.resultCount("Error: not signed in\nError: unknown tool x"))
        assertEquals(1, AgentToolAuditPolicy.resultCount("Error: not signed in\nchat-a"))
    }
}
