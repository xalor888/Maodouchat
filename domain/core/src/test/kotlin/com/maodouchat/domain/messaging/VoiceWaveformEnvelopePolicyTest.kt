package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceWaveformEnvelopePolicyTest {

    @Test
    fun louderRmsProducesTallerBars() {
        val quiet = VoiceWaveformEnvelopePolicy.fromRms(DoubleArray(8) { 256.0 })
        val loud = VoiceWaveformEnvelopePolicy.fromRms(DoubleArray(8) { 8192.0 })
        assertEquals(8, quiet.size)
        assertEquals(8, loud.size)
        assertTrue(loud.zip(quiet).all { (loudBar, quietBar) -> loudBar > quietBar })
    }

    @Test
    fun varyingEnvelopeKeepsItsShape() {
        val bars = VoiceWaveformEnvelopePolicy.fromRms(
            doubleArrayOf(64.0, 512.0, 4096.0, 16384.0, 900.0, 128.0, 2048.0, 32.0)
        )
        assertEquals(8, bars.size)
        assertTrue(bars[3] > bars[2] && bars[2] > bars[1] && bars[1] > bars[0])
        assertTrue(bars[4] > bars[5])
        assertTrue(bars.drop(1).zipWithNext().any { (a, b) -> a != b })
    }

    @Test
    fun silentBucketsStillRenderVisibleMinimum() {
        val bars = VoiceWaveformEnvelopePolicy.fromRms(DoubleArray(8) { 1.0 })
        assertTrue(bars.all { it in 0.18f..1f })
        assertTrue(bars.all { it < 0.25f })
    }

    @Test
    fun missingBucketsInheritNeighbourAndEmptyFallsBackToStaticHeights() {
        val bars = VoiceWaveformEnvelopePolicy.fromRms(
            doubleArrayOf(1024.0, Double.NaN, Double.NaN, 2048.0, Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        )
        assertEquals(bars[0], bars[1])
        assertEquals(bars[0], bars[2])
        assertTrue(bars[3] > bars[2])
        assertEquals(bars[3], bars[4])
        assertEquals(WaveHeights, VoiceWaveformEnvelopePolicy.fromRms(DoubleArray(0)))
    }
}
