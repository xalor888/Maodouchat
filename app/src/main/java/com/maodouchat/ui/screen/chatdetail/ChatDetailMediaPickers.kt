package com.maodouchat.ui.screen.chatdetail

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/**
 * 多选选择器的持有类（图片 / 视频 / 文件）。
 *
 * **为什么用 `PickMultipleVisualMedia` 而不是 `OpenMultipleDocuments`**：
 * 它是唯一能给出「像 Telegram 那样的相册网格多选」的入口——`OpenMultipleDocuments`
 * 打开的是 SAF 文件浏览器，用户得在「下载/图片/…」目录树里翻，没有网格。
 * 而且 androidx.activity 1.8.2 的实现**自带低版本降级**：设备上没有系统
 * Photo Picker 时自动改用 `ACTION_OPEN_DOCUMENT` + `EXTRA_ALLOW_MULTIPLE`，
 * 所以 API 26 的老机子同样能多选，不需要我们自己写版本分支。
 *
 * **不需要任何存储权限**：Photo Picker 免权限，SAF 自己拿授权。
 * 因此本任务**不新增** `READ_MEDIA_IMAGES` 之类声明。
 *
 * 文件多选用 `OpenMultipleDocuments`（SAF 本来就支持多选）。
 */
internal class ChatDetailMediaPickers(
    /** 多选图片。 */
    val launchImages: () -> Unit,
    /** 多选视频。 */
    val launchVideos: () -> Unit,
    /** 多选文件。 */
    val launchFiles: () -> Unit,
)

/** 三个选择器各自的「打不开」提示（由调用方用 `stringResource` 取好传进来）。 */
internal class ChatDetailMediaPickerMessages(
    val image: String,
    val video: String,
    val file: String,
)

/**
 * Android 13+ 的系统 photo picker 有自己的多选上限
 * （`MediaStore.getPickImagesMaxLimit()`），部分机型只返回 1（老相册不支持多选）。
 * `PickMultipleVisualMedia.createIntent` 在 `maxItems` 超过这个上限时会抛
 * `IllegalArgumentException`——所以必须先收敛，否则多选会静默退化成单选。
 *
 * API 33 以下走的是 SAF(`ACTION_OPEN_DOCUMENT` + `EXTRA_ALLOW_MULTIPLE`) 降级路径，
 * androidx 不检查上限，直接给满额。
 */
private fun resolveVisualMediaMaxItems(): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return ChatDetailMediaPickPolicy.MAX_ITEMS
    }
    val limit = runCatching { MediaStore.getPickImagesMaxLimit() }
        .getOrDefault(ChatDetailMediaPickPolicy.MAX_ITEMS)
    return ChatDetailMediaPickPolicy.clampMaxItems(ChatDetailMediaPickPolicy.MAX_ITEMS, limit)
}

/**
 * 多选入口的统一发起逻辑：
 * 1. 设备不支持多选（上限 < 2）→ 直接退单选；
 * 2. 多选调不起来 → 退单选；
 * 3. 单选也调不起来 → 给一次提示。
 */
private fun launchWithFallback(
    multiSupported: Boolean,
    launchMulti: () -> Unit,
    launchFallback: () -> Unit,
    onUnavailable: () -> Unit,
) {
    if (!multiSupported) {
        runCatching { launchFallback() }.onFailure { onUnavailable() }
        return
    }
    runCatching { launchMulti() }.onFailure {
        runCatching { launchFallback() }.onFailure { onUnavailable() }
    }
}

@Composable
internal fun rememberChatDetailMediaPickers(
    onMediaPicked: (List<PendingMediaPick>) -> Unit,
    /** 多选入口调不起来时的降级单选（沿用既有 picker，行为与从前一致）。 */
    fallbackSingleImage: () -> Unit,
    fallbackSingleVideo: () -> Unit,
    fallbackSingleFile: () -> Unit,
    /** 多选与降级单选都调不起来时的提示文案。 */
    messages: ChatDetailMediaPickerMessages,
): ChatDetailMediaPickers {
    val context = LocalContext.current
    val picked by rememberUpdatedState(onMediaPicked)

    // 收敛到系统 photo picker 允许的上限（见 resolveVisualMediaMaxItems）。
    val maxItems = remember { resolveVisualMediaMaxItems() }
    val multiSupported = maxItems >= ChatDetailMediaPickPolicy.MIN_MULTI_ITEMS

    /** 部分 provider 不支持持久化读权限，失败不致命（与既有 picker 同一处理）。 */
    fun persistReadPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    val imageMultiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(
            maxItems.coerceAtLeast(ChatDetailMediaPickPolicy.MIN_MULTI_ITEMS),
        )
    ) { uris ->
        uris.forEach { persistReadPermission(it) }
        picked(uris.map { PendingMediaPick(it, PendingMediaKind.IMAGE) })
    }

    val videoMultiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(
            maxItems.coerceAtLeast(ChatDetailMediaPickPolicy.MIN_MULTI_ITEMS),
        )
    ) { uris ->
        uris.forEach { persistReadPermission(it) }
        picked(uris.map { PendingMediaPick(it, PendingMediaKind.VIDEO) })
    }

    val fileMultiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { persistReadPermission(it) }
        picked(uris.map { uri ->
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            PendingMediaPick(uri, ChatDetailMediaPickPolicy.kindFor(mime))
        })
    }

    return ChatDetailMediaPickers(
        launchImages = {
            launchWithFallback(
                multiSupported = multiSupported,
                launchMulti = {
                    imageMultiLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                launchFallback = { fallbackSingleImage() },
                onUnavailable = {
                    Toast.makeText(context, messages.image, Toast.LENGTH_SHORT).show()
                },
            )
        },
        launchVideos = {
            launchWithFallback(
                multiSupported = multiSupported,
                launchMulti = {
                    videoMultiLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                },
                launchFallback = { fallbackSingleVideo() },
                onUnavailable = {
                    Toast.makeText(context, messages.video, Toast.LENGTH_SHORT).show()
                },
            )
        },
        launchFiles = {
            launchWithFallback(
                // 文件走 SAF（`OpenMultipleDocuments`），SAF 没有系统相册那个上限，永远支持多选。
                multiSupported = true,
                launchMulti = { fileMultiLauncher.launch(arrayOf("*/*")) },
                launchFallback = { fallbackSingleFile() },
                onUnavailable = {
                    Toast.makeText(context, messages.file, Toast.LENGTH_SHORT).show()
                },
            )
        },
    )
}
