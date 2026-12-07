package com.maodouchat.ui.screen.chatdetail

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * 渲染性能：待发送媒体模型必须对 Compose 是**稳定**的。
 *
 * `PendingMediaPick` 是 `ChatDetailPendingMediaBar` 的列表元素（`items: List<PendingMediaPick>`），
 * `PendingImageSend` 是图片/视频预览对话框的入参。两者都持有 `android.net.Uri`，
 * 编译器默认把 `Uri` 判为 unstable → 整个 data class 判 unstable → 每次父级重组都被当成
 * 「参数变了」，列表项无法跳过。实测 Compose 指标里这两个类都是 `unstable class`。
 *
 * `Uri` 是解析后的不可变值对象（无 setter，所有变换都返回新实例），因此这两个
 * app 层 UI 模型可以诚实地标 `@Immutable`。core/domain 的模型不能标（架构门禁），
 * 但这两个类在 app 的 ui/ 下，属于允许范围。
 *
 * 注：`androidx.compose.runtime.Immutable` 是 BINARY retention，运行时反射看不到，
 * 所以注解存在性用源码断言；值语义用真实实例断言。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailPendingMediaImmutabilityTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun source(relative: String): String = File(repoRoot, relative).readText()

    @Test
    fun pendingMediaPickIsAnnotatedImmutable() {
        val text = source("app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailPendingMedia.kt")
        assertTrue(
            "PendingMediaPick 必须标 @Immutable，否则列表项每次父级重组都会被当成变化",
            Regex("""(?m)^@Immutable\s*\n\s*internal data class PendingMediaPick\b""").containsMatchIn(text),
        )
    }

    @Test
    fun pendingImageSendIsAnnotatedImmutable() {
        val text = source("app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatSendPreviewModels.kt")
        assertTrue(
            "PendingImageSend 必须标 @Immutable，否则预览对话框每次重组都无法跳过",
            Regex("""(?m)^@Immutable\s*\n\s*internal data class PendingImageSend\b""").containsMatchIn(text),
        )
    }

    @Test
    fun immutabilityDoesNotChangeValueSemantics() {
        val a = PendingMediaPick(android.net.Uri.parse("content://x/1"), PendingMediaKind.IMAGE)
        val b = PendingMediaPick(android.net.Uri.parse("content://x/1"), PendingMediaKind.IMAGE)
        assertEquals("@Immutable 不能改变 data class 的值相等语义", a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, b.copy(kind = PendingMediaKind.VIDEO))

        val imgA = PendingImageSend(android.net.Uri.parse("content://x/1"), viewOnce = false, spoiler = true)
        val imgB = PendingImageSend(android.net.Uri.parse("content://x/1"), viewOnce = false, spoiler = true)
        assertEquals(imgA, imgB)
        assertNotEquals(imgA, imgB.copy(spoiler = false))
    }
}
