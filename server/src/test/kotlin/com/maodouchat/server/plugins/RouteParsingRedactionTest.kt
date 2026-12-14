package com.maodouchat.server.plugins

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.maodouchat.server.model.LoginRequest
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteParsingRedactionTest {

    private companion object {
        private const val LOGGER_NAME = "RoutingParse"

        /** 三个不同位置的可辨识哨兵：密码 / 刷新令牌 / TOTP 验证码。 */
        private const val PASSWORD_SENTINEL = "hunter2-SECRET"
        private const val REFRESH_SENTINEL = "RT-SECRET-778899"
        private const val TOTP_SENTINEL = "TOTP-SECRET-424242"

        /**
         * LoginRequest 的 email 是 String，这里塞数字触发类型不匹配；
         * 其余字段故意带上明文哨兵，验证旧实现的 text.take(200) 会整段泄密。
         */
        private const val MALFORMED_LOGIN_BODY =
            """{"email":123,"password":"$PASSWORD_SENTINEL",""" +
                """"totpCode":"$TOTP_SENTINEL","refreshToken":"$REFRESH_SENTINEL"}"""
    }

    private val logger = LoggerFactory.getLogger(LOGGER_NAME) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private var previousLevel: Level? = null

    @BeforeTest
    fun attachAppender() {
        appender.start()
        logger.addAppender(appender)
        previousLevel = logger.level
        logger.level = Level.WARN
    }

    @AfterTest
    fun detachAppender() {
        logger.detachAppender(appender)
        appender.stop()
        logger.level = previousLevel
    }

    private fun logMessages(): String = appender.list.joinToString("\n") { it.formattedMessage }

    @Test
    fun `malformed login body never leaks credentials into warn log`() {
        val parsed = parseJson<LoginRequest>(MALFORMED_LOGIN_BODY)
        assertNull(parsed, "类型不匹配必须解析失败返回 null")

        val logs = logMessages()
        assertTrue(logs.isNotBlank(), "解析失败必须留下 WARN 日志")
        assertFalse(logs.contains(PASSWORD_SENTINEL), "密码明文不得进日志：$logs")
        assertFalse(logs.contains(REFRESH_SENTINEL), "refreshToken 明文不得进日志：$logs")
        assertFalse(logs.contains(TOTP_SENTINEL), "totpCode 明文不得进日志：$logs")
        assertTrue(logs.contains("LoginRequest"), "日志仍须能看出失败类型：$logs")
    }

    @Test
    fun `missing required field never leaks body content`() {
        val body = """{"password":"$PASSWORD_SENTINEL"}"""
        assertNull(parseJson<LoginRequest>(body), "缺 email 必须解析失败")

        val logs = logMessages()
        assertTrue(logs.isNotBlank(), "解析失败必须留下 WARN 日志")
        assertFalse(logs.contains(PASSWORD_SENTINEL), "密码明文不得进日志：$logs")
        assertTrue(logs.contains("LoginRequest"), "日志仍须能看出失败类型：$logs")
    }

}
