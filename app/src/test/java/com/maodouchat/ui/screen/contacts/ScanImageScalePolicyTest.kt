package com.maodouchat.ui.screen.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertNotNull

class ScanImageScalePolicyTest {

    private fun assertScaled(
        width: Int,
        height: Int,
        expectedWidth: Int,
        expectedHeight: Int,
        maxSide: Int = ScanImageScalePolicy.MAX_SIDE,
    ) {
        assertEquals(
            "${width}x$height (maxSide=$maxSide)",
            ScanImageScalePolicy.Size(expectedWidth, expectedHeight),
            ScanImageScalePolicy.scaleToMaxSide(width, height, maxSide),
        )
    }

    @Test
    fun `landscape 3000x1000 scales proportionally to 1600x533`() {
        assertScaled(3000, 1000, 1600, 533)
    }

    @Test
    fun `portrait 1000x3000 scales proportionally to 533x1600`() {
        assertScaled(1000, 3000, 533, 1600)
    }

    @Test
    fun `square 3200x3200 scales to 1600x1600`() {
        assertScaled(3200, 3200, 1600, 1600)
    }

    @Test
    fun `images within the 1600 boundary stay unchanged in both orientations`() {
        assertScaled(800, 600, 800, 600)
        assertScaled(600, 800, 600, 800)
        assertScaled(1600, 1600, 1600, 1600)
        assertScaled(1600, 900, 1600, 900)
        assertScaled(900, 1600, 900, 1600)
    }

    @Test
    fun `1600 boundary is inclusive and 1601 triggers proportional scaling`() {
        assertScaled(1600, 1000, 1600, 1000)
        assertScaled(1601, 1600, 1600, 1599)
        assertScaled(1600, 1601, 1599, 1600)
        assertScaled(1601, 1601, 1600, 1600)
    }

    @Test
    fun `scaled long side hits 1600 without distorting the short side`() {
        val cases = listOf(
            3000 to 1000,
            1000 to 3000,
            4096 to 2048,
            2048 to 4096,
            3840 to 2160,
            2160 to 3840,
            3201 to 1600,
            1600 to 3201,
        )
        for ((width, height) in cases) {
            val scaled = assertNotNull(ScanImageScalePolicy.scaleToMaxSide(width, height))
            assertEquals("$width x $height long side", 1600, maxOf(scaled.width, scaled.height))
            assertTrue(scaled.width >= 1 && scaled.height >= 1)
            val scale = 1600.0 / maxOf(width, height)
            assertTrue(
                "$width x $height -> ${scaled.width} x ${scaled.height} width drift",
                abs(scaled.width - width * scale) <= 1.0,
            )
            assertTrue(
                "$width x $height -> ${scaled.width} x ${scaled.height} height drift",
                abs(scaled.height - height * scale) <= 1.0,
            )
            val expectedRatio = width.toDouble() / height.toDouble()
            val actualRatio = scaled.width.toDouble() / scaled.height.toDouble()
            assertTrue(
                "$width x $height -> ${scaled.width} x ${scaled.height} aspect ratio",
                abs(actualRatio - expectedRatio) / expectedRatio < 0.01,
            )
        }
    }

    @Test
    fun `very thin images clamp the short side to at least one pixel`() {
        assertScaled(1, 5000, 1, 1600)
        assertScaled(5000, 1, 1600, 1)
        assertScaled(2, 5000, 1, 1600)
        assertScaled(5000, 2, 1600, 1)
    }

    @Test
    fun `zero dimensions are rejected instead of dividing by zero`() {
        assertNull(ScanImageScalePolicy.scaleToMaxSide(0, 100))
        assertNull(ScanImageScalePolicy.scaleToMaxSide(100, 0))
        assertNull(ScanImageScalePolicy.scaleToMaxSide(0, 0))
    }

    @Test
    fun `negative dimensions are rejected`() {
        assertNull(ScanImageScalePolicy.scaleToMaxSide(-1, 100))
        assertNull(ScanImageScalePolicy.scaleToMaxSide(100, -1))
        assertNull(ScanImageScalePolicy.scaleToMaxSide(-3000, -1000))
    }

    @Test
    fun `non positive max side is rejected`() {
        assertNull(ScanImageScalePolicy.scaleToMaxSide(800, 600, 0))
        assertNull(ScanImageScalePolicy.scaleToMaxSide(800, 600, -1600))
    }

    @Test
    fun `custom max side scales proportionally`() {
        assertScaled(400, 200, 100, 50, maxSide = 100)
        assertScaled(100, 50, 100, 50, maxSide = 100)
        assertScaled(50, 200, 25, 100, maxSide = 100)
    }

    @Test
    fun `bitmap sample size stays 1 up to the 1600 boundary`() {
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(800, 600))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(600, 800))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(1600, 1600))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(1600, 900))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(900, 1600))
    }

    @Test
    fun `bitmap sample size doubles based on the longest side`() {
        assertEquals(2, ScanImageScalePolicy.sampleSizeFor(1601, 1600))
        assertEquals(2, ScanImageScalePolicy.sampleSizeFor(1600, 1601))
        assertEquals(2, ScanImageScalePolicy.sampleSizeFor(3000, 1000))
        assertEquals(2, ScanImageScalePolicy.sampleSizeFor(1000, 3000))
        assertEquals(2, ScanImageScalePolicy.sampleSizeFor(3200, 1000))
        assertEquals(4, ScanImageScalePolicy.sampleSizeFor(3202, 1000))
        assertEquals(4, ScanImageScalePolicy.sampleSizeFor(4000, 1000))
        assertEquals(4, ScanImageScalePolicy.sampleSizeFor(1000, 6400))
        assertEquals(8, ScanImageScalePolicy.sampleSizeFor(100, 12800))
        assertEquals(8, ScanImageScalePolicy.sampleSizeFor(12800, 100))
    }

    @Test
    fun `bitmap sample size guards non positive dimensions and max side`() {
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(0, 100))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(100, 0))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(-1, 100))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(100, -1))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(3200, 3200, 0))
        assertEquals(1, ScanImageScalePolicy.sampleSizeFor(3200, 3200, -1600))
    }

    @Test
    fun `bitmap sample size is a power of two that brings the longest side within 1600`() {
        for (size in listOf(1, 100, 1599, 1600, 1601, 2400, 3200, 4800, 6400, 10000, 16384)) {
            for ((width, height) in listOf(size to 100, 100 to size)) {
                val sample = ScanImageScalePolicy.sampleSizeFor(width, height)
                assertEquals("power of two for $width x $height", 0, sample and (sample - 1))
                assertTrue(
                    "longest side fits for $width x $height (sample=$sample)",
                    maxOf(width, height) / sample <= 1600,
                )
            }
        }
    }
}
