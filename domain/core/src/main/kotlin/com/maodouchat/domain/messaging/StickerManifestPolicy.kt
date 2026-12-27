package com.maodouchat.domain.messaging

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

// 贴纸包清单 JSON 解析：包数上限 64、每包贴纸上限 300；id/文件名须通过消毒校验、
// SHA-256 须为 64 位十六进制、URL 相对 baseUrl 解析。
object StickerManifestPolicy {

    const val MAX_MANIFEST_PACKS = 64
    const val MAX_STICKERS_PER_PACK = 300
    const val MAX_TITLE_LENGTH = 60
    const val MAX_AUTHOR_LENGTH = 40
    const val MAX_DESCRIPTION_LENGTH = 160
    const val MAX_TAGS_PER_PACK = 6
    const val MAX_TAG_LENGTH = 24

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun parseManifest(raw: String, baseUrl: String): List<RemotePack> {
        val root = JSONObject(raw)
        val packs = root.optJSONArray("packs") ?: JSONArray()
        return buildList {
            var packCount = 0
            for (i in 0 until packs.length()) {
                if (packCount >= MAX_MANIFEST_PACKS) break
                val pack = packs.optJSONObject(i) ?: continue
                val id = pack.optString("id").trim()
                if (id.isEmpty() || StickerNamePolicy.sanitizePackId(id) != id) continue
                val stickers = pack.optJSONArray("stickers") ?: JSONArray()
                val items = buildList {
                    var stickerCount = 0
                    for (j in 0 until stickers.length()) {
                        if (stickerCount >= MAX_STICKERS_PER_PACK) break
                        val s = stickers.optJSONObject(j) ?: continue
                        val name = s.optString("name").trim()
                        if (name.isEmpty() || StickerNamePolicy.sanitizeFileName(name) != name) continue
                        val rawUrl = s.optString("url").trim()
                        if (rawUrl.isEmpty()) continue
                        val url = StickerSourcePolicy.resolve(rawUrl, baseUrl) ?: continue
                        val rawSha256 = s.optString("sha256").trim()
                        if (rawSha256.length != 64 || !SHA256_REGEX.matches(rawSha256)) continue
                        add(RemoteSticker(name, url, rawSha256.lowercase()))
                        stickerCount++
                    }
                }
                if (items.isNotEmpty()) {
                    val title = optCleanText(pack, "title", MAX_TITLE_LENGTH)
                        ?: optCleanText(pack, "name", MAX_TITLE_LENGTH)
                    val author = optCleanText(pack, "author", MAX_AUTHOR_LENGTH)
                    val description = optCleanText(pack, "description", MAX_DESCRIPTION_LENGTH)
                    val tags = parseTags(pack.optJSONArray("tags"))
                    val rawCover = optCleanText(pack, "coverUrl", 512)
                        ?: optCleanText(pack, "cover", 512)
                    val coverUrl = rawCover?.let { StickerSourcePolicy.resolve(it, baseUrl) }
                    add(
                        RemotePack(
                            id = id,
                            stickers = items,
                            title = title,
                            author = author,
                            description = description,
                            tags = tags,
                            coverUrl = coverUrl,
                        )
                    )
                    packCount++
                }
            }
        }
    }

    fun findPackContaining(packs: List<RemotePack>, fileName: String): RemotePack? =
        packs.firstOrNull { pack -> pack.stickers.any { StickerNamePolicy.sanitizeFileName(it.name) == fileName } }

    private fun optCleanText(obj: JSONObject, key: String, maxLen: Int): String? {
        if (obj.isNull(key)) return null
        val raw = obj.opt(key) as? String ?: return null
        return raw.trim().takeIf { it.isNotEmpty() }?.take(maxLen)
    }

    private fun parseTags(rawTags: JSONArray?): List<String> {
        if (rawTags == null) return emptyList()
        val unique = LinkedHashSet<String>()
        for (idx in 0 until rawTags.length()) {
            if (unique.size >= MAX_TAGS_PER_PACK) break
            if (rawTags.isNull(idx)) continue
            val value = (rawTags.opt(idx) as? String)
                ?.trim()
                ?.lowercase(Locale.ROOT)
                ?.take(MAX_TAG_LENGTH)
                ?: continue
            if (value.isNotEmpty()) unique.add(value)
        }
        return unique.toList()
    }
}
