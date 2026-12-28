package com.maodouchat.util

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryValidationError
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class StoryVideoLocalMetadata(
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
)

class StoryVideoDraftException(val error: StoryValidationError, message: String) : IllegalArgumentException(message)

object StoryVideoCache {
    private const val CACHE_DIR_NAME = "story_video_cache"
    private const val VIDEO_EXT = ".mp4"
    private const val TEMP_SUFFIX = ".tmp"
    private const val UPLOAD_TEMP_PREFIX = "story_video_upload_"
    private val MAX_VIDEO_BYTES = StoryPolicy.MAX_VIDEO_BYTES.toLong()

    fun cachedFile(context: Context, userId: String, videoUrl: String): File? {
        val target = targetFile(context, userId, videoUrl) ?: return null
        return target.takeIf(::isValidVideoFile)
    }

    fun targetFile(context: Context, userId: String, videoUrl: String): File? {
        val normalizedUrl = StoryPolicy.normalizeVideoUrl(videoUrl) ?: return null
        val dir = resolvedUserCacheDir(context, userId) ?: return null
        return File(dir, cacheFileName(normalizedUrl))
    }

    suspend fun loadOrDownload(
        context: Context,
        userId: String,
        videoUrl: String,
        downloader: suspend (File) -> Result<Unit>,
    ): Result<File> {
        val existing = cachedFile(context, userId, videoUrl)
        if (existing != null) return Result.success(existing)
        val target = targetFile(context, userId, videoUrl)
            ?: return Result.failure(IllegalArgumentException("invalid story video target"))
        val downloadResult = try {
            downloader(target)
        } catch (cancelled: CancellationException) {
            runCatching { target.delete() }
            throw cancelled
        }
        if (downloadResult.isFailure) {
            runCatching { target.delete() }
            return Result.failure(downloadResult.exceptionOrNull() ?: IllegalStateException("download failed"))
        }
        if (!isValidVideoFile(target)) {
            runCatching { target.delete() }
            return Result.failure(IllegalStateException("invalid downloaded story video"))
        }
        return Result.success(target)
    }

    fun copyUriToTempFile(context: Context, uri: Uri): Result<File> {
        var tempFile: File? = null
        return try {
            val resolver = context.contentResolver
            val declaredLength = runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull() ?: -1L
            if (declaredLength > MAX_VIDEO_BYTES) {
                return Result.failure(StoryVideoDraftException(StoryValidationError.VIDEO_TOO_LARGE, "story video too large"))
            }
            val input = resolver.openInputStream(uri)
                ?: return Result.failure(StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "story video unreadable"))
            val created = File.createTempFile(UPLOAD_TEMP_PREFIX, VIDEO_EXT, context.cacheDir)
            tempFile = created
            var total = 0L
            input.use { stream ->
                FileOutputStream(created).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_VIDEO_BYTES) {
                            throw StoryVideoDraftException(StoryValidationError.VIDEO_TOO_LARGE, "story video too large")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (total <= 0L) {
                throw StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "story video empty")
            }
            Result.success(created)
        } catch (cancelled: CancellationException) {
            tempFile?.let { runCatching { it.delete() } }
            throw cancelled
        } catch (draftError: StoryVideoDraftException) {
            tempFile?.let { runCatching { it.delete() } }
            Result.failure(draftError)
        } catch (_: Exception) {
            tempFile?.let { runCatching { it.delete() } }
            Result.failure(StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "story video copy failed"))
        }
    }

    fun inspectUri(context: Context, uri: Uri): Result<StoryVideoLocalMetadata> {
        val retriever = MediaMetadataRetriever()
        return try {
            val declaredLength = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull() ?: -1L
            if (declaredLength > MAX_VIDEO_BYTES) {
                return Result.failure(StoryVideoDraftException(StoryValidationError.VIDEO_TOO_LARGE, "story video too large"))
            }
            retriever.setDataSource(context, uri)
            extractMetadata(retriever, sizeBytes = declaredLength.coerceAtLeast(0L))
        } catch (draftError: StoryVideoDraftException) {
            Result.failure(draftError)
        } catch (_: Exception) {
            Result.failure(StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "invalid story video"))
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun readVideoMetadata(file: File): Result<StoryVideoLocalMetadata> {
        if (!isValidVideoFile(file)) {
            val error = if (file.isFile && file.length() > MAX_VIDEO_BYTES) {
                StoryValidationError.VIDEO_TOO_LARGE
            } else {
                StoryValidationError.INVALID_VIDEO
            }
            return Result.failure(StoryVideoDraftException(error, "invalid story video file"))
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            extractMetadata(retriever, sizeBytes = file.length())
        } catch (draftError: StoryVideoDraftException) {
            Result.failure(draftError)
        } catch (_: Exception) {
            Result.failure(StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "invalid story video"))
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractMetadata(
        retriever: MediaMetadataRetriever,
        sizeBytes: Long,
    ): Result<StoryVideoLocalMetadata> {
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: return Result.failure(StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "missing duration"))
        if (durationMs < StoryPolicy.MIN_VIDEO_DURATION_MS) {
            return Result.failure(StoryVideoDraftException(StoryValidationError.VIDEO_TOO_SHORT, "video too short"))
        }
        if (durationMs > StoryPolicy.MAX_VIDEO_DURATION_MS) {
            return Result.failure(StoryVideoDraftException(StoryValidationError.VIDEO_TOO_LONG, "video too long"))
        }
        val rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val rotatedQuarter = rotation == 90 || rotation == 270
        val width = if (rotatedQuarter) rawHeight else rawWidth
        val height = if (rotatedQuarter) rawWidth else rawHeight
        if (
            width !in 1..StoryPolicy.MAX_VIDEO_DIMENSION ||
            height !in 1..StoryPolicy.MAX_VIDEO_DIMENSION ||
            1L * width * height > StoryPolicy.MAX_VIDEO_PIXELS
        ) {
            return Result.failure(StoryVideoDraftException(StoryValidationError.INVALID_VIDEO, "invalid video dimensions"))
        }
        return Result.success(
            StoryVideoLocalMetadata(
                sizeBytes = sizeBytes,
                durationMs = durationMs,
                width = width,
                height = height,
            ),
        )
    }

    fun pruneForUser(context: Context, userId: String, activeVideoUrls: Set<String>) {
        val dir = resolvedUserCacheDir(context, userId) ?: return
        if (!dir.isDirectory) return
        val keepNames = activeVideoUrls.mapNotNullTo(HashSet()) { url ->
            StoryPolicy.normalizeVideoUrl(url)?.let(::cacheFileName)
        }
        dir.listFiles().orEmpty().forEach { file ->
            if (!file.isFile) return@forEach
            if (file.name.endsWith(TEMP_SUFFIX) || file.name !in keepNames) {
                runCatching { file.delete() }
            }
        }
        if (dir.listFiles().isNullOrEmpty()) {
            runCatching { dir.delete() }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        val dir = resolvedUserCacheDir(context, userId) ?: return
        if (dir.exists()) {
            runCatching { dir.deleteRecursively() }
        }
    }

    fun deleteTempFile(context: Context, file: File?) {
        if (file == null) return
        runCatching {
            val cacheRoot = context.cacheDir.canonicalFile
            val candidate = file.canonicalFile
            if (candidate.startsWith(cacheRoot) && candidate.isFile) {
                candidate.delete()
            }
        }
    }

    private fun isValidVideoFile(file: File): Boolean =
        file.isFile && file.length() in 1L..MAX_VIDEO_BYTES

    private fun cacheFileName(normalizedUrl: String): String =
        "${sha256Hex(normalizedUrl)}$VIDEO_EXT"

    private fun resolvedUserCacheDir(context: Context, userId: String): File? {
        val cleanUser = userId.trim()
        if (cleanUser.isEmpty()) return null
        return userCacheDir(context, cleanUser)
    }

    private fun userCacheDir(context: Context, userId: String): File? = runCatching {
        val root = File(context.cacheDir, CACHE_DIR_NAME).canonicalFile
        val scoped = File(root, sha256Hex(userId)).canonicalFile
        scoped.takeIf { it.parentFile == root }
    }.getOrNull()

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val hex = CharArray(digest.size * 2)
        val digits = "0123456789abcdef"
        for (index in digest.indices) {
            val byte = digest[index].toInt() and 0xFF
            hex[index * 2] = digits[byte ushr 4]
            hex[index * 2 + 1] = digits[byte and 0x0F]
        }
        return String(hex)
    }
}
