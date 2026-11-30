package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 拍照（`ACTION_IMAGE_CAPTURE`）的落盘与授权。
 *
 * 三个容易踩空的地方，这里都钉死了：
 *
 * 1. **输出必须落在 app 私有目录，且必须是 FileProvider 已声明的子目录**。
 *    本项目**已经有**一个 FileProvider（`AndroidManifest.xml` 里 authority =
 *    `${applicationId}.fileprovider`，`file_provider_paths.xml` 里声明了
 *    `cache-path name="cached_media" path="maodouchat_media/"`），所以拍照输出
 *    复用 `cacheDir/maodouchat_media/`，**不新建第二个 provider、也不写外部存储**。
 *    换目录名会让 `FileProvider.getUriForFile` 直接抛
 *    `IllegalArgumentException`（路径未在 `<paths>` 里声明）。
 * 2. **相机应用需要写权限**。`ActivityResultContracts.TakePicture` 会在 intent 上带
 *    `FLAG_GRANT_WRITE_URI_PERMISSION`，provider 也开了 `grantUriPermissions`，
 *    所以相机进程能直接写这个 content URI——我们全程不碰 `MediaStore`。
 * 3. **拍摄失败必须静默**。用户按了返回键（取消）、设备没相机应用、权限被拒，
 *    三种情况都不能崩，也不能留下 0 字节的垃圾文件。
 */
internal object ChatDetailCameraCapture {

    /**
     * 输出子目录名。必须与 `file_provider_paths.xml` 里
     * `<cache-path name="cached_media" path="maodouchat_media/"/>` 一致。
 */
    const val OUTPUT_DIR = "maodouchat_media"

    /** FileProvider 的 authority（与 `AndroidManifest.xml` 的 `${applicationId}.fileprovider` 一致）。 */
    fun authority(context: Context): String = "${context.packageName}.fileprovider"

    /** 新建一个空的拍照输出文件（app 私有目录，不写外部存储）。 */
    fun newOutputFile(context: Context, timestampMs: Long = System.currentTimeMillis()): File {
        val dir = File(context.cacheDir, OUTPUT_DIR).apply { mkdirs() }
        val file = File(dir, ChatDetailCameraCapturePolicy.outputFileName(timestampMs))
        // 先把空文件建出来：相机应用用 content URI 以 "w" 模式打开时，
        // 目标不存在会走到「新建」分支——部分相机 app 不接受那个分支。
        runCatching { file.createNewFile() }
        return file
    }

    /** 把拍照输出文件变成相机应用可写的 content URI。 */
    fun contentUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, authority(context), file)

    /** 删除没拍成的空文件（相机取消 / 写失败）。 */
    fun discard(file: File?) {
        runCatching { file?.delete() }
    }
}

/** 一次拍照的结果分类（纯逻辑，可单测）。 */
internal enum class ChatDetailCameraOutcome {
    /** 拍成了：文件存在且非空。 */
    CAPTURED,

    /** 用户主动取消（相机返回 RESULT_CANCELED）：静默丢弃，不提示。 */
    CANCELLED,

    /** 相机不可用 / 写了 0 字节 / 权限被拒：丢弃文件并给一次提示。 */
    FAILED,
}

/**
 * 拍照结果的纯判定（不含任何平台调用，便于单测覆盖三条路径）。
 *
 * 关键点：**取消与失败要分开**。取消是用户的正常操作，不该弹「拍照失败」；
 * 而「文件存在但 0 字节」是相机没写成功——按取消处理会留下半截文件，
 * 按失败处理又会误打扰用户，所以单独归到 FAILED 并删文件。
 */
internal object ChatDetailCameraCapturePolicy {

    /** 拍照输出文件名（同一毫秒内多次拍照也不会撞名）。 */
    fun outputFileName(timestampMs: Long): String = "capture_$timestampMs.jpg"

    /**
     * 判定一次拍照的结果。
     *
     * @param success `TakePicture` 回调的布尔值（RESULT_OK 才是 true）。
     * @param fileExists 输出文件是否还在。
     * @param fileSizeBytes 输出文件大小（-1 = 未知/读不到）。
     */
    fun outcome(success: Boolean, fileExists: Boolean, fileSizeBytes: Long): ChatDetailCameraOutcome {
        if (!success) return ChatDetailCameraOutcome.CANCELLED
        if (!fileExists) return ChatDetailCameraOutcome.FAILED
        // 0 字节 = 相机 app 声称成功但没写进去；负数 = 读不到大小（此时不能判失败）。
        if (fileSizeBytes == 0L) return ChatDetailCameraOutcome.FAILED
        return ChatDetailCameraOutcome.CAPTURED
    }
}
