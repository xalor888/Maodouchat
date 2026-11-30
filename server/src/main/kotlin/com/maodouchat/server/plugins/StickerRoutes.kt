package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import java.io.File

// 贴纸包/文件名白名单：提到文件级复用，避免每请求重复编译。
private val stickerPackIdSanitizeRegex = Regex("[^A-Za-z0-9_-]")
private val stickerNameSanitizeRegex = Regex("[^A-Za-z0-9._-]")

private const val STICKER_MANIFEST_EMPTY =
    """{"version":1,"packs":[]}"""

/**
 * 存储根目录的 canonical 路径（解析软链）。
 *
 * 贴纸清单与贴纸文件必须用**同一套** canonical 语义：canonical 会把软链解析成真实
 * 路径（macOS 上 /tmp → /private/tmp、/var → /private/var），而只做 `normalize` 的
 * 路径不会。两套语义混在一起比较，会把合法路径误判成越界。
 */
private fun canonicalStorageRoot(): File = File(ServerConfig.storageDir).canonicalFile

/** 按需贴纸包清单与贴纸文件交付。 */
internal fun Route.configureStickerRoutes() {
    // 贴纸包清单：文件存在则原样返回，不存在返回空清单（客户端回退内置表情）。
    get("/api/stickers/manifest.json") {
        val manifestFile = canonicalStorageRoot().resolve("stickers-manifest.json")
        val body = if (manifestFile.isFile) {
            runCatching { manifestFile.readText().trim() }
                .getOrElse { STICKER_MANIFEST_EMPTY }
                .takeIf { it.isNotBlank() }
                ?: STICKER_MANIFEST_EMPTY
        } else {
            STICKER_MANIFEST_EMPTY
        }
        call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=300")
        call.respondText(body, contentType = ContentType.Application.Json)
    }

    // packId/file 做字符白名单 + canonical 路径前缀校验，防路径穿越。
    get("/static/stickers/{packId}/{name}") {
        val rawPack = parseRawOrEmpty(call.parameters, "packId")
        val rawName = parseRawOrEmpty(call.parameters, "name")
        val packId = rawPack.replace(stickerPackIdSanitizeRegex, "").take(40)
        val name = rawName.replace(stickerNameSanitizeRegex, "").take(80)
        if (packId.isEmpty() || name.isEmpty() || packId != rawPack || name != rawName) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid sticker path"))
            return@get
        }
        // 前缀比较的两端必须同源：base 与 file 都取 canonical（解析软链）。
        // 否则只要 STORAGE_DIR 落在任何带软链的路径下（macOS 的 /tmp、/var，容器挂载盘…），
        // canonical 的 file 就不以非 canonical 的 base 开头 → 远程贴纸包一律 404。
        val base = canonicalStorageRoot().resolve("stickers").canonicalFile
        val file = File(base, "$packId/$name").canonicalFile
        if (!file.isFile || !file.toPath().startsWith(base.toPath())) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("sticker not found"))
            return@get
        }
        call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=86400")
        call.respondFile(file)
    }
}
