package com.maodouchat.util

import android.content.Context
import com.maodouchat.domain.conversation.StoryPolicy
import kotlinx.coroutines.CancellationException
import java.io.File
import java.security.MessageDigest

object StoryVoiceCache {
    private const val CACHE_DIR_NAME = "story_voice_cache"
    private const val VOICE_EXT = ".m4a"
    private const val TEMP_SUFFIX = ".tmp"
    private val MAX_VOICE_BYTES = StoryPolicy.MAX_VOICE_BYTES.toLong()

    fun cachedFile(context: Context, userId: String, voiceUrl: String): File? {
        val target = targetFile(context, userId, voiceUrl) ?: return null
        return target.takeIf(::isValidVoiceFile)
    }

    fun targetFile(context: Context, userId: String, voiceUrl: String): File? {
        val normalizedUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl) ?: return null
        val dir = resolvedUserCacheDir(context, userId) ?: return null
        return File(dir, cacheFileName(normalizedUrl))
    }

    suspend fun loadOrDownload(
        context: Context,
        userId: String,
        voiceUrl: String,
        downloader: suspend (File) -> Result<Unit>,
    ): Result<File> {
        val existing = cachedFile(context, userId, voiceUrl)
        if (existing != null) return Result.success(existing)
        val target = targetFile(context, userId, voiceUrl)
            ?: return Result.failure(IllegalArgumentException("invalid story voice target"))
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
        if (!isValidVoiceFile(target)) {
            runCatching { target.delete() }
            return Result.failure(IllegalStateException("invalid downloaded story voice"))
        }
        return Result.success(target)
    }

    fun pruneForUser(context: Context, userId: String, activeVoiceUrls: Set<String>) {
        val dir = resolvedUserCacheDir(context, userId) ?: return
        if (!dir.isDirectory) return
        val keepNames = activeVoiceUrls.mapNotNullTo(HashSet()) { url ->
            StoryPolicy.normalizeVoiceUrl(url)?.let(::cacheFileName)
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

    fun deleteTempRecording(context: Context, path: String?) {
        val cleanPath = path?.trim().orEmpty()
        if (cleanPath.isEmpty()) return
        runCatching {
            val cacheRoot = context.cacheDir.canonicalFile
            val candidate = File(cleanPath).canonicalFile
            if (candidate.startsWith(cacheRoot) && candidate.isFile) {
                candidate.delete()
            }
        }
    }

    private fun isValidVoiceFile(file: File): Boolean =
        file.isFile && file.length() in 1L..MAX_VOICE_BYTES

    private fun cacheFileName(normalizedUrl: String): String =
        "${sha256Hex(normalizedUrl)}$VOICE_EXT"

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
