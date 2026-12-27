package com.maodouchat.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotMiniAppPolicyTest {

    @Test
    fun `parseSession reads initData webAppUrl and expiry`() {
        val s = BotMiniAppPolicy.parseSession(
            """{"ok":true,"initData":"abc.def","expiresAt":1234,"botId":"b1","userId":"u1","webAppUrl":"https://mini.example.com/app"}"""
        )
        assertEquals("abc.def", s?.initData)
        assertEquals("https://mini.example.com/app", s?.webAppUrl)
        assertEquals(1234L, s?.expiresAt)
    }

    @Test
    fun `parseSession keeps null webAppUrl distinct from missing initData`() {
        val s = BotMiniAppPolicy.parseSession("""{"ok":true,"initData":"x.y","webAppUrl":null}""")
        assertEquals("x.y", s?.initData)
        assertNull(s?.webAppUrl)
        assertNull(BotMiniAppPolicy.parseSession("""{"ok":true,"webAppUrl":"https://a.example"}"""))
        assertNull(BotMiniAppPolicy.parseSession("""{"ok":false,"initData":"x.y"}"""))
        assertNull(BotMiniAppPolicy.parseSession("not json"))
    }

    @Test
    fun `only https entry urls without fragment are launchable`() {
        assertTrue(BotMiniAppPolicy.isLaunchableUrl("https://mini.example.com/app"))
        assertFalse(BotMiniAppPolicy.isLaunchableUrl("http://mini.example.com/app"))
        assertFalse(BotMiniAppPolicy.isLaunchableUrl("https://mini.example.com/app#frag"))
        assertFalse(BotMiniAppPolicy.isLaunchableUrl("javascript:alert(1)"))
        assertFalse(BotMiniAppPolicy.isLaunchableUrl(null))
        assertFalse(BotMiniAppPolicy.isLaunchableUrl("https://x.example/" + "a".repeat(600)))
    }

    @Test
    fun `buildLaunchUrl puts initData in the fragment`() {
        val url = BotMiniAppPolicy.buildLaunchUrl("https://mini.example.com/app", "abc.def_-1")
        assertEquals("https://mini.example.com/app#initData=abc.def_-1", url)
        // 编码：`+` 必须变成 %2B，不能留在 fragment 里被当作空格
        val encoded = BotMiniAppPolicy.buildLaunchUrl("https://mini.example.com/app", "a+b/c=")
        assertEquals("https://mini.example.com/app#initData=a%2Bb%2Fc%3D", encoded)
    }

    @Test
    fun `buildLaunchUrl refuses bad input`() {
        assertNull(BotMiniAppPolicy.buildLaunchUrl("http://insecure.example/app", "abc"))
        assertNull(BotMiniAppPolicy.buildLaunchUrl("https://mini.example.com/app", "  "))
        assertNull(BotMiniAppPolicy.buildLaunchUrl(null, "abc"))
    }
}

class BotMiniAppNavigationPolicyTest {

    @Test
    fun `same host https navigation is allowed`() {
        val entry = "https://mini.example.com/app#initData=abc"
        assertTrue(BotMiniAppPolicy.isNavigationAllowed(entry, "https://mini.example.com/app/next"))
        assertTrue(BotMiniAppPolicy.isNavigationAllowed(entry, "https://MINI.example.com/x?y=1"))
    }

    @Test
    fun `other hosts and non https targets are blocked`() {
        val entry = "https://mini.example.com/app"
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, "https://evil.example.com/"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, "https://mini.example.com.evil.com/"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, "http://mini.example.com/app"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, "javascript:alert(1)"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, "file:///etc/passwd"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, ""))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(entry, null))
    }

    @Test
    fun `bad entry url never allows navigation`() {
        assertFalse(BotMiniAppPolicy.isNavigationAllowed(null, "https://mini.example.com/"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed("http://mini.example.com/", "http://mini.example.com/x"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed("https://", "https://mini.example.com/"))
        assertFalse(BotMiniAppPolicy.isNavigationAllowed("https://mini.example.com/app", "https://"))
    }
}
