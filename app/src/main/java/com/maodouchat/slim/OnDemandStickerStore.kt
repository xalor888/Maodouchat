package com.maodouchat.slim

import android.content.Context
import android.util.Log
import com.maodouchat.R
import com.maodouchat.domain.messaging.PackLock
import com.maodouchat.domain.messaging.RemotePack
import com.maodouchat.domain.messaging.RemoteSticker
import com.maodouchat.domain.messaging.StickerFilePolicy
import com.maodouchat.domain.messaging.StickerManifestPolicy
import com.maodouchat.domain.messaging.StickerNamePolicy
import com.maodouchat.domain.messaging.StickerPackDownloadResult
import com.maodouchat.domain.messaging.StickerPackLocalInfo
import com.maodouchat.domain.messaging.StickerStoreItem
import com.maodouchat.domain.messaging.StickerStorePolicy
import com.maodouchat.domain.messaging.StickerStoreSummary
import com.maodouchat.network.ApiConfig
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * 按需贴纸包存储（B1 区块 · 包体瘦身与构建基线，2026-08-01）。
 *
 * 目标：贴纸包不再全部内置进 APK，改为从自有服务器按需拉取并缓存到应用私有目录。
 * - 从 `ApiConfig.BASE_URL/api/stickers/manifest.json` 拉取贴纸包清单；
 * - 按需下载贴纸文件到 `filesDir/stickers/<packId>/`（落盘前校验 SHA-256，下载走临时文件+原子重命名）；
 * - LRU 淘汰：超出包数上限或总字节上限时，按最近访问时间淘汰最久未用的包；
 * - 提供 `getSticker(name)`：本地已缓存直接返回，未缓存则查清单并下载后返回；
 * - 内置贴纸裁剪为最小集合：仅保留 1 包「基础表情」（纯 emoji 文本，不占二进制体积）。
 *
 * 既有 `StickerCatalog`（emoji 文本贴纸）为业务功能文件，按 B1 冲突红线未改动；
 * 本存储面向后续图片型贴纸包（PNG/WebP），二者互不冲突。
 *
 * 服务端清单约定（详见 docs/size-baseline.md）：
 * ```
 * GET /api/stickers/manifest.json
 * {
 *   "version": 1,
 *   "packs": [
 *     {
 *       "id": "cute",
 *       "stickers": [
 *         { "name": "cat01.webp", "url": "/static/stickers/cute/cat01.webp", "sha256": "..." }
 *       ]
 *     }
 *   ]
 * }
 * ```
 * `url` 可为相对路径（相对 `ApiConfig.BASE_URL`）。清单获取失败时静默回退到内置基础表情，不影响聊天功能。
 */
object OnDemandStickerStore {

    private const val TAG = "OnDemandStickerStore"
    private const val MANIFEST_ROUTE = "/api/stickers/manifest.json"
    private const val DIR_NAME = "stickers"
    private const val MAX_PACKS = 6
    private const val MAX_TOTAL_BYTES = 24L * 1024L * 1024L
    private const val MANIFEST_TTL_MS = 10 * 60 * 1000L
    private const val MAX_MANIFEST_BYTES = 1_048_576
    /** 单个贴纸文件最大字节数（2MB）：防异常贴纸源磁盘耗尽。 */
    private const val MAX_STICKER_FILE_BYTES = 2L * 1024L * 1024L

    /** 内置最小集合：1 包「基础表情」（纯 emoji，无需下载）。 */
    const val BUILT_IN_PACK_ID = "basic"

    /** 内置基础表情集合（最小集合，保留 1 包即可覆盖日常高频表情）。 */
    val BUILT_IN_BASIC_STICKERS: List<String> = listOf(
        "😀", "😂", "😍", "😭", "😡", "😴", "🤔", "😎",
        "👍", "👎", "👏", "🙏", "💪", "🤝", "👋", "🫶",
        "❤️", "💔", "🎉", "🎊", "🔥", "💯", "⭐", "✨",
    )

    private val httpClient by lazy {
        com.maodouchat.network.HttpClients.mediaDownload()
    }

    private val packLocks = ConcurrentHashMap<String, PackLock>()

    @Volatile
    private var cachedManifest: List<RemotePack> = emptyList()

    @Volatile
    private var manifestFetchedAtMs: Long = 0L

    /** 内置基础表情是否可用（离线回退，始终 true）。 */
    fun isBuiltIn(name: String): Boolean = name in BUILT_IN_BASIC_STICKERS

    /** 内置基础表情包（最小集合）。 */
    fun builtInBasicPack(): List<String> = BUILT_IN_BASIC_STICKERS

    /** 贴纸包根目录。 */
    fun stickerRoot(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    /** 某个贴纸包的本地目录。 */
    fun packDir(context: Context, packId: String): File =
        File(stickerRoot(context), StickerNamePolicy.sanitizePackId(packId)).apply { mkdirs() }

    /** 某个贴纸文件的本地路径（未检查是否存在）。 */
    fun localStickerFile(context: Context, packId: String, name: String): File =
        File(packDir(context, packId), StickerNamePolicy.sanitizeFileName(name))

    /** 当前内存中缓存的远程贴纸包清单快照。 */
    fun cachedManifestPacks(): List<RemotePack> = cachedManifest

    private fun existingPackDir(context: Context, packId: String): File? {
        val safeId = StickerNamePolicy.sanitizePackId(packId)
        if (safeId.isEmpty()) return null
        return File(File(context.filesDir, DIR_NAME), safeId)
    }

    private suspend fun <T> withPackLock(safeId: String, block: suspend () -> T): T {
        val lock = packLocks.compute(safeId) { _, existing ->
            (existing ?: PackLock()).also { it.users++ }
        }!!
        return try {
            lock.mutex.withLock { block() }
        } finally {
            packLocks.computeIfPresent(safeId) { _, current ->
                if (current === lock) {
                    if (current.users > 1) {
                        current.users--
                        current
                    } else {
                        null
                    }
                } else {
                    current
                }
            }
        }
    }

    /** 读取指定贴纸包的本地校验状态与占用字节（仅在 IO 线程执行，不创建空目录）。 */
    suspend fun packLocalInfo(context: Context, pack: RemotePack): StickerPackLocalInfo = withContext(Dispatchers.IO) {
        val dir = existingPackDir(context, pack.id)
        val verifiedSizes = if (dir != null && dir.isDirectory) {
            buildMap {
                for (sticker in pack.stickers) {
                    val fileName = StickerNamePolicy.sanitizeFileName(sticker.name)
                    if (fileName.isEmpty() || containsKey(fileName)) continue
                    val candidate = File(dir, fileName)
                    if (StickerFilePolicy.isCurrent(candidate, sticker.sha256)) {
                        put(fileName, candidate.length())
                    }
                }
            }
        } else {
            emptyMap()
        }
        StickerStorePolicy.computeLocalInfo(pack, verifiedSizes)
    }

    /** 批量计算贴纸商店条目及各自本地安装状态。 */
    suspend fun loadStoreItems(context: Context, packs: List<RemotePack>): List<StickerStoreItem> =
        withContext(Dispatchers.IO) {
            packs.map { pack -> StickerStoreItem(pack = pack, local = packLocalInfo(context, pack)) }
        }

    /** 统计贴纸缓存目录当前占用的包数与总字节（含已不在清单内的残留目录）。 */
    suspend fun totalCacheStats(context: Context): StickerStoreSummary = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, DIR_NAME)
        val packSizes = if (root.isDirectory) {
            root.listFiles { f -> f.isDirectory }
                ?.associate { dir ->
                    dir.name to (dir.listFiles { f -> f.isFile }?.sumOf { it.length() } ?: 0L)
                }
                .orEmpty()
        } else {
            emptyMap()
        }
        StickerStorePolicy.summarizeDiskCache(
            packSizesBytes = packSizes,
            maxPacks = MAX_PACKS,
            maxTotalBytes = MAX_TOTAL_BYTES,
        )
    }

    /** 移除指定远程贴纸包的本地缓存（与下载共用包级互斥锁）。 */
    suspend fun removePack(context: Context, packId: String): Boolean = withContext(Dispatchers.IO) {
        val safeId = StickerNamePolicy.sanitizePackId(packId)
        if (safeId.isEmpty()) return@withContext false
        withPackLock(safeId) {
            val dir = existingPackDir(context, safeId) ?: return@withPackLock false
            if (!dir.exists()) return@withPackLock true
            dir.deleteRecursively()
        }
    }

    /** 清理全部远程贴纸缓存目录。 */
    suspend fun clearAllCachedPacks(context: Context): Boolean = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, DIR_NAME)
        if (!root.isDirectory) return@withContext true
        val dirs = root.listFiles { f -> f.isDirectory }?.toList().orEmpty()
        var allRemoved = true
        for (dir in dirs) {
            if (!removePack(context, dir.name)) {
                allRemoved = false
            }
        }
        allRemoved
    }

    /**
     * 按需取贴纸文件：
     * 1) 本地缓存命中（限定所属包目录，避免跨包同名文件误取）直接返回；
     * 2) 未命中且清单可用则下载所在包后返回；
     * 3) 均不可用返回 null（调用方回退到内置基础表情）。
     * 命中时若清单提供 sha256 则校验，不匹配视为未命中（重新下载）。
     */
    suspend fun getSticker(context: Context, name: String): File? {
        val fileName = StickerNamePolicy.sanitizeFileName(name)
        if (fileName.isEmpty()) return null
        val pack = StickerManifestPolicy.findPackContaining(cachedManifest, fileName)
        if (pack != null) {
            val expected = pack.stickers.firstOrNull { StickerNamePolicy.sanitizeFileName(it.name) == fileName } ?: return null
            val local = File(packDir(context, pack.id), fileName)
            if (StickerFilePolicy.isCurrent(local, expected.sha256)) {
                // 命中路径 touch，evict 按目录 mtime 淘汰，命中不 touch 会把
                // 最常用的包排在最旧位置最先淘汰，与 LRU 目标相反（只有下载才更新 mtime）
                touch(context, pack.id)
                return local
            }
            val result = ensurePack(context, pack.id)
            if (result.downloaded > 0 || result.failed == 0) {
                val after = File(packDir(context, pack.id), fileName)
                if (StickerFilePolicy.isCurrent(after, expected.sha256)) {
                    return after
                }
                return null
            }
            return null
        }
        // 远程贴纸必须由清单定位并校验 SHA-256；清单不可用/未收录时由调用方回退内置表情。
        return null
    }

    /** 刷新贴纸包清单（带 TTL 与内存缓存，失败静默保留旧清单）。 */
    suspend fun refreshManifest(context: Context): Result<List<String>> =
        refreshManifestPacks(context).map { packs -> packs.map { it.id } }

    /** 刷新并返回完整贴纸包清单（含商店可选元数据）；合法空清单按成功返回。 */
    suspend fun refreshManifestPacks(
        context: Context,
        forceRefresh: Boolean = false,
    ): Result<List<RemotePack>> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedManifest.isNotEmpty() && now - manifestFetchedAtMs < MANIFEST_TTL_MS) {
            return@withContext Result.success(cachedManifest)
        }
        runCatching {
            val request = Request.Builder()
                .url("${ApiConfig.BASE_URL}$MANIFEST_ROUTE")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("manifest HTTP ${response.code}")
                val body = response.body?.string().orEmpty()
                if (body.length > MAX_MANIFEST_BYTES) throw IllegalStateException("manifest too large")
                val parsed = StickerManifestPolicy.parseManifest(body, ApiConfig.BASE_URL)
                cachedManifest = parsed
                manifestFetchedAtMs = now
                parsed
            }
        }
    }

    /**
     * 确保某贴纸包已下载（存在且非空则跳过；否则拉取包内全部贴纸文件）。
     * 下载后执行 LRU 淘汰，返回统计与状态文案。
     */
    suspend fun ensurePack(context: Context, packId: String): StickerPackDownloadResult = withContext(Dispatchers.IO) {
        val safeId = StickerNamePolicy.sanitizePackId(packId)
        if (safeId.isEmpty()) {
            return@withContext StickerPackDownloadResult(
                packId, 0, 0, context.getString(R.string.sticker_store_download_failed)
            )
        }
        val pack = (if (cachedManifest.isNotEmpty()) cachedManifest
            else runCatching { StickerManifestPolicy.parseManifest(fetchManifestRaw(), ApiConfig.BASE_URL) }.getOrDefault(emptyList()))
            .firstOrNull { it.id == safeId }
        if (pack == null) {
            Log.w(TAG, "ensurePack: 清单中无此包 $safeId")
            return@withContext StickerPackDownloadResult(
                safeId, 0, 0, context.getString(R.string.sticker_store_download_failed)
            )
        }

        val dir = packDir(context, safeId)
        val existing = dir.listFiles { f -> f.isFile }?.toSet().orEmpty()
        if (pack.stickers.all { s ->
                existing.any { file ->
                    file.name == StickerNamePolicy.sanitizeFileName(s.name) && StickerFilePolicy.isCurrent(file, s.sha256)
                }
            } &&
            pack.stickers.isNotEmpty()
        ) {
            touch(context, safeId)
            return@withContext StickerPackDownloadResult(
                safeId, 0, 0, context.getString(R.string.sticker_store_downloaded)
            )
        }

        // 整个下载+淘汰流程按包加锁（并发 getSticker / 手动下载不再互相覆盖 .part）
        withPackLock(safeId) {
            downloadPackLocked(context, safeId, pack)
        }
    }

    private suspend fun downloadPackLocked(
        context: Context,
        safeId: String,
        pack: RemotePack
    ): StickerPackDownloadResult = withContext(Dispatchers.IO) {
        var downloaded = 0
        var failed = 0
        for (sticker in pack.stickers) {
            val target = localStickerFile(context, safeId, sticker.name)
            if (StickerFilePolicy.isCurrent(target, sticker.sha256)) {
                downloaded++
                continue
            } else if (target.isFile || target.exists()) {
                target.delete()
            }
            if (downloadFile(sticker.url, target, sticker.sha256)) downloaded++ else failed++
        }
        evict(context)
        val message = if (failed == 0) {
            context.getString(R.string.sticker_store_downloaded)
        } else if (downloaded > 0) {
            context.resources.getQuantityString(R.plurals.sticker_store_partial, downloaded, downloaded, failed)
        } else {
            context.getString(R.string.sticker_store_download_failed)
        }
        StickerPackDownloadResult(safeId, downloaded, failed, message)
    }

    /**
     * LRU 淘汰：包总数超过 [MAX_PACKS] 或总字节数超过 [MAX_TOTAL_BYTES] 时，
     * 按目录最近访问时间（lastModified）淘汰最久未用的包。
     */
    fun evict(context: Context, maxPacks: Int = MAX_PACKS, maxTotalBytes: Long = MAX_TOTAL_BYTES) {
        val root = stickerRoot(context)
        val dirs = root.listFiles { f -> f.isDirectory }?.toList().orEmpty()
        var total = dirs.sumOf { dir -> dir.listFiles()?.sumOf { it.length() } ?: 0L }
        val byAge = dirs.sortedBy { it.lastModified() } // 旧 → 新
        var removable = byAge.toMutableList()
        while (removable.size > maxPacks || total > maxTotalBytes) {
            val oldest = removable.removeFirstOrNull() ?: break
            val size = oldest.listFiles()?.sumOf { it.length() } ?: 0L
            oldest.deleteRecursively()
            total -= size
        }
    }

    /** 记录包最近使用时间（LRU 依据）。 */
    fun touch(context: Context, packId: String) {
        val dir = packDir(context, StickerNamePolicy.sanitizePackId(packId))
        if (dir.isDirectory) dir.setLastModified(System.currentTimeMillis())
    }

    // ---- 内部实现 ----

    private fun fetchManifestRaw(): String {
        val request = Request.Builder()
            .url("${ApiConfig.BASE_URL}$MANIFEST_ROUTE")
            .get()
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("manifest HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            if (body.length > MAX_MANIFEST_BYTES) throw IllegalStateException("manifest too large")
            body
        }
    }

    private fun downloadFile(url: String, target: File, expectedSha256: String): Boolean = runCatching {
        target.parentFile?.mkdirs()
        val request = Request.Builder().url(url).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("empty body")
            // .part 加随机后缀，固定名在并发下载同一文件时互相覆盖导致 SHA 校验失败
            //（包级互斥已覆盖同包并发，跨包同名文件路径不存在，此处再回退一层）
            val tmp = File(target.parentFile, target.name + ".part." + UUID.randomUUID().toString().take(8))
            try {
                // 单文件下载字节上限，LRU 只在下载完成后淘汰，无上限的流式落盘
                // 可被异常/被攻破的贴纸源打满私有存储（磁盘耗尽）
                body.byteStream().use { input -> tmp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_STICKER_FILE_BYTES) throw IllegalStateException("sticker file too large")
                        output.write(buffer, 0, read)
                    }
                } }
                if (tmp.length() <= 0L) throw IllegalStateException("empty file")
                if (StickerFilePolicy.sha256(tmp) != expectedSha256) {
                    throw IllegalStateException("SHA-256 mismatch")
                }
                if (!tmp.renameTo(target)) {
                    if (!StickerFilePolicy.isCurrent(target, expectedSha256)) {
                        throw IllegalStateException("write failed")
                    }
                    tmp.delete()
                }
            } finally {
                if (tmp.exists() && !target.isFile) tmp.delete()
            }
        }
        true
    }.getOrElse { error ->
        Log.w(TAG, "downloadFile 失败: $url", error)
        false
    }

    /** 服务器切换后清空内存清单；旧文件由 SHA-256 校验保证不会被当作当前文件复用。 */
    fun invalidateServerState() {
        cachedManifest = emptyList()
        manifestFetchedAtMs = 0L
    }

}
