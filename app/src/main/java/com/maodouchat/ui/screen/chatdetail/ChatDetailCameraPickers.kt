package com.maodouchat.ui.screen.chatdetail

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.io.File

/**
 * 拍照（`ACTION_IMAGE_CAPTURE`）的持有类。
 *
 * 单独一个文件、而不是并进 `ChatDetailPickers.kt`：那份是「既有 9 个入口」的清单
 * （图片/视频/文件/GIF/权限），拍照是**另一个族**——它自带「权限要先申请」
 * 「失败要静默」「输出文件要回收」这些新语义，混进去反而看不清边界。
 */
internal class ChatDetailCameraPickers(
    /** 调起相机（已授权则直接拍，否则先申请权限）。 */
    val launchCamera: () -> Unit,
)

/** 一次拍照过程中的临时状态（回调时才知道输出文件是哪个）。 */
private class ChatDetailCameraCaptureHolder {
    var pendingFile: File? = null
}

/**
 * 拍照入口。
 *
 * **为什么必须先申请运行时权限**：本项目的 `AndroidManifest.xml` 已经声明了
 * `android.permission.CAMERA`（视频通话要用），而按 Android 官方文档，
 * 「声明了 CAMERA 但未授予时调用 `ACTION_IMAGE_CAPTURE` 会抛 `SecurityException`」。
 * 所以必须把「申请 → 授权 → 拍照 → 回调」整条链接通，不能指望系统相机兜住。
 *
 * **失败为什么必须静默**：用户按返回键（取消）、设备没有相机应用、权限被拒，
 * 三种情况都不能崩，也不能留下 0 字节的垃圾文件。
 */
@Composable
internal fun rememberChatDetailCameraPickers(
    onCameraCaptured: (Uri) -> Unit,
    /** 相机不可用 / 权限被拒 / 拍摄失败：给一次提示后安静退回。 */
    onCameraUnavailable: () -> Unit,
): ChatDetailCameraPickers {
    val context = LocalContext.current
    val captured by rememberUpdatedState(onCameraCaptured)
    val unavailable by rememberUpdatedState(onCameraUnavailable)
    val captureHolder = remember { ChatDetailCameraCaptureHolder() }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val file = captureHolder.pendingFile
        captureHolder.pendingFile = null
        val size = file?.let { runCatching { it.length() }.getOrDefault(-1L) } ?: -1L
        when (ChatDetailCameraCapturePolicy.outcome(success, file != null, size)) {
            ChatDetailCameraOutcome.CAPTURED -> file?.let {
                captured(ChatDetailCameraCapture.contentUri(context, it))
            }
            // 用户按了返回键：静默丢掉空文件，不弹提示。
            ChatDetailCameraOutcome.CANCELLED -> ChatDetailCameraCapture.discard(file)
            ChatDetailCameraOutcome.FAILED -> {
                ChatDetailCameraCapture.discard(file)
                unavailable()
            }
        }
    }

    /** 真正开始拍照：建输出文件 → 换 content URI → 调起相机。 */
    val startCapture: (ActivityResultLauncher<Uri>) -> Unit = remember(context) {
        { launcher ->
            val file = ChatDetailCameraCapture.newOutputFile(context)
            captureHolder.pendingFile = file
            runCatching {
                launcher.launch(ChatDetailCameraCapture.contentUri(context, file))
            }.onFailure {
                captureHolder.pendingFile = null
                ChatDetailCameraCapture.discard(file)
                unavailable()
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCapture(takePictureLauncher)
        } else {
            unavailable()
        }
    }

    return ChatDetailCameraPickers(
        launchCamera = {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startCapture(takePictureLauncher)
            } else {
                runCatching {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }.onFailure { unavailable() }
            }
        },
    )
}
