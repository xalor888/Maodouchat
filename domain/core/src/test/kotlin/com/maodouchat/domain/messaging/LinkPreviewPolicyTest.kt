package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkPreviewPolicyTest {

    @Test
    fun `firstHttpUrl extracts https url and normalizes www`() {
        assertEquals(
            "https://example.com/a",
            LinkPreviewPolicy.firstHttpUrl("see https://example.com/a please")
        )
        assertEquals(
            "https://www.example.com/x",
            LinkPreviewPolicy.firstHttpUrl("www.example.com/x")
        )
        assertNull(LinkPreviewPolicy.firstHttpUrl("no links here"))
        assertNull(LinkPreviewPolicy.firstHttpUrl("ftp://example.com/f"))
    }

    @Test
    fun `sanitizeUrl rejects loopback and private hosts`() {
        assertNull(LinkPreviewPolicy.sanitizeUrl("http://localhost/a"))
        assertNull(LinkPreviewPolicy.sanitizeUrl("http://127.0.0.1/a"))
        assertNull(LinkPreviewPolicy.sanitizeUrl("http://192.168.1.5/a"))
        assertNull(LinkPreviewPolicy.sanitizeUrl("http://0X7f000001/a"))
        assertNull(LinkPreviewPolicy.sanitizeUrl("http://0x7f.0.0.1/a"))
        assertEquals(
            "https://example.com/a",
            LinkPreviewPolicy.sanitizeUrl("https://example.com/a")
        )
    }

    @Test
    fun `parseHtmlPreview picks og title and resolves relative image`() {
        val preview = LinkPreviewPolicy.parseHtmlPreview(
            "https://example.com/a",
            "<html><head><meta property=\"og:title\" content=\"Hello\" />" +
                "<meta property=\"og:image\" content=\"/img.png\" /></head></html>"
        )
        assertEquals("Hello", preview.title)
        assertEquals("https://example.com/img.png", preview.imageUrl)
        assertTrue(LinkPreviewPolicy.isUseful(preview))
    }

    @Test
    fun `parseHtmlPreview handles reversed meta attributes and fallback description`() {
        val preview = LinkPreviewPolicy.parseHtmlPreview(
            "https://example.com/a",
            "<html><head><META content=\"Reversed\" property=\"og:title\">" +
                "<meta content=\"Summary\" name=\"description\"></head></html>"
        )
        assertEquals("Reversed", preview.title)
        assertEquals("Summary", preview.description)
        assertTrue(LinkPreviewPolicy.isUseful(preview))
    }
}
