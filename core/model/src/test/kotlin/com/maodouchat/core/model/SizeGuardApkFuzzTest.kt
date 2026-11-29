// Fuzz / random-oracle tests for SizeGuard.apkCandidates / analyzeApk
// (checklist line 931, 236th block). Test-only, zero production changes.
// The pinned SizeGuardTest nails fixed cases; this file randomises the
// inputs. Oracles are hand-written restatements of the production rules:
// bucket classification by entry name, .so totals merged by name with the
// largest eight kept, candidates ordered by preferred name then mtime.
package com.maodouchat.core.model

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val ENTRY_NAME_POOL_236B = listOf(
    "classes.dex",
    "classes2.dex",
    "classes10.dex",
    "classes.dex.bak",
    "lib/arm64-v8a/libx.so",
    "lib/armeabi-v7a/libx.so",
    "lib/arm64-v8a/liby.so",
    "libfoo.so",
    "lib/x.so",
    "res/layout/main.xml",
    "res/drawable/icon.png",
    "res",
    "assets/data.txt",
    "assets/",
    "META-INF/MANIFEST.MF",
    "META-INF/CERT.SF",
    "other.bin",
    "README.txt",
    "META-INF",
    "classes",
)

private fun bucketLabel236b(name: String): String = when {
    name.startsWith("classes") && name.endsWith(".dex") -> "dex"
    name.startsWith("lib/") && name.endsWith(".so") -> "native(.so)"
    name.startsWith("res/") -> "resources(res/)"
    name.startsWith("assets/") -> "assets"
    name.startsWith("META-INF/") -> "META-INF"
    else -> "other"
}

private fun analyzeOracle236b(entries: List<Pair<String, ByteArray>>): ApkReport {
    val buckets = listOf(
        SizeBucket("dex"),
        SizeBucket("native(.so)"),
        SizeBucket("resources(res/)"),
        SizeBucket("assets"),
        SizeBucket("META-INF"),
        SizeBucket("other"),
    )
    val soSizes = linkedMapOf<String, Long>()
    for ((name, bytes) in entries) {
        if (name.endsWith("/")) continue // directory entry: skipped
        val size = bytes.size.toLong()
        val label = bucketLabel236b(name)
        buckets.first { it.label == label }.bytes += size
        if (label == "native(.so)") {
            soSizes[name] = (soSizes[name] ?: 0L) + size
        }
    }
    val largestSo = soSizes.entries.sortedByDescending { it.value }.take(8)
        .map { it.key to it.value }
    // totalBytes intentionally unused: production reports the zip file length,
    // which the test compares against apk.length() separately.
    return ApkReport(File("oracle.apk"), -1L, buckets, largestSo)
}

private fun writeApk236b(dir: File, name: String, entries: List<Pair<String, ByteArray>>): File {
    val apk = File(dir, name)
    ZipOutputStream(FileOutputStream(apk)).use { zip ->
        for ((path, bytes) in entries) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return apk
}

private fun tempDir236b(): File = Files.createTempDirectory("sizeguard-apk-fuzz").toFile()

class SizeGuardApkFuzzTest {

    @Test
    fun randomApksBucketCorrectly() {
        val r = Random(236201)
        repeat(200) {
            val dir = tempDir236b()
            try {
                val count = r.nextInt(0, 13)
                val entries = List(count) {
                    val name = ENTRY_NAME_POOL_236B[r.nextInt(ENTRY_NAME_POOL_236B.size)]
                    name to r.nextBytes(r.nextInt(0, 501))
                }.distinctBy { it.first } // ZipOutputStream rejects duplicate names.
                val apk = writeApk236b(dir, "app-release.apk", entries)
                val report = SizeGuard.analyzeApk(apk)
                val expected = analyzeOracle236b(entries)
                assertEquals(apk.length(), report.totalBytes, "total must be the file length")
                assertEquals(
                    expected.buckets.map { it.label to it.bytes },
                    report.buckets.map { it.label to it.bytes },
                    "bucket sums must match the oracle"
                )
                assertEquals(expected.largestSo, report.largestSo, "largest .so list must match")
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun randomDirsOrderCandidates() {
        val r = Random(236202)
        val namePool = listOf(
            "app-release.apk",
            "app-release-unsigned.apk",
            "other.apk",
            "debug.APK",
            "x.Apk",
            "notes.txt",
            "noext",
            ".apk",
            "app-release.apk.bak",
        )
        repeat(200) {
            val dir = tempDir236b()
            try {
                val picked = namePool.shuffled(r).take(r.nextInt(0, 6)).distinct()
                val base = 1_700_000_000_000L
                val files = picked.mapIndexed { idx, name ->
                    val f = File(dir, name)
                    f.writeBytes(r.nextBytes(r.nextInt(0, 50)))
                    f.setLastModified(base + idx * 10_000L)
                    f
                }
                // A directory named *.apk must not count as a candidate.
                val sub = File(dir, "dir.apk").also { it.mkdir() }
                // Oracle restated from production: apk files by mtime desc,
                // then the two preferred names hoisted to the front in
                // PREFERRED_APK_NAMES order (even when an unsigned apk is
                // newer than the release one).
                val byMtime = files
                    .filter { it.isFile && it.extension.equals("apk", ignoreCase = true) }
                    .sortedByDescending { it.lastModified() }
                val preferredOrder = listOf("app-release.apk", "app-release-unsigned.apk")
                val expectedOrdered = preferredOrder.mapNotNull { n -> byMtime.firstOrNull { it.name == n } } +
                    byMtime.filter { it.name !in preferredOrder }
                assertEquals(expectedOrdered, SizeGuard.apkCandidates(dir))
                assertTrue(!SizeGuard.apkCandidates(dir).contains(sub))
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun candidatesOnNonDirectoryIsEmpty() {
        val dir = tempDir236b()
        try {
            val file = File(dir, "app-release.apk").also { it.writeBytes(ByteArray(10)) }
            assertTrue(SizeGuard.apkCandidates(file).isEmpty(), "a file is not a directory")
            assertTrue(SizeGuard.apkCandidates(File(dir, "missing")).isEmpty(), "missing dir is empty")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyZipAnalyzesToZeros() {
        val dir = tempDir236b()
        try {
            val empty = writeApk236b(dir, "empty.apk", emptyList())
            val report = SizeGuard.analyzeApk(empty)
            assertEquals(empty.length(), report.totalBytes)
            assertTrue(report.buckets.all { it.bytes == 0L }, "empty zip has zero buckets")
            assertTrue(report.largestSo.isEmpty())
            // A zip holding only directory entries behaves the same.
            val dirsOnly = writeApk236b(dir, "dirs.apk", listOf("res/" to ByteArray(0), "assets/" to ByteArray(0)))
            val dirReport = SizeGuard.analyzeApk(dirsOnly)
            assertTrue(dirReport.buckets.all { it.bytes == 0L })
            assertTrue(dirReport.largestSo.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
