package com.maodouchat.network.api

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadOriginPolicyTest {

    @Test
    fun `exact origin is trusted`() {
        assertTrue(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "https://chat.mdou.me/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `host comparison is case insensitive`() {
        assertTrue(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "https://CHAT.MDOU.ME/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `default https port matches explicit 443`() {
        assertTrue(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "https://chat.mdou.me:443/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `default http port matches explicit 80`() {
        assertTrue(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "http://127.0.0.1:80/api/files/post-image/1.jpg",
                "http://127.0.0.1",
            )
        )
    }

    @Test
    fun `different port is not trusted`() {
        assertFalse(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "http://127.0.0.1:8081/api/files/post-image/1.jpg",
                "http://127.0.0.1:8080",
            )
        )
    }

    @Test
    fun `different scheme is not trusted`() {
        assertFalse(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "http://chat.mdou.me/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `suffix lookalike host is not trusted`() {
        assertFalse(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "https://chat.mdou.me.evil.example/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `userinfo host is not trusted`() {
        assertFalse(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "https://chat.mdou.me:443@evil.example/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
        assertFalse(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "https://user:pass@chat.mdou.me/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `non http scheme is not trusted`() {
        assertFalse(
            MediaDownloadOriginPolicy.shouldAttachBearer(
                "ftp://chat.mdou.me/api/files/post-image/1.jpg",
                "https://chat.mdou.me",
            )
        )
    }

    @Test
    fun `malformed authority is not trusted`() {
        assertFalse(MediaDownloadOriginPolicy.shouldAttachBearer("not a url", "https://chat.mdou.me"))
        assertFalse(MediaDownloadOriginPolicy.shouldAttachBearer("https://chat.mdou.me\\@evil.example/x", "https://chat.mdou.me"))
        assertFalse(MediaDownloadOriginPolicy.shouldAttachBearer("https:///x", "https://chat.mdou.me"))
    }
}
