package com.maodouchat.ui.screen.chatdetail

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 待发送附件的种类。
 *
 * 多选条里每一项都要单独走一次「单附件流水线」（`AttachmentIntent` 一次一个 URI），
 * 所以必须记住这一项到底是图片、视频还是文件——三者的 `AttachmentKind` 与运行时开关
 * （`IMAGE_SEND` / `VIDEO_SEND` / `FILE_SHARE`）都不一样。
 */
internal enum class PendingMediaKind { IMAGE, VIDEO, FILE }

/** 一个待发送附件（多选里的一项）。`Uri` 是不可变值对象，整条记录可标 `@Immutable`。 */
@Immutable
internal data class PendingMediaPick(val uri: Uri, val kind: PendingMediaKind)

/** 一次选择走多选还是单选。 */
internal enum class ChatDetailMediaPickMode { SINGLE, MULTI }

/**
 * 多选的纯策略（不含平台调用，可单测）。
 *
 * 三条规则：
 * 1. **多选上限 10**（与 Telegram 一致）。上限太高会让「一次发 100 张」把上传队列
 *    压垮，而且用户也基本不会真的想一次发那么多。
 * 2. **阅后即燃 / 剧透下退化为单选**。这两种是**逐条消息**的标记
 *    （`AttachmentIntent.viewOnce` / `spoilerMedia`），一批附件没法逐条表达，
 *    所以附件菜单里的 VIEW_ONCE / SPOILER 两个入口保持单选，普通图片/视频/文件才多选。
 * 3. **去重 + 截断**：同一个 URI 重复选（多选后再补选）只算一项，超出上限的丢弃。
 */
internal object ChatDetailMediaPickPolicy {

    /** 一次最多选多少个。 */
    const val MAX_ITEMS = 10

    /**
     * 「多选」至少要能选 2 个——`PickMultipleVisualMedia` 的构造器直接拒掉 `<= 1`。
     */
    const val MIN_MULTI_ITEMS = 2

    /**
     * 把「想要选的上限」收敛到「系统 photo picker 允许的上限」。
     *
     * **为什么必须收敛**：Android 13+ 的系统 photo picker 有自己的多选上限
     * （`MediaStore.getPickImagesMaxLimit()`），部分机型只返回 1 或 2（老相册不支持多选）。
     * 而 androidx 的 `PickMultipleVisualMedia.createIntent` 在
     * `maxItems > 系统上限` 时会**直接抛 `IllegalArgumentException`**——
     * 不收敛的话，多选入口在这些机型上会静默退化成单选（用户会以为功能没做）。
     *
     * @return 收敛后的上限；小于 [MIN_MULTI_ITEMS] 表示这台设备根本不支持多选，调用方要退单选。
     */
    fun clampMaxItems(requested: Int, systemLimit: Int): Int =
        minOf(requested, systemLimit).coerceAtLeast(0)

    /** 当前发送模式下该走多选还是单选。 */
    fun modeFor(viewOnce: Boolean, spoiler: Boolean): ChatDetailMediaPickMode =
        if (viewOnce || spoiler) ChatDetailMediaPickMode.SINGLE else ChatDetailMediaPickMode.MULTI

    /** 由 MIME 决定附件种类；认不出来的一律当文件（保守：走最通用的流水线）。 */
    fun kindFor(mimeType: String?): PendingMediaKind {
        val mime = mimeType?.lowercase()?.trim().orEmpty()
        return when {
            mime.startsWith("image/") -> PendingMediaKind.IMAGE
            mime.startsWith("video/") -> PendingMediaKind.VIDEO
            else -> PendingMediaKind.FILE
        }
    }

    /** 合并两批选择：按 URI 去重，超出 [MAX_ITEMS] 的部分丢弃，保留原有顺序。 */
    fun merge(
        existing: List<PendingMediaPick>,
        incoming: List<PendingMediaPick>,
    ): List<PendingMediaPick> {
        val merged = LinkedHashMap<String, PendingMediaPick>()
        (existing + incoming).forEach { pick ->
            if (merged.size >= MAX_ITEMS) return@forEach
            merged.putIfAbsent(pick.uri.toString(), pick)
        }
        return merged.values.toList()
    }
}

/**
 **多选待发附件的持有状态。
 *
 * 放在 UI 层而不是 ViewModel：一批附件的**草稿态**不该跨进程存活
 * （进程重建后这批 URI 的读权限可能已经失效，留着反而是坏体验），
 * 跟 `ChatDetailSendPendingState` 里的 `imageConfirm` / `videoConfirm` 是同一个理由。
 */
internal class ChatDetailPendingMediaState {

    /** 当前待发附件（顺序 = 用户选择的顺序）。 */
    var items by mutableStateOf<List<PendingMediaPick>>(emptyList())
        private set

    /** 已选个数（UI 上要显示「已选 N 个」）。 */
    val count: Int get() = items.size

    /** 追加一批选择（去重 + 截断到上限）。 */
    fun add(incoming: List<PendingMediaPick>) {
        items = ChatDetailMediaPickPolicy.merge(items, incoming)
    }

    /** 移除一项（逐个移除）。 */
    fun remove(uri: Uri) {
        items = items.filterNot { it.uri == uri }
    }

    /** 整体取消。 */
    fun clear() {
        items = emptyList()
    }
}

// Route/ComposerSection 里裸写 `remember { ChatDetailPendingMediaState() }` 的接线下沉。
@Composable
internal fun rememberChatDetailPendingMediaState(): ChatDetailPendingMediaState =
    remember { ChatDetailPendingMediaState() }

/**
 * 待发附件条需要的全部输入（一个袋子，避免把 4 个参数在 ComposerPane 里层层转抄）。
 *
 * `null` 表示「当前没有待发附件」，条就不渲染。
 */
internal class ChatDetailPendingMediaUi(
    /** 当前待发附件。 */
    val items: List<PendingMediaPick>,
    /** 逐个移除。 */
    val onRemove: (Uri) -> Unit,
    /** 整体取消。 */
    val onClear: () -> Unit,
    /** 全部发出去。 */
    val onSend: () -> Unit,
)
