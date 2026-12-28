package com.maodouchat.server

import com.maodouchat.server.plugins.configureAdminAssets
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdminChannelGovernanceUiTest {

    @Test
    fun `admin assets wire channel governance ui with audit feedback and a11y guards`() = testApplication {
        application { configureAdminAssets() }

        val htmlResp = client.get("/admin")
        assertEquals(HttpStatusCode.OK, htmlResp.status)
        val html = htmlResp.bodyAsText()
        assertTrue(html.contains("""id="modal-error""""), "admin.html must include inline #modal-error")
        assertTrue(html.contains("""aria-live="polite""""), "toast must expose aria-live")
        assertTrue(html.contains("/admin-assets/admin-ops.js?v=31"))
        assertTrue(html.contains("/admin-assets/admin-core.js?v=31"))
        assertTrue(html.contains("/admin-assets/admin.js?v=31"))
        assertTrue(html.contains("/admin-assets/admin.css?v=31"))

        val coreResp = client.get("/admin/assets/admin-core.js")
        assertEquals(HttpStatusCode.OK, coreResp.status)
        val coreJs = coreResp.bodyAsText()
        for (needle in listOf("'channels'", "setModalError", "openDrawer", "trapFocus", "restoreFocus", "aria-live")) {
            assertTrue(coreJs.contains(needle), "admin-core.js missing $needle")
        }

        val adminResp = client.get("/admin/assets/admin.js")
        assertEquals(HttpStatusCode.OK, adminResp.status)
        val adminJs = adminResp.bodyAsText()
        for (needle in listOf(
            "id: 'channel-governance', page: 'content', sub: 'channels'",
            "'content/channels'",
            "CHANNEL_GOV_UPDATED: '频道治理状态变更'",
            "{ id: 'channels', label: '频道治理' }",
            "loadOpsPage('channel-governance', seq)",
            "openAudit:",
            "sub: 'channels', label: '密钥与通道'",
        )) {
            assertTrue(adminJs.contains(needle), "admin.js missing $needle")
        }

        val opsResp = client.get("/admin/assets/admin-ops.js")
        assertEquals(HttpStatusCode.OK, opsResp.status)
        val opsJs = opsResp.bodyAsText()
        for (needle in listOf(
            "'channel-governance': channelGovernance",
            "/api/admin/channels?limit=",
            "/governance",
            "/api/admin/audit-logs?action=CHANNEL_GOV_UPDATED",
            "PUBLIC",
            "HIDDEN",
            "BANNED",
            "OWNER_SUSPENDED",
            "publicOnly=true",
            "CHANNEL_NOT_FOUND",
            "CORRUPTED_GOVERNANCE_STATE",
            "aria-pressed=",
            "role=\"alert\"",
            "role=\"status\"",
        )) {
            assertTrue(opsJs.contains(needle), "admin-ops.js missing $needle")
        }

        val cssResp = client.get("/admin/assets/admin.css")
        assertEquals(HttpStatusCode.OK, cssResp.status)
        val css = cssResp.bodyAsText()
        for (needle in listOf(".chip:focus-visible", ".subtab:focus-visible", ".chip-toggle:focus-within", ".gov-feedback", ".modal-error", ".gov-link:focus-visible")) {
            assertTrue(css.contains(needle), "admin.css missing $needle")
        }

        val combinedJs = listOf(coreJs, adminJs, opsJs).joinToString("\n")
        assertFalse(combinedJs.contains("localStorage"), "admin JS must keep token strictly in memory")
        assertFalse(combinedJs.contains("sessionStorage"), "admin JS must keep token strictly in memory")
        assertFalse(INLINE_EVENT_ATTR.containsMatchIn(opsJs), "admin-ops.js must not emit inline DOM event handlers (CSP script-src 'self')")
        assertFalse(INLINE_EVENT_ATTR.containsMatchIn(html), "admin.html must not contain inline DOM event handlers (CSP script-src 'self')")
    }

    private companion object {
        val INLINE_EVENT_ATTR = Regex("""\son(?:click|change|input|keydown|keyup|submit|load|error)\s*=""", RegexOption.IGNORE_CASE)
    }
}
