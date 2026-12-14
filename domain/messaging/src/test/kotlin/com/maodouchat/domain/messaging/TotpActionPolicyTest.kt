package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TotpActionPolicyTest {

    @Test
    fun `normalize keeps only six digits`() {
        assertEquals("123456", TotpActionPolicy.normalizeCode(" 12-34-56 "))
        assertEquals("123456", TotpActionPolicy.normalizeCode("123456789"))
        assertEquals("", TotpActionPolicy.normalizeCode("no digits"))
    }

    @Test
    fun `code status requires exactly six digits`() {
        assertEquals(TotpCodeStatus.INCOMPLETE, TotpActionPolicy.codeStatus(""))
        assertEquals(TotpCodeStatus.INCOMPLETE, TotpActionPolicy.codeStatus("12345"))
        assertEquals(TotpCodeStatus.INCOMPLETE, TotpActionPolicy.codeStatus("12345a"))
        assertEquals(TotpCodeStatus.COMPLETE, TotpActionPolicy.codeStatus("123456"))
        assertEquals(TotpCodeStatus.COMPLETE, TotpActionPolicy.codeStatus(" 12-34-56 "))
    }
}
