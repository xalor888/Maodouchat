package com.maodouchat.server.service

import com.maodouchat.server.repository.StoryRepository
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

data class ValidatedStoryVideo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

data class SavedStoryVideo(
    val videoUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
)

data class StoryVideoMetadata(
    val videoUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
)

private val ALLOWED_STORY_VIDEO_BRANDS = setOf(
    "mp41",
    "mp42",
    "isom",
    "iso2",
    "iso4",
    "iso5",
    "iso6",
    "avc1",
    "M4V ",
    "3gp4",
    "3gp5",
)
private const val MAX_MP4_BOXES = 512
private const val MAX_MOOV_CHILD_BOXES = 128
private const val MAX_TRAK_CHILD_BOXES = 64
private const val MAX_MDIA_CHILD_BOXES = 64
private const val MIN_FTYP_BOX_BYTES = 16L
private const val MAX_MOOV_BYTES = 2_000_000L
private const val MAX_MS_PER_SECOND = 1_000L
private const val TKHD_V0_MIN_BYTES = 84
private const val TKHD_V1_MIN_BYTES = 96

fun FileStorageService.createTempStoryVideoFile(): File {
    val root = requireTypeRoot("stories")
    return File.createTempFile("story_video_upload_", ".tmp", root)
}

fun FileStorageService.validateStoryVideoFile(
    file: File,
    requestedDurationMs: Long = 0L,
): ValidatedStoryVideo {
    require(file.isFile) { "动态视频文件不存在" }
    val fileSize = file.length()
    require(fileSize in 1L..StoryRepository.MAX_VIDEO_BYTES.toLong()) { "动态视频文件过大" }
    if (requestedDurationMs != 0L && requestedDurationMs !in StoryRepository.MIN_VIDEO_DURATION_MS..StoryRepository.MAX_VIDEO_CONTAINER_DURATION_MS) {
        throw IllegalArgumentException("动态视频时长超出限制")
    }
    val parsed = parseMp4VideoMetadata(file)
        ?: throw IllegalArgumentException("仅支持有效的 MP4 视频文件")
    require(parsed.durationMs in StoryRepository.MIN_VIDEO_DURATION_MS..StoryRepository.MAX_VIDEO_CONTAINER_DURATION_MS) {
        "动态视频时长超出限制"
    }
    require(
        parsed.width in 1..StoryRepository.MAX_VIDEO_DIMENSION &&
            parsed.height in 1..StoryRepository.MAX_VIDEO_DIMENSION &&
            1L * parsed.width * parsed.height <= StoryRepository.MAX_VIDEO_PIXELS,
    ) {
        "动态视频分辨率超出限制"
    }
    return ValidatedStoryVideo(
        durationMs = parsed.durationMs.coerceAtMost(StoryRepository.MAX_VIDEO_DURATION_MS),
        width = parsed.width,
        height = parsed.height,
        sizeBytes = fileSize,
    )
}

fun FileStorageService.moveValidatedStoryVideo(
    tempFile: File,
    video: ValidatedStoryVideo,
    userId: String,
): SavedStoryVideo {
    val safeUserId = safeStoryVideoOwnerSegment(userId)
    val fileName = "story_video_${safeUserId}_${UUID.randomUUID().toString().take(8)}.mp4"
    require(fileName.matches(safeFilenamePattern)) { "用户标识无效" }
    val target = File(requireTypeRoot("stories"), fileName)
    try {
        require(tempFile.isFile && tempFile.length() == video.sizeBytes) { "视频保存失败" }
        require(!target.exists()) { "视频文件名冲突" }
        try {
            Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile.toPath(), target.toPath())
        }
    } finally {
        tempFile.takeIf { it.exists() }?.delete()
    }
    val videoUrl = "$baseUrl/api/files/story-video/$fileName"
    return SavedStoryVideo(
        videoUrl = videoUrl,
        filename = fileName,
        width = video.width,
        height = video.height,
        durationMs = video.durationMs,
        sizeBytes = target.length(),
    )
}

fun FileStorageService.resolveOwnedStoryVideoMetadata(url: String, userId: String): StoryVideoMetadata? {
    val prefix = "$baseUrl/api/files/story-video/"
    if (!url.startsWith(prefix)) return null
    val filename = url.removePrefix(prefix)
    if ('/' in filename || !isOwnedStoryVideoFilename(filename, userId)) return null
    val file = resolveFile("stories", filename)?.takeIf { it.isFile } ?: return null
    val fileLength = file.length()
    if (fileLength !in 1L..StoryRepository.MAX_VIDEO_BYTES.toLong()) return null
    val parsed = runCatching { parseMp4VideoMetadata(file) }.getOrNull() ?: return null
    if (parsed.durationMs !in StoryRepository.MIN_VIDEO_DURATION_MS..StoryRepository.MAX_VIDEO_CONTAINER_DURATION_MS) {
        return null
    }
    if (
        parsed.width !in 1..StoryRepository.MAX_VIDEO_DIMENSION ||
        parsed.height !in 1..StoryRepository.MAX_VIDEO_DIMENSION ||
        1L * parsed.width * parsed.height > StoryRepository.MAX_VIDEO_PIXELS
    ) {
        return null
    }
    return StoryVideoMetadata(
        videoUrl = "$prefix$filename",
        filename = filename,
        width = parsed.width,
        height = parsed.height,
        durationMs = parsed.durationMs.coerceAtMost(StoryRepository.MAX_VIDEO_DURATION_MS),
    )
}

internal fun FileStorageService.isOwnedStoryVideoFilename(filename: String, userId: String): Boolean {
    if (userId.isBlank() || !filename.matches(safeFilenamePattern)) return false
    val safeUserId = safeStoryVideoOwnerSegment(userId)
    val suffix = filename.removePrefix("story_video_${safeUserId}_")
    return suffix != filename && suffix.matches(randomVideoSuffixPattern)
}

internal fun FileStorageService.isStoryVideoFilename(filename: String): Boolean =
    filename.matches(safeFilenamePattern) &&
        filename.startsWith("story_video_") &&
        filename.substringAfterLast('_', "").matches(randomVideoSuffixPattern)

fun FileStorageService.listOwnedStoryVideoFiles(userId: String): List<String> {
    if (userId.isBlank()) return emptyList()
    return resolveTypeRoot("stories")?.listFiles().orEmpty()
        .filter { file -> file.isFile && isOwnedStoryVideoFilename(file.name, userId) }
        .map { it.name }
}

fun FileStorageService.listStaleStoryVideoFiles(olderThan: Long): List<String> =
    resolveTypeRoot("stories")?.listFiles().orEmpty()
        .filter { file -> file.isFile && file.lastModified() <= olderThan && isStoryVideoFilename(file.name) }
        .map { it.name }

fun FileStorageService.deleteStoryVideo(filename: String): Boolean {
    if (!isStoryVideoFilename(filename)) return false
    return runCatching { resolveFile("stories", filename)?.delete() == true }.getOrDefault(false)
}

fun FileStorageService.deleteStoryVideosForUser(userId: String): Int {
    if (userId.isBlank()) return 0
    return resolveTypeRoot("stories")?.listFiles().orEmpty().count { file ->
        file.isFile && isOwnedStoryVideoFilename(file.name, userId) && file.delete()
    }
}

internal data class ParsedMp4Video(
    val durationMs: Long,
    val width: Int,
    val height: Int,
)

private data class VideoBoxHeader(
    val type: String,
    val boxSize: Long,
    val payloadStart: Long,
    val boxEnd: Long,
)

private data class InMemBoxHeader(
    val type: String,
    val payloadStart: Int,
    val boxEnd: Int,
)

internal fun parseMp4VideoMetadata(file: File): ParsedMp4Video? {
    val fileLength = file.length()
    if (fileLength < MIN_FTYP_BOX_BYTES) return null
    RandomAccessFile(file, "r").use { raf ->
        val firstBox = readFileBoxHeader(raf, offset = 0L, limit = fileLength) ?: return null
        if (firstBox.type != "ftyp" || firstBox.boxSize < MIN_FTYP_BOX_BYTES) return null
        val brandBytes = ByteArray(4)
        raf.seek(firstBox.payloadStart)
        raf.readFully(brandBytes)
        val majorBrand = brandBytes.toString(Charsets.ISO_8859_1)
        if (majorBrand !in ALLOWED_STORY_VIDEO_BRANDS) return null

        var offset = firstBox.boxEnd
        var boxesVisited = 1
        while (offset < fileLength && boxesVisited < MAX_MP4_BOXES) {
            val header = readFileBoxHeader(raf, offset = offset, limit = fileLength) ?: return null
            if (header.type == "moov") {
                val payloadLength = header.boxEnd - header.payloadStart
                if (payloadLength !in 1L..MAX_MOOV_BYTES) return null
                val moovBytes = ByteArray(payloadLength.toInt())
                raf.seek(header.payloadStart)
                raf.readFully(moovBytes)
                return parseVideoMoov(moovBytes)
            }
            offset = header.boxEnd
            boxesVisited += 1
        }
        return null
    }
}

private fun readFileBoxHeader(raf: RandomAccessFile, offset: Long, limit: Long): VideoBoxHeader? {
    if (offset < 0L || limit - offset < 8L) return null
    raf.seek(offset)
    val rawSize = raf.readInt().toLong() and 0xFFFF_FFFFL
    val typeBytes = ByteArray(4)
    raf.readFully(typeBytes)
    val type = typeBytes.toString(Charsets.ISO_8859_1)
    val headerSize: Long
    val boxSize: Long
    when (rawSize) {
        0L -> {
            headerSize = 8L
            boxSize = limit - offset
        }
        1L -> {
            if (limit - offset < 16L) return null
            headerSize = 16L
            boxSize = raf.readLong()
            if (boxSize < 16L) return null
        }
        else -> {
            headerSize = 8L
            boxSize = rawSize
            if (boxSize < 8L) return null
        }
    }
    val maxRemaining = limit - offset
    if (boxSize > maxRemaining) return null
    return VideoBoxHeader(
        type = type,
        boxSize = boxSize,
        payloadStart = offset + headerSize,
        boxEnd = offset + boxSize,
    )
}

private fun parseVideoMoov(bytes: ByteArray): ParsedMp4Video? {
    var offset = 0
    var childCount = 0
    var durationMs: Long? = null
    var videoDimensions: Pair<Int, Int>? = null
    while (offset < bytes.size && childCount < MAX_MOOV_CHILD_BOXES) {
        val header = readInMemBoxHeader(bytes, offset = offset, limit = bytes.size) ?: return null
        when (header.type) {
            "mvhd" -> durationMs = parseVideoMvhdDurationMs(bytes, header.payloadStart, header.boxEnd)
            "trak" -> {
                val trackInfo = parseVideoTrak(bytes, header.payloadStart, header.boxEnd)
                if (trackInfo != null && videoDimensions == null) {
                    videoDimensions = trackInfo
                }
            }
        }
        offset = header.boxEnd
        childCount += 1
    }
    val resolvedDuration = durationMs ?: return null
    val resolvedDims = videoDimensions ?: return null
    return ParsedMp4Video(
        durationMs = resolvedDuration,
        width = resolvedDims.first,
        height = resolvedDims.second,
    )
}

private fun parseVideoTrak(bytes: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
    var offset = start
    var childCount = 0
    var handlerType: String? = null
    var dimensions: Pair<Int, Int>? = null
    while (offset < end && childCount < MAX_TRAK_CHILD_BOXES) {
        val header = readInMemBoxHeader(bytes, offset = offset, limit = end) ?: return null
        when (header.type) {
            "tkhd" -> dimensions = parseTkhdDisplayDimensions(bytes, header.payloadStart, header.boxEnd)
            "mdia" -> handlerType = parseVideoMdiaHandlerType(bytes, header.payloadStart, header.boxEnd)
        }
        offset = header.boxEnd
        childCount += 1
    }
    if (handlerType != "vide") return null
    val dims = dimensions ?: return null
    return dims.takeIf { it.first > 0 && it.second > 0 }
}

private fun parseTkhdDisplayDimensions(bytes: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
    val payloadLength = end - start
    if (payloadLength < 1) return null
    val version = bytes[start].toInt() and 0xFF
    val matrixOffset: Int
    val widthOffset: Int
    val heightOffset: Int
    when (version) {
        0 -> {
            if (payloadLength < TKHD_V0_MIN_BYTES) return null
            matrixOffset = start + 40
            widthOffset = start + 76
            heightOffset = start + 80
        }
        1 -> {
            if (payloadLength < TKHD_V1_MIN_BYTES) return null
            matrixOffset = start + 52
            widthOffset = start + 88
            heightOffset = start + 92
        }
        else -> return null
    }
    val rawWidth = (readUInt32Be(bytes, widthOffset) ushr 16).toInt()
    val rawHeight = (readUInt32Be(bytes, heightOffset) ushr 16).toInt()
    if (rawWidth <= 0 || rawHeight <= 0) return null
    val matrixA = readUInt32Be(bytes, matrixOffset)
    val matrixB = readUInt32Be(bytes, matrixOffset + 4)
    val matrixC = readUInt32Be(bytes, matrixOffset + 12)
    val matrixD = readUInt32Be(bytes, matrixOffset + 16)
    val rotatedQuarterTurn = matrixA == 0L && matrixD == 0L && matrixB != 0L && matrixC != 0L
    return if (rotatedQuarterTurn) rawHeight to rawWidth else rawWidth to rawHeight
}

private fun parseVideoMdiaHandlerType(bytes: ByteArray, start: Int, end: Int): String? {
    var offset = start
    var childCount = 0
    while (offset < end && childCount < MAX_MDIA_CHILD_BOXES) {
        val header = readInMemBoxHeader(bytes, offset = offset, limit = end) ?: return null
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

private fun parseVideoMvhdDurationMs(bytes: ByteArray, start: Int, end: Int): Long? {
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

private fun readInMemBoxHeader(bytes: ByteArray, offset: Int, limit: Int): InMemBoxHeader? {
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
    return InMemBoxHeader(
        type = type,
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

private fun FileStorageService.safeStoryVideoOwnerSegment(userId: String): String =
    userId.replace("/", "_").replace("\\", "_").replace("..", "_")
