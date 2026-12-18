package com.maodouchat.ui.screen.settings

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeExportOutcomeTest {

    @Test
    fun `write failure is reported as failure`() {
        val outcome = writeAtThemeExport("accent=#FF123456\n") {
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("disk full")
            }
        }

        assertEquals(ThemeExportOutcome.FAILURE, outcome)
    }

    @Test
    fun `missing target stream is reported as failure`() {
        val outcome = writeAtThemeExport("accent=#FF123456\n") { null }

        assertEquals(ThemeExportOutcome.FAILURE, outcome)
    }

    @Test
    fun `written bytes are reported as success`() {
        val bytes = ByteArrayOutputStream()

        val outcome = writeAtThemeExport("accent=#FF123456\n") { bytes }

        assertEquals(ThemeExportOutcome.SUCCESS, outcome)
        assertEquals("accent=#FF123456\n", bytes.toString(Charsets.UTF_8.name()))
    }
}

