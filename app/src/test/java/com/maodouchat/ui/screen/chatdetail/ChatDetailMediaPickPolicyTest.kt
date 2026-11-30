package com.maodouchat.ui.screen.chatdetail

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 多选策略的覆盖（需要 `Uri`，所以跑在 Robolectric 上）。
 *
 * 三条要钉死的语义：
 * 1. **阅后即燃 / 剧透退化为单选**（这两种是逐条消息的标记）；
 * 2. **上限 10**（与 Telegram 一致）；
 * 3. **去重**：同一个 URI 重复选只算一项。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailMediaPickPolicyTest {

    @Test
    fun multiSelectOnlyForNormalSending() {
        assertEquals(
            ChatDetailMediaPickMode.MULTI,
            ChatDetailMediaPickPolicy.modeFor(viewOnce = false, spoiler = false),
        )
        assertEquals(
            ChatDetailMediaPickMode.SINGLE,
            ChatDetailMediaPickPolicy.modeFor(viewOnce = true, spoiler = false),
        )
        assertEquals(
            ChatDetailMediaPickMode.SINGLE,
            ChatDetailMediaPickPolicy.modeFor(viewOnce = false, spoiler = true),
        )
        assertEquals(
            ChatDetailMediaPickMode.SINGLE,
            ChatDetailMediaPickPolicy.modeFor(viewOnce = true, spoiler = true),
        )
    }

    @Test
    fun kindFollowsMimeType() {
        assertEquals(PendingMediaKind.IMAGE, ChatDetailMediaPickPolicy.kindFor("image/png"))
        assertEquals(PendingMediaKind.VIDEO, ChatDetailMediaPickPolicy.kindFor("video/mp4"))
        assertEquals(PendingMediaKind.FILE, ChatDetailMediaPickPolicy.kindFor("application/pdf"))
        assertEquals(PendingMediaKind.FILE, ChatDetailMediaPickPolicy.kindFor(null))
        assertEquals(PendingMediaKind.FILE, ChatDetailMediaPickPolicy.kindFor(""))
    }

    @Test
    fun mergeDropsDuplicateUris() {
        val first = PendingMediaPick("content://a/1".toUri(), PendingMediaKind.IMAGE)
        val second = PendingMediaPick("content://a/2".toUri(), PendingMediaKind.IMAGE)
        val merged = ChatDetailMediaPickPolicy.merge(listOf(first), listOf(first, second))
        assertEquals(2, merged.size)
        assertEquals(listOf(first, second), merged)
    }

    @Test
    fun mergeCapsAtMaxItems() {
        val many = (0 until ChatDetailMediaPickPolicy.MAX_ITEMS + 5).map {
            PendingMediaPick("content://a/$it".toUri(), PendingMediaKind.IMAGE)
        }
        val merged = ChatDetailMediaPickPolicy.merge(emptyList(), many)
        assertEquals(ChatDetailMediaPickPolicy.MAX_ITEMS, merged.size)
    }

    @Test
    fun clampMaxItemsHonoursSystemPickerLimit() {
        // 系统上限比我们要的高 → 用我们的上限。
        assertEquals(
            ChatDetailMediaPickPolicy.MAX_ITEMS,
            ChatDetailMediaPickPolicy.clampMaxItems(
                ChatDetailMediaPickPolicy.MAX_ITEMS,
                systemLimit = 100,
            ),
        )
        // 系统上限比我们要的低 → 用系统的（否则 androidx 会抛 IllegalArgumentException）。
        assertEquals(2, ChatDetailMediaPickPolicy.clampMaxItems(ChatDetailMediaPickPolicy.MAX_ITEMS, 2))
        // 系统只允许选 1 个 → 退化到「不支持多选」，调用方要退单选。
        assertEquals(1, ChatDetailMediaPickPolicy.clampMaxItems(ChatDetailMediaPickPolicy.MAX_ITEMS, 1))
        assertTrue(
            ChatDetailMediaPickPolicy.clampMaxItems(
                ChatDetailMediaPickPolicy.MAX_ITEMS,
                1,
            ) < ChatDetailMediaPickPolicy.MIN_MULTI_ITEMS,
        )
    }

    @Test
    fun stateSupportsRemoveAndClear() {
        val state = ChatDetailPendingMediaState()
        val first = PendingMediaPick("content://a/1".toUri(), PendingMediaKind.IMAGE)
        val second = PendingMediaPick("content://a/2".toUri(), PendingMediaKind.VIDEO)
        state.add(listOf(first, second))
        assertEquals(2, state.count)
        state.remove(first.uri)
        assertEquals(1, state.count)
        assertEquals(second, state.items.first())
        state.clear()
        assertEquals(0, state.count)
        assertTrue(state.items.isEmpty())
    }
}
