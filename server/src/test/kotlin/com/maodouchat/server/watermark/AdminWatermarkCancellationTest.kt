package com.maodouchat.server.watermark

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AdminWatermarkCancellationTest {

    @Test
    fun `extraction cooperatively aborts when its coroutine job is cancelled`() {
        val job = Job().apply { cancel() }
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)

        assertFailsWith<CancellationException> {
            AdminWatermarkExtractor.extractFromImage(image, job)
        }
    }
}
