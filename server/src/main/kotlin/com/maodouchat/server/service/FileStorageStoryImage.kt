package com.maodouchat.server.service

import com.maodouchat.server.config.ServerConfig
import java.awt.image.BufferedImage
import java.io.File
import java.util.UUID
import javax.imageio.ImageIO

data class SavedStoryImage(
    val imageUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

data class StoryImageMetadata(
    val imageUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
)

fun FileStorageService.decodeValidatedStoryImage(base64Data: String): BufferedImage {
    require(base64Data.length <= ServerConfig.maxBase64ImageChars) { "动态图片过大" }
    return decodeValidatedImage(base64Data, "动态图片")
}

fun FileStorageService.saveDecodedStoryImage(image: BufferedImage, userId: String): SavedStoryImage {
    val safeUserId = safeStoryOwnerSegment(userId)
    val fileName = "story_${safeUserId}_${UUID.randomUUID().toString().take(8)}.jpg"
    require(fileName.matches(safeFilenamePattern)) { "用户标识无效" }
    val width = image.width
    val height = image.height
    val file = File(requireTypeRoot("stories"), fileName)
    writeJpeg(image, file)
    val imageUrl = "$baseUrl/api/files/story-image/$fileName"
    return SavedStoryImage(
        imageUrl = imageUrl,
        filename = fileName,
        width = width,
        height = height,
        sizeBytes = file.length(),
    )
}

fun FileStorageService.saveStoryImage(base64Data: String, userId: String): SavedStoryImage {
    val image = decodeValidatedStoryImage(base64Data)
    return saveDecodedStoryImage(image, userId)
}

fun FileStorageService.resolveOwnedStoryImageMetadata(url: String, userId: String): StoryImageMetadata? {
    val prefix = "$baseUrl/api/files/story-image/"
    if (!url.startsWith(prefix)) return null
    val filename = url.removePrefix(prefix)
    if ('/' in filename || !isOwnedStoryImageFilename(filename, userId)) return null
    val file = resolveFile("stories", filename)?.takeIf { it.isFile } ?: return null
    val dimensions = readStoryImageDimensions(file) ?: return null
    return StoryImageMetadata(
        imageUrl = "$prefix$filename",
        filename = filename,
        width = dimensions.first,
        height = dimensions.second,
    )
}

internal fun FileStorageService.isOwnedStoryImageFilename(filename: String, userId: String): Boolean {
    if (userId.isBlank() || !filename.matches(safeFilenamePattern)) return false
    val safeUserId = safeStoryOwnerSegment(userId)
    val suffix = filename.removePrefix("story_${safeUserId}_")
    return suffix != filename && suffix.matches(randomImageSuffixPattern)
}

internal fun FileStorageService.isStoryImageFilename(filename: String): Boolean =
    filename.matches(safeFilenamePattern) && filename.startsWith("story_") &&
        filename.substringAfterLast('_', "").matches(randomImageSuffixPattern)

fun FileStorageService.listOwnedStoryImageFiles(userId: String): List<String> {
    if (userId.isBlank()) return emptyList()
    return resolveTypeRoot("stories")?.listFiles().orEmpty()
        .filter { file -> file.isFile && isOwnedStoryImageFilename(file.name, userId) }
        .map { it.name }
}

fun FileStorageService.listStaleStoryImageFiles(olderThan: Long): List<String> =
    resolveTypeRoot("stories")?.listFiles().orEmpty()
        .filter { file -> file.isFile && file.lastModified() <= olderThan && isStoryImageFilename(file.name) }
        .map { it.name }

fun FileStorageService.deleteStoryImage(filename: String): Boolean {
    if (!isStoryImageFilename(filename)) return false
    return runCatching { resolveFile("stories", filename)?.delete() == true }.getOrDefault(false)
}

fun FileStorageService.deleteStoryImagesForUser(userId: String): Int {
    if (userId.isBlank()) return 0
    return resolveTypeRoot("stories")?.listFiles().orEmpty().count { file ->
        file.isFile && isOwnedStoryImageFilename(file.name, userId) && file.delete()
    }
}

private fun FileStorageService.safeStoryOwnerSegment(userId: String): String =
    userId.replace("/", "_").replace("\\", "_").replace("..", "_")

private fun FileStorageService.readStoryImageDimensions(file: File): Pair<Int, Int>? = runCatching {
    val maxDim = ServerConfig.maxImageDimension
    val stream = ImageIO.createImageInputStream(file) ?: return null
    stream.use { iis ->
        val readers = ImageIO.getImageReaders(iis)
        if (!readers.hasNext()) return null
        val reader = readers.next()
        reader.input = iis
        try {
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width !in 1..maxDim || height !in 1..maxDim) return null
            if (1L * width * height > MAX_IMAGE_PIXELS) return null
            width to height
        } finally {
            reader.dispose()
        }
    }
}.getOrNull()
