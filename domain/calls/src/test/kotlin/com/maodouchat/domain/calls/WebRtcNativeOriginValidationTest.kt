package com.maodouchat.domain.calls

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * P0-21：原生库下载源必须按 RFC 3986 authority 解析，不能手工截字符串。
 * 恶意用例修复前会被判可信（OkHttp 实际连到 userinfo/query/fragment 之后的主机）。
 */
@RunWith(Parameterized::class)
class WebRtcNativeOriginValidationTest(
    private val label: String,
    private val url: String,
    private val runtimeHost: String?,
    private val expectedTrusted: Boolean,
) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{index}: {0}")
        fun cases(): List<Array<Any?>> = listOf(
            // ── 攻击样例：修复前 substring 解析会放行 ──
            arrayOf(
                "userinfo 伪装官服主机",
                "https://chat.mdou.me:443@evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "query 伪装 mdou.me 后缀",
                "https://evil.com?.mdou.me",
                null,
                false,
            ),
            arrayOf(
                "http 回环 userinfo 伪装",
                "http://127.0.0.1:80@evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "userinfo 伪装官服主机无端口",
                "https://chat.mdou.me@evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "官服主机带 userinfo",
                "https://user:pass@chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "fragment 伪装官服主机",
                "https://evil.com#@chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "反斜杠 authority",
                "https://chat.mdou.me\\@evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "反斜杠主机后缀",
                "https://chat.mdou.me\\evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "主机内空白",
                "https://chat.mdou.me /lib.so",
                null,
                false,
            ),
            arrayOf(
                "百分号编码 userinfo",
                "https://chat.mdou.me%2f@evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "百分号编码 @ 的官服主机",
                "https://chat.mdou.me%40evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "子域仿冒",
                "https://chat.mdou.me.evil.com/lib.so",
                null,
                false,
            ),
            arrayOf(
                "后缀仿冒",
                "https://evilmdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "尾点官服主机",
                "https://chat.mdou.me./lib.so",
                null,
                false,
            ),
            arrayOf(
                "空端口导致主机为空",
                "https://chat.mdou.me../lib.so",
                null,
                false,
            ),
            arrayOf(
                "localhost 仿冒域",
                "http://localhost.evil.com:8080/lib.so",
                null,
                false,
            ),
            arrayOf(
                "127.0.0.1 仿冒域",
                "http://127.0.0.1.evil.com:8080/lib.so",
                null,
                false,
            ),
            arrayOf(
                "10.0.2.2 仿冒域",
                "http://10.0.2.2.evil.com:8080/lib.so",
                null,
                false,
            ),
            arrayOf(
                "IPv6 回环不在白名单",
                "https://[::1]/lib.so",
                null,
                false,
            ),
            arrayOf(
                "协议相对 URL",
                "//chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "无 authority",
                "https:/chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "ftp scheme",
                "ftp://chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "http 官服 scheme",
                "http://chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "ws scheme",
                "ws://chat.mdou.me/lib.so",
                null,
                false,
            ),
            arrayOf(
                "file scheme",
                "file:///data/local/tmp/lib.so",
                null,
                false,
            ),
            arrayOf(
                "空串",
                "",
                null,
                false,
            ),
            arrayOf(
                "runtimeHost 精确匹配但带 userinfo",
                "https://myserver.example@evil.com/lib.so",
                "myserver.example",
                false,
            ),
            arrayOf(
                "runtimeHost 不匹配",
                "https://evil.com/lib.so",
                "myserver.example",
                false,
            ),

            // ── 正常官服白名单 ──
            arrayOf(
                "官服精确主机",
                "https://chat.mdou.me/lib/arm64-v8a",
                null,
                true,
            ),
            arrayOf(
                "apex 主机",
                "https://mdou.me/lib/arm64-v8a",
                null,
                true,
            ),
            arrayOf(
                "子域带端口",
                "https://files.mdou.me:8443/lib/arm64-v8a",
                null,
                true,
            ),
            arrayOf(
                "大小写与首尾空白",
                "  HTTPS://CHAT.MDOU.ME/lib  ",
                null,
                true,
            ),
            arrayOf(
                "query 与 fragment",
                "https://files.mdou.me/lib?abi=arm64-v8a#sha256=abc",
                null,
                true,
            ),

            // ── 本地回环白名单 ──
            arrayOf(
                "emulator 回环",
                "http://10.0.2.2:8080/lib/arm64-v8a",
                null,
                true,
            ),
            arrayOf(
                "localhost 回环",
                "http://localhost:8080/lib/arm64-v8a",
                null,
                true,
            ),
            arrayOf(
                "127.0.0.1 回环",
                "http://127.0.0.1:9000/lib/x86_64",
                null,
                true,
            ),

            // ── 自建服务器 https 精确主机 ──
            arrayOf(
                "runtimeHost 精确匹配",
                "https://myserver.example/lib/arm64-v8a",
                "myserver.example",
                true,
            ),
            arrayOf(
                "runtimeHost 大小写匹配",
                "https://MyServer.Example/lib/arm64-v8a",
                "MYSERVER.EXAMPLE",
                true,
            ),
        )
    }

    @Test
    fun originTrustMatchesExpected() {
        assertEquals(
            "$label: $url (runtimeHost=$runtimeHost)",
            expectedTrusted,
            WebRtcNativeDownloadPolicy.isOriginTrusted(url, runtimeHost),
        )
    }
}
