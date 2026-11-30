package com.maodouchat.server.plugins

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * W27 Bug B 回归：远程贴纸包（`/static/stickers/{packId}/{name}`）的路径前缀校验。
 *
 * 原实现拿 **canonical 的文件**去 startsWith **只 normalize 的 base**：
 * `canonical` 会解析软链（macOS 上 /tmp → /private/tmp、/var → /private/var），
 * `normalize` 不会。于是只要 STORAGE_DIR 落在任何带软链的路径下，canonical 的文件
 * 就不以 base 开头 → 前缀校验判否 → **远程贴纸包一律 404**。
 *
 * 这里的布局（两条路径都指向同一份真实文件）：
 * - `plainRoot`：真实目录，路径上**没有**软链祖先 → 普通场景；
 * - `linkRoot`：指向 `plainRoot` 的**软链** → STORAGE_DIR 走软链时的场景。
 *
 * 修法是让前缀比较的两端同源（都 canonical），所以「软链路径」从 404 变 200；
 * 同时**软链逃逸**（贴纸文件本身是指向存储根之外的软链）必须仍然被拒。
 */
class StickerRoutePathTest {

    private lateinit var plainRoot: File
    private lateinit var linkRoot: File
    private lateinit var outsideDir: File

    @BeforeTest
    fun setUp() {
        // toRealPath() 把 /tmp、/var 这类软链祖先解析掉，得到「路径上无软链」的真实目录。
        plainRoot = Files.createTempDirectory("mdo-sticker-plain").toFile().toPath().toRealPath().toFile()
        linkRoot = File(plainRoot.parentFile, plainRoot.name + "-link")
        outsideDir = Files.createTempDirectory("mdo-sticker-outside").toFile().toPath().toRealPath().toFile()

        val packDir = File(plainRoot, "stickers/pack1")
        packDir.mkdirs()
        File(packDir, "cat.png").writeBytes(STICKER_BYTES)

        // 贴纸文件本身是指向存储根之外的软链：前缀校验必须仍然拒绝它。
        val evilDir = File(plainRoot, "stickers/evil")
        evilDir.mkdirs()
        File(outsideDir, "secret.png").writeBytes(SECRET_BYTES)
        Files.createSymbolicLink(File(evilDir, "link.png").toPath(), File(outsideDir, "secret.png").toPath())

        // STORAGE_DIR 指向软链：这是复现原 bug 的最小用例。
        Files.createSymbolicLink(linkRoot.toPath(), plainRoot.toPath())
    }

    @AfterTest
    fun tearDown() {
        System.clearProperty("STORAGE_DIR")
    }

    /** 与生产一致的最小装配：贴纸路由 + JSON 序列化（错误响应是 ErrorResponse 对象）。 */
    private fun Application.moduleUnderTest() {
        install(ContentNegotiation) { json() }
        routing { configureStickerRoutes() }
    }

    @Test
    fun `serves sticker pack when storage dir is reached through a symlink`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", linkRoot.path)

        val response = client.get("/static/stickers/pack1/cat.png")

        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(
            STICKER_BYTES.contentEquals(response.body<ByteArray>()),
            "返回的贴纸字节必须与磁盘上的一致",
        )
    }

    @Test
    fun `serves sticker pack from a plain storage dir`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", plainRoot.path)

        val response = client.get("/static/stickers/pack1/cat.png")

        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(
            STICKER_BYTES.contentEquals(response.body<ByteArray>()),
            "返回的贴纸字节必须与磁盘上的一致",
        )
    }

    @Test
    fun `rejects pack id traversal`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", plainRoot.path)

        val response = client.get("/static/stickers/%2e%2e/cat.png")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("invalid sticker path"), response.bodyAsText())
    }

    @Test
    fun `rejects file name traversal`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", plainRoot.path)

        val response = client.get("/static/stickers/pack1/%2e%2e%2f%2e%2e%2fetc%2fpasswd")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("invalid sticker path"), response.bodyAsText())
    }

    @Test
    fun `rejects absolute path in file name`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", plainRoot.path)

        val response = client.get("/static/stickers/pack1/%2fetc%2fpasswd")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("invalid sticker path"), response.bodyAsText())
    }

    @Test
    fun `does not serve sticker that symlinks outside the storage root`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", plainRoot.path)

        val response = client.get("/static/stickers/evil/link.png")

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `missing sticker pack is not found`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", plainRoot.path)

        val response = client.get("/static/stickers/pack1/missing.png")

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `manifest is served from the same canonical storage root`() = testApplication {
        application { moduleUnderTest() }
        System.setProperty("STORAGE_DIR", linkRoot.path)
        File(plainRoot, "stickers-manifest.json").writeText("""{"version":1,"packs":["pack1"]}""")

        val response = client.get("/api/stickers/manifest.json")

        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.bodyAsText().contains("pack1"), response.bodyAsText())
    }

    private companion object {
        val STICKER_BYTES = "MAODOUCHAT-STICKER-BYTES".toByteArray()
        val SECRET_BYTES = "MAODOUCHAT-SECRET-BYTES".toByteArray()
    }
}
