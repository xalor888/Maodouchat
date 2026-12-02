package com.maodouchat.ui.component

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.net.toUri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.maodouchat.domain.messaging.VoiceWaveformEnvelopePolicy
import com.maodouchat.domain.messaging.WaveHeights
import com.maodouchat.domain.messaging.waveHeightsFor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 语音波形：优先从真实音频 PCM 计算能量包络，解码失败/未下载时才用稳定的历史占位波形。
 * 解码走 IO 且按文件大小+mtime 缓存，LazyColumn 回收重进不会重复解码。
 */
@Composable
internal fun rememberVoiceWaveform(messageId: String, source: String): List<Float> {
    val fallback = remember(messageId) { waveHeightsFor(messageId) }
    val envelope by produceState(initialValue = fallback, messageId, source) {
        value = withContext(Dispatchers.IO) {
            VoiceWaveformEnvelope.fromSource(source) ?: fallback
        }
    }
    return envelope
}

internal object VoiceWaveformEnvelope {
    private const val BUCKETS = VoiceWaveformEnvelopePolicy.BUCKETS
    private const val DECODE_TIMEOUT_MS = 15_000L
    private val cache = ConcurrentHashMap<String, List<Float>>()

    fun fromSource(source: String): List<Float>? {
        val file = localFile(source) ?: return null
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        cache[key]?.let { return it }
        val envelope = runCatching { decode(file) }.getOrNull() ?: return null
        if (envelope.isEmpty()) return null
        if (cache.size >= 16) cache.clear()
        cache[key] = envelope
        return envelope
    }

    private fun localFile(source: String): File? {
        val uri = runCatching { source.toUri() }.getOrNull() ?: return null
        val path = when (uri.scheme?.lowercase()) {
            null -> source
            "file" -> uri.path
            else -> null
        } ?: return null
        return File(path).takeIf { it.isFile && it.length() > 0L }
    }

    private fun decode(file: File): List<Float>? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = format.getLongOrZero(MediaFormat.KEY_DURATION)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val sums = DoubleArray(BUCKETS)
            val counts = LongArray(BUCKETS)
            val info = MediaCodec.BufferInfo()
            val started = System.nanoTime()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if ((System.nanoTime() - started) / 1_000_000L > DECODE_TIMEOUT_MS) return null
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex) ?: return null
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outIndex = codec.dequeueOutputBuffer(info, 10_000L)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    in 0..Int.MAX_VALUE -> {
                        val buffer = codec.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0 && info.presentationTimeUs >= 0L) {
                            accumulate(buffer, info, durationUs, sums, counts)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            return normalize(sums, counts)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun accumulate(
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        durationUs: Long,
        sums: DoubleArray,
        counts: LongArray,
    ) {
        val position = buffer.position()
        val limit = buffer.limit()
        buffer.position(info.offset)
        buffer.limit((info.offset + info.size).coerceAtMost(limit))
        val samples = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        if (samples.remaining() <= 0) {
            buffer.position(position)
            buffer.limit(limit)
            return
        }
        val bucket = if (durationUs > 0L) {
            ((info.presentationTimeUs.coerceAtLeast(0L) * BUCKETS) / durationUs)
                .toInt().coerceIn(0, BUCKETS - 1)
        } else {
            BUCKETS - 1
        }
        var sum = 0.0
        var count = 0L
        while (samples.hasRemaining()) {
            val value = samples.get().toInt()
            sum += (value * value).toDouble()
            count++
        }
        sums[bucket] += sum
        counts[bucket] += count
        buffer.position(position)
        buffer.limit(limit)
    }

    private fun normalize(sums: DoubleArray, counts: LongArray): List<Float> {
        val rms = DoubleArray(BUCKETS) { index ->
            if (counts[index] == 0L) Double.NaN else sqrt(sums[index] / counts[index].toDouble())
        }
        var last = 1.0
        for (index in rms.indices) {
            if (rms[index].isNaN()) rms[index] = last else last = rms[index]
        }
        last = 1.0
        for (index in rms.indices.reversed()) {
            if (rms[index].isNaN()) rms[index] = last else last = rms[index]
        }
        return VoiceWaveformEnvelopePolicy.fromRms(rms).ifEmpty { WaveHeights }
    }

    private fun MediaFormat.getLongOrZero(key: String): Long =
        if (containsKey(key)) getLong(key) else 0L
}
