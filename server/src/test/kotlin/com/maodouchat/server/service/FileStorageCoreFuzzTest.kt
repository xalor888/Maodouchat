package com.maodouchat.server.service

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fuzz block 248, cluster B: file storage path resolution and image decode.
 * Covers FileStorageService.resolveRelativePath / resolveTypeRoot /
 * requireTypeRoot / resolveFile / getFilePath / isOwnedPostImageUrl /
 * decodeValidatedImage / decodeImage. NOTE: hasSupportedImageHeader and
 * isOwnedPostImageFilename already have dedicated fuzz tests
 * (FileStorageImageHeaderFuzzTest / FileStoragePostImageFuzzTest) and are
 * deliberately not re-covered here; isOwnedPostImageUrl is only exercised
 * through the URL layer, which those tests never touch.
 */
class FileStorageCoreFuzzTest {

    private fun tempRoot248(): Path = Files.createTempDirectory("fuzz248-root-")

    @Test
    fun `resolveRelativePath stays inside the root`() {
        val root = tempRoot248()
        try {
            val cases: List<Pair<String, String?>> = listOf(
                "a/b.txt" to "a/b.txt",
                "a/./b.txt" to "a/b.txt",
                "a//b.txt" to "a/b.txt",
                "a/b/../c.txt" to "a/c.txt",
                "a/b.txt/" to "a/b.txt",
                "" to "",
                "." to "",
                "a" to "a",
                "a b/c d.txt" to "a b/c d.txt",
                "a\\b.txt" to "a\\b.txt",
                "../escape.txt" to null,
                "a/../../escape.txt" to null,
                ".." to null,
                "a/b/../../.." to null,
                "/absolute/path.txt" to null,
                "a/b\u0000c.txt" to null,
            )
            for ((rel, expectedRel) in cases) {
                val got = FileStorageService.resolveRelativePath(root, rel)
                if (expectedRel == null) {
                    assertNull(got, "resolveRelativePath($rel) must be null")
                } else {
                    val expected = if (expectedRel.isEmpty()) root else root.resolve(expectedRel)
                    assertEquals(expected.normalize(), got, "resolveRelativePath($rel)")
                }
            }
        } finally {
            Files.deleteIfExists(root)
        }
    }

    @Test
    fun `type roots only resolve for known types`() {
        assertNotNull(FileStorageService.resolveTypeRoot("avatars"))
        assertNotNull(FileStorageService.resolveTypeRoot("posts"))
        assertNotNull(FileStorageService.resolveTypeRoot("group-avatars"))
        assertTrue(FileStorageService.resolveTypeRoot("avatars")!!.isDirectory)
        assertNull(FileStorageService.resolveTypeRoot("other"))
        assertNull(FileStorageService.resolveTypeRoot(""))
        assertNull(FileStorageService.resolveTypeRoot("AVATARS"))
        assertNull(FileStorageService.resolveTypeRoot("avatars/"))
        assertNull(FileStorageService.resolveTypeRoot("../avatars"))
        assertNotNull(FileStorageService.requireTypeRoot("posts"))
        assertFailsWith<IllegalArgumentException> { FileStorageService.requireTypeRoot("other") }
        assertFailsWith<IllegalArgumentException> { FileStorageService.requireTypeRoot("") }
    }

    @Test
    fun `resolveFile and getFilePath follow existence and safety`() {
        val postsDir = FileStorageService.resolveTypeRoot("posts")!!
        val name = "fuzz248-${UUID.randomUUID().toString().take(8)}.jpg"
        val file = File(postsDir, name)
        try {
            // resolveFile does not check existence: any safe name resolves.
            assertNotNull(FileStorageService.resolveFile("posts", name))
            assertEquals(file.canonicalFile, FileStorageService.resolveFile("posts", name))
            assertNull(FileStorageService.resolveFile("posts", ".."))
            assertNull(FileStorageService.resolveFile("posts", "."))
            assertNull(FileStorageService.resolveFile("posts", "a/b.jpg"))
            assertNull(FileStorageService.resolveFile("posts", "a b.jpg"))
            assertNull(FileStorageService.resolveFile("posts", ""))
            assertNull(FileStorageService.resolveFile("nope", name))
            // getFilePath requires the file to exist on disk.
            assertNull(FileStorageService.getFilePath("posts/$name"))
            assertNull(FileStorageService.getFilePath(""))
            assertNull(FileStorageService.getFilePath("   "))
            assertNull(FileStorageService.getFilePath("../$name"))
            assertNull(FileStorageService.getFilePath("/etc/passwd"))
            file.writeBytes(byteArrayOf(1, 2, 3))
            val got = FileStorageService.getFilePath("posts/$name")
            assertNotNull(got)
            assertEquals(file.canonicalFile, got)
            // A ".." that stays inside the root still resolves (and exists).
            assertNotNull(FileStorageService.getFilePath("posts/../posts/$name"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `owned post image urls require a real file`() {
        val postsDir = FileStorageService.resolveTypeRoot("posts")!!
        val userId = "u248"
        val name = "post_${userId}_AB12CD34.jpg"
        val file = File(postsDir, name)
        val prefix = "${FileStorageService.baseUrl}/api/files/post-image/"
        try {
            assertFalse(FileStorageService.isOwnedPostImageUrl("$prefix$name", userId))
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(FileStorageService.isOwnedPostImageUrl("$prefix$name", userId))
            assertFalse(FileStorageService.isOwnedPostImageUrl("$prefix$name", "other-user"))
            assertFalse(FileStorageService.isOwnedPostImageUrl("$prefix$name", ""))
            assertFalse(FileStorageService.isOwnedPostImageUrl("https://example.com/api/files/post-image/$name", userId))
            assertFalse(FileStorageService.isOwnedPostImageUrl("${prefix}sub/$name", userId))
            assertFalse(FileStorageService.isOwnedPostImageUrl("$prefix${name}extra", userId))
            assertFalse(FileStorageService.isOwnedPostImageUrl("${prefix}post_${userId}_XYZ.jpg", userId))
        } finally {
            file.delete()
        }
    }

    private fun pngBytes248(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        check(ImageIO.write(img, "png", out))
        return out.toByteArray()
    }

    private fun jpegBytes248(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        check(ImageIO.write(img, "jpg", out))
        return out.toByteArray()
    }

    @Test
    fun `decode validates base64 header and size`() {
        val png = pngBytes248(1, 1)
        val b64 = Base64.getEncoder().encodeToString(png)
        val decoded = FileStorageService.decodeValidatedImage(b64, "图片")
        assertEquals(1, decoded.width)
        assertEquals(1, decoded.height)
        // data: URL prefix is stripped.
        val withPrefix = FileStorageService.decodeValidatedImage("data:image/png;base64,$b64", "图片")
        assertEquals(1, withPrefix.width)
        // JPEG round-trips too.
        val jpg = jpegBytes248(3, 2)
        val jpgDecoded = FileStorageService.decodeValidatedImage(Base64.getEncoder().encodeToString(jpg), "图片")
        assertEquals(3, jpgDecoded.width)
        assertEquals(2, jpgDecoded.height)
        // Bad base64, non-image bytes, and truncated images are rejected.
        assertFailsWith<IllegalArgumentException> { FileStorageService.decodeValidatedImage("!!!not-base64!!!", "图片") }
        assertFailsWith<IllegalArgumentException> {
            FileStorageService.decodeValidatedImage(Base64.getEncoder().encodeToString(ByteArray(64) { 0x41 }), "图片")
        }
        assertFailsWith<IllegalArgumentException> { FileStorageService.decodeImage(ByteArray(0), "图片") }
        assertFailsWith<IllegalArgumentException> { FileStorageService.decodeImage(ByteArray(64) { 0x41 }, "图片") }
        // decodeImage reads the header directly (no base64 involved).
        assertEquals(1, FileStorageService.decodeImage(png, "图片").width)
    }

    @Test
    fun `truncated png with a valid header is rejected as invalid input`() {
        val png = pngBytes248(8, 8)
        val truncated = png.copyOf(png.size / 2)
        val b64 = Base64.getEncoder().encodeToString(truncated)
        assertFailsWith<IllegalArgumentException> {
            FileStorageService.decodeValidatedImage(b64, "群头像")
        }
    }
}
