package com.maodouchat.domain.contacts

import org.junit.Test
import kotlin.test.assertEquals

class ContactsReportFailurePolicyTest {

    @Test
    fun `disabled feature code maps to admin-disabled copy`() {
        assertEquals(
            ContactsReportFailure.FEATURE_DISABLED_BY_ADMIN,
            ContactsReportFailurePolicy.classify(403, "block_report_disabled", null),
        )
        assertEquals(
            ContactsReportFailure.FEATURE_DISABLED_BY_ADMIN,
            ContactsReportFailurePolicy.classify(403, "  BLOCK_REPORT_DISABLED  ", ""),
        )
    }

    @Test
    fun `rate limiting is recognized by chinese message or status`() {
        assertEquals(
            ContactsReportFailure.RATE_LIMITED,
            ContactsReportFailurePolicy.classify(429, null, "举报过于频繁，请稍后再试"),
        )
        assertEquals(
            ContactsReportFailure.RATE_LIMITED,
            ContactsReportFailurePolicy.classify(429, null, null),
        )
        assertEquals(
            ContactsReportFailure.RATE_LIMITED,
            ContactsReportFailurePolicy.classify(500, "RATE_LIMITED", "whatever"),
        )
    }

    @Test
    fun `unknown failures fall back to the generic report copy`() {
        assertEquals(
            ContactsReportFailure.UNKNOWN,
            ContactsReportFailurePolicy.classify(400, "INVALID_REASON", "请选择举报原因"),
        )
        assertEquals(
            ContactsReportFailure.UNKNOWN,
            ContactsReportFailurePolicy.classify(null, null, null),
        )
        assertEquals(
            ContactsReportFailure.UNKNOWN,
            ContactsReportFailurePolicy.classify(403, "block_report_disabled_extra", "无法举报该用户"),
        )
    }
}
