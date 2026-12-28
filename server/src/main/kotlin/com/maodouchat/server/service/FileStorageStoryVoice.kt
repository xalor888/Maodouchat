package com.maodouchat.server.service

import com.maodouchat.server.repository.StoryRepository
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID

data class ValidatedStoryVoice(
    val bytes: ByteArray,
    val durationMs: Long,
)

data class SavedStoryVoice(
    val voiceUrl: String,
    val filename: String,
    val durationMs: Long,
    val sizeBytes: Long,
)

data class StoryVoiceMetadata(
    val voiceUrl: String,
    val filename: String,
    val durationMs: Long,
)

private val ALLOWED_STORY_VOICE_BRANDS = setOf(
    "M4A ",
    "M4B ",
    "mp41",
    "mp42",
    "isom",
    "iso2",
    "3gp4",
    "3gp5",
)
private const val MAX_MP4_BOXES = 256
private const val MAX_MOOV_CHILD_BOXES = 128
private const val MAX_TRAK_CHILD_BOXES = 64
private const val MAX_MDIA_CHILD_BOXES = 64
private const val MIN_FTYP_BOX_BYTES = 16L
private const val MAX_MS_PER_SECOND = 1_000L

fun FileStorageService.decodeValidatedStoryVoice(
    base64Data: String,
    requestedDurationMs: Long = 0L,
): ValidatedStoryVoice {
    require(base64Data.length <= StoryRepository.MAX_BASE64_VOICE_CHARS) { "动态语音过大" }
    val normalized = base64Data.substringAfter(",", base64Data)
    require(normalized.isNotBlank() && normalized.length <= StoryRepository.MAX_BASE64_VOICE_CHARS) { "动态语音数据无效" }
    val voiceBytes = try {
        Base64.getDecoder().decode(normalized)
    } catch (_: IllegalArgumentException) {
        throw IllegalArgumentException("动态语音数据格式无效")
    }
    require(voiceBytes.size in 1..StoryRepository.MAX_VOICE_BYTES) { "动态语音文件过大" }
    if (requestedDurationMs != 0L && requestedDurationMs !in StoryRepository.MIN_VOICE_DURATION_MS..StoryRepository.MAX_VOICE_CONTAINER_DURATION_MS) {
        throw IllegalArgumentException("动态语音时长超出限制")
    }
    val containerDurationMs = parseM4aDurationMs(voiceBytes)
        ?: throw IllegalArgumentException("仅支持有效的 M4A/MP4 语音文件")
    require(containerDurationMs in StoryRepository.MIN_VOICE_DURATION_MS..StoryRepository.MAX_VOICE_CONTAINER_DURATION_MS) {
        "动态语音时长超出限制"
    }
    return ValidatedStoryVoice(
        bytes = voiceBytes,
        durationMs = containerDurationMs.coerceAtMost(StoryRepository.MAX_VOICE_DURATION_MS),
    )
}

fun FileStorageService.saveValidatedStoryVoice(
    voice: ValidatedStoryVoice,
    userId: String,
): SavedStoryVoice {
    val safeUserId = safeStoryVoiceOwnerSegment(userId)
    val fileName = "story_voice_${safeUserId}_${UUID.randomUUID().toString().take(8)}.m4a"
    require(fileName.matches(safeFilenamePattern)) { "用户标识无效" }
    val target = File(requireTypeRoot("stories"), fileName)
    writeBinaryAtomically(voice.bytes, target)
    val voiceUrl = "$baseUrl/api/files/story-voice/$fileName"
    return SavedStoryVoice(
        voiceUrl = voiceUrl,
        filename = fileName,
        durationMs = voice.durationMs,
        sizeBytes = target.length(),
    )
}

fun FileStorageService.resolveOwnedStoryVoiceMetadata(url: String, userId: String): StoryVoiceMetadata? {
    val prefix = "$baseUrl/api/files/story-voice/"
    if (!url.startsWith(prefix)) return null
    val filename = url.removePrefix(prefix)
    if ('/' in filename || !isOwnedStoryVoiceFilename(filename, userId)) return null
    val file = resolveFile("stories", filename)?.takeIf { it.isFile } ?: return null
    val fileLength = file.length()
    if (fileLength !in 1L..StoryRepository.MAX_VOICE_BYTES.toLong()) return null
    val durationMs = runCatching { parseM4aDurationMs(file.readBytes()) }.getOrNull() ?: return null
    if (durationMs !in StoryRepository.MIN_VOICE_DURATION_MS..StoryRepository.MAX_VOICE_CONTAINER_DURATION_MS) {
        return null
    }
    return StoryVoiceMetadata(
        voiceUrl = "$prefix$filename",
        filename = filename,
        durationMs = durationMs.coerceAtMost(StoryRepository.MAX_VOICE_DURATION_MS),
    )
}

internal fun FileStorageService.isOwnedStoryVoiceFilename(filename: String, userId: String): Boolean {
    if (userId.isBlank() || !filename.matches(safeFilenamePattern)) return false
    val safeUserId = safeStoryVoiceOwnerSegment(userId)
    val suffix = filename.removePrefix("story_voice_${safeUserId}_")
    return suffix != filename && suffix.matches(randomVoiceSuffixPattern)
}

internal fun FileStorageService.isStoryVoiceFilename(filename: String): Boolean =
    filename.matches(safeFilenamePattern) &&
        filename.startsWith("story_voice_") &&
        filename.substringAfterLast('_', "").matches(randomVoiceSuffixPattern)

fun FileStorageService.listOwnedStoryVoiceFiles(userId: String): List<String> {
    if (userId.isBlank()) return emptyList()
    return resolveTypeRoot("stories")?.listFiles().orEmpty()
        .filter { file -> file.isFile && isOwnedStoryVoiceFilename(file.name, userId) }
        .map { it.name }
}

fun FileStorageService.listStaleStoryVoiceFiles(olderThan: Long): List<String> =
    resolveTypeRoot("stories")?.listFiles().orEmpty()
        .filter { file -> file.isFile && file.lastModified() <= olderThan && isStoryVoiceFilename(file.name) }
        .map { it.name }

fun FileStorageService.deleteStoryVoice(filename: String): Boolean {
    if (!isStoryVoiceFilename(filename)) return false
    return runCatching { resolveFile("stories", filename)?.delete() == true }.getOrDefault(false)
}

fun FileStorageService.deleteStoryMedia(filename: String): Boolean = when {
    isStoryVoiceFilename(filename) -> deleteStoryVoice(filename)
    isStoryVideoFilename(filename) -> deleteStoryVideo(filename)
    isStoryImageFilename(filename) -> deleteStoryImage(filename)
    else -> false
}

fun FileStorageService.deleteStoryVoicesForUser(userId: String): Int {
    if (userId.isBlank()) return 0
    return resolveTypeRoot("stories")?.listFiles().orEmpty().count { file ->
        file.isFile && isOwnedStoryVoiceFilename(file.name, userId) && file.delete()
    }
}

internal fun parseM4aDurationMs(bytes: ByteArray): Long? {
    if (bytes.size < MIN_FTYP_BOX_BYTES.toInt()) return null
    val firstBox = readMp4BoxHeader(bytes, offset = 0, limit = bytes.size) ?: return null
    if (firstBox.type != "ftyp" || firstBox.boxSize < MIN_FTYP_BOX_BYTES) return null
    val majorBrand = bytes.copyOfRange(firstBox.payloadStart, firstBox.payloadStart + 4).toString(Charsets.ISO_8859_1)
    if (majorBrand !in ALLOWED_STORY_VOICE_BRANDS) return null

    var offset = firstBox.boxEnd
    var boxesVisited = 1
    while (offset < bytes.size && boxesVisited < MAX_MP4_BOXES) {
        val header = readMp4BoxHeader(bytes, offset = offset, limit = bytes.size) ?: return null
        if (header.type == "moov") {
            return parseMoovDurationMs(bytes, header.payloadStart, header.boxEnd)
        }
        offset = header.boxEnd
        boxesVisited += 1
    }
    return null
}

private fun parseMoovDurationMs(bytes: ByteArray, start: Int, end: Int): Long? {
    var offset = start
    var childCount = 0
    var durationMs: Long? = null
    var hasAudioTrack = false
    var hasVideoTrack = false
    while (offset < end && childCount < MAX_MOOV_CHILD_BOXES) {
        val header = readMp4BoxHeader(bytes, offset = offset, limit = end) ?: return null
        when (header.type) {
            "mvhd" -> durationMs = parseMvhdDurationMs(bytes, header.payloadStart, header.boxEnd)
            "trak" -> {
                when (parseTrakHandlerType(bytes, header.payloadStart, header.boxEnd)) {
                    "soun" -> hasAudioTrack = true
                    "vide" -> hasVideoTrack = true
                }
            }
        }
        offset = header.boxEnd
        childCount += 1
    }
    if (!hasAudioTrack || hasVideoTrack) return null
    return durationMs
}

private fun parseTrakHandlerType(bytes: ByteArray, start: Int, end: Int): String? {
    var offset = start
    var childCount = 0
    while (offset < end && childCount < MAX_TRAK_CHILD_BOXES) {
        val header = readMp4BoxHeader(bytes, offset = offset, limit = end) ?: return null
        if (header.type == "mdia") {
            return parseMdiaHandlerType(bytes, header.payloadStart, header.boxEnd)
        }
        offset = header.boxEnd
        childCount += 1
    }
    return null
}

private fun parseMdiaHandlerType(bytes: ByteArray, start: Int, end: Int): String? {
    var offset = start
    var childCount = 0
    while (offset < end && childCount < MAX_MDIA_CHILD_BOXES) {
        val header = readMp4BoxHeader(bytes, offset = offset, limit = end) ?: return null
        if (header.type == "hdlr") {
            val payloadLength = header.boxEnd - header.payloadStart
            if (payloadLength < 12) return null
            return bytes.copyOfRange(header.payloadStart + 8, header.payloadStart + 12)
                .toString(Charsets.ISO_8859_1)
        }
        offset = header.boxEnd
        childCount += 1
    }
    return null
}

private fun parseMvhdDurationMs(bytes: ByteArray, start: Int, end: Int): Long? {
    val payloadLength = end - start
    if (payloadLength < 20) return null
    val version = bytes[start].toInt() and 0xFF
    val timescale: Long
    val duration: Long
    when (version) {
        0 -> {
            if (payloadLength < 20) return null
            timescale = readUInt32Be(bytes, start + 12)
            duration = readUInt32Be(bytes, start + 16)
        }
        1 -> {
            if (payloadLength < 32) return null
            timescale = readUInt32Be(bytes, start + 20)
            duration = readInt64Be(bytes, start + 24)
        }
        else -> return null
    }
    if (timescale <= 0L || duration <= 0L) return null
    val wholeSeconds = duration / timescale
    if (wholeSeconds > Long.MAX_VALUE / MAX_MS_PER_SECOND) return null
    val remainderTicks = duration % timescale
    val wholeMs = wholeSeconds * MAX_MS_PER_SECOND
    val remMs = (remainderTicks * MAX_MS_PER_SECOND) / timescale
    if (wholeMs > Long.MAX_VALUE - remMs) return null
    return wholeMs + remMs
}

private data class Mp4BoxHeader(
    val type: String,
    val boxSize: Long,
    val payloadStart: Int,
    val boxEnd: Int,
)

private fun readMp4BoxHeader(bytes: ByteArray, offset: Int, limit: Int): Mp4BoxHeader? {
    if (offset < 0 || limit - offset < 8) return null
    val rawSize = readUInt32Be(bytes, offset)
    val type = bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.ISO_8859_1)
    val headerSize: Int
    val boxSize: Long
    when (rawSize) {
        0L -> {
            headerSize = 8
            boxSize = (limit - offset).toLong()
        }
        1L -> {
            if (limit - offset < 16) return null
            headerSize = 16
            boxSize = readInt64Be(bytes, offset + 8)
            if (boxSize < 16L) return null
        }
        else -> {
            headerSize = 8
            boxSize = rawSize
            if (boxSize < 8L) return null
        }
    }
    val maxRemaining = (limit - offset).toLong()
    if (boxSize > maxRemaining) return null
    return Mp4BoxHeader(
        type = type,
        boxSize = boxSize,
        payloadStart = offset + headerSize,
        boxEnd = offset + boxSize.toInt(),
    )
}

private fun readUInt32Be(bytes: ByteArray, offset: Int): Long =
    ((bytes[offset].toLong() and 0xFFL) shl 24) or
        ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
        ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
        (bytes[offset + 3].toLong() and 0xFFL)

private fun readInt64Be(bytes: ByteArray, offset: Int): Long =
    ((bytes[offset].toLong() and 0xFFL) shl 56) or
        ((bytes[offset + 1].toLong() and 0xFFL) shl 48) or
        ((bytes[offset + 2].toLong() and 0xFFL) shl 40) or
        ((bytes[offset + 3].toLong() and 0xFFL) shl 32) or
        ((bytes[offset + 4].toLong() and 0xFFL) shl 24) or
        ((bytes[offset + 5].toLong() and 0xFFL) shl 16) or
        ((bytes[offset + 6].toLong() and 0xFFL) shl 8) or
        (bytes[offset + 7].toLong() and 0xFFL)

private fun writeBinaryAtomically(bytes: ByteArray, target: File) {
    var tempFile: File? = null
    try {
        val createdTempFile = File.createTempFile("${target.name}.", ".tmp", target.parentFile)
        tempFile = createdTempFile
        createdTempFile.writeBytes(bytes)
        require(createdTempFile.isFile && createdTempFile.length() == bytes.size.toLong()) { "语音保存失败" }
        require(!target.exists()) { "语音文件名冲突" }
        try {
            Files.move(createdTempFile.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(createdTempFile.toPath(), target.toPath())
        }
    } finally {
        tempFile?.takeIf { it.exists() }?.delete()
    }
}

private fun FileStorageService.safeStoryVoiceOwnerSegment(userId: String): String =
    userId.replace("/", "_").replace("\\", "_").replace("..", "_")
