package com.maodouchat.ui.screen.settings

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemePackageActionsTest {

    @Test
    fun `readTextBounded reads valid utf8 within limit`() {
        val text = "猫豆主题 maodou-theme/1"
        val result = readTextBounded(maxBytes = 64) {
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))
        }
        assertEquals(ReadBoundedResult.Ok(text), result)
    }

    @Test
    fun `readTextBounded allows exact limit`() {
        val bytes = ByteArray(16) { 'a'.code.toByte() }
        val result = readTextBounded(maxBytes = 16) {
            ByteArrayInputStream(bytes)
        }
        assertEquals(ReadBoundedResult.Ok("a".repeat(16)), result)
    }

    @Test
    fun `readTextBounded rejects payload exceeding limit`() {
        val bytes = ByteArray(17) { 'a'.code.toByte() }
        val result = readTextBounded(maxBytes = 16) {
            ByteArrayInputStream(bytes)
        }
        assertEquals(ReadBoundedResult.TooLarge, result)
    }

    @Test
    fun `readTextBounded returns failure on null stream or io error`() {
        assertEquals(ReadBoundedResult.Failure, readTextBounded { null })

        val errorResult = readTextBounded {
            object : InputStream() {
                override fun read(): Int = throw IOException("boom")
            }
        }
        assertEquals(ReadBoundedResult.Failure, errorResult)
    }
}
