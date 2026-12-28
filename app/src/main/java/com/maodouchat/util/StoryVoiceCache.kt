package com.maodouchat.util

import android.content.Context
import com.maodouchat.domain.conversation.StoryPolicy
import java.io.File
import java.security.MessageDigest

object StoryVoiceCache {
    private const val CACHE_DIR_NAME = "story_voice_cache"
    private const val VOICE_EXT = ".m4a"
    private const val TEMP_SUFFIX = ".tmp"

    fun cachedFile(context: Context, userId: String, voiceUrl: String): File? {
        val target = targetFile(context, userId, voiceUrl) ?: return null
        val size = target.length()
        return target.takeIf { it.isFile && size in 1L..StoryPolicy.MAX_VOICE_BYTES.toLong() }
    }

    fun targetFile(context: Context, userId: String, voiceUrl: String): File? {
        val cleanUser = userId.trim()
        val normalizedUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl) ?: return null
        if (cleanUser.isEmpty()) return null
        val dir = userCacheDir(context, cleanUser) ?: return null
        return File(dir, "${sha256Hex(normalizedUrl)}$VOICE_EXT")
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
        val downloadResult = downloader(target)
        if (downloadResult.isFailure) {
            runCatching { target.delete() }
            return Result.failure(downloadResult.exceptionOrNull() ?: IllegalStateException("download failed"))
        }
        val size = target.length()
        if (!target.isFile || size !in 1L..StoryPolicy.MAX_VOICE_BYTES.toLong()) {
            runCatching { target.delete() }
            return Result.failure(IllegalStateException("invalid downloaded story voice"))
        }
        return Result.success(target)
    }

    fun pruneForUser(context: Context, userId: String, activeVoiceUrls: Set<String>) {
        val cleanUser = userId.trim()
        if (cleanUser.isEmpty()) return
        val dir = userCacheDir(context, cleanUser) ?: return
        if (!dir.isDirectory) return
        val keepNames = activeVoiceUrls.mapNotNullTo(HashSet()) { url ->
            StoryPolicy.normalizeVoiceUrl(url)?.let { "${sha256Hex(it)}$VOICE_EXT" }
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
        val cleanUser = userId.trim()
        if (cleanUser.isEmpty()) return
        val dir = userCacheDir(context, cleanUser) ?: return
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
