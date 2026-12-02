package com.maodouchat.domain.messaging

import kotlin.math.log10

/**
 * PCM 分段 RMS -> 8 段波形高度（0.18..1）。
 * 无采样的槽位沿用相邻有效值，完全静音仍有可见的最小高度。
 */
object VoiceWaveformEnvelopePolicy {
    const val BUCKETS = 8

    fun fromRms(rms: DoubleArray): List<Float> {
        if (rms.isEmpty()) return WaveHeights
        val filled = rms.copyOf()
        fillGaps(filled)
        return filled.map { value ->
            val db = 20.0 * log10((value.coerceAtLeast(1.0)) / 32768.0)
            val normalized = ((db + 60.0) / 60.0).coerceIn(0.0, 1.0)
            (0.18 + normalized * 0.82).toFloat()
        }
    }

    private fun fillGaps(values: DoubleArray) {
        var last = 1.0
        for (index in values.indices) {
            if (values[index].isNaN()) values[index] = last else last = values[index]
        }
        last = 1.0
        for (index in values.indices.reversed()) {
            if (values[index].isNaN()) values[index] = last else last = values[index]
        }
    }
}
