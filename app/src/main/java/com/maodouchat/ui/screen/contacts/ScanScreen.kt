@file:Suppress("DEPRECATION")

package com.maodouchat.ui.screen.contacts

import com.maodouchat.util.RuntimeFlags
import android.annotation.SuppressLint
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maodouchat.R
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.maodouchat.core.model.User
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.MaodouchatTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 扫一扫页 — 调用系统级 ZXing CaptureActivity 扫描，解析后：
 *  - "maodouchat:user:<id>" → 显示对方资料弹窗，提供"加好友"
 *  - "maodouchat:chat:<id>" → 跳到对应聊天
 *
 * 状态与结果处理已拆入 [ScanScreenUiState]，结果弹窗拆入 [ScanResultDialogs]；
 * 本文件只留页面骨架（扫码器 UI、底部操作区、launcher 接线）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
// 资源字符串均在回调/协程内读取，非组合作用域
@SuppressLint("LocalContextGetResourceValueCall")
fun ScanScreen(
    onBack: () -> Unit = {},
    onAddContact: (User) -> Unit = {},
    onOpenChat: (String) -> Unit = {},
    onJoinGroupInvite: (inviteCode: String) -> Unit = {},
) {
    val context = LocalContext.current
    if (!RuntimeFlags.isEnabled(context, RuntimeFlags.QR_CODE)) {
        MaodouDialog(
            onDismissRequest = onBack,
            confirmButton = {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.common_back), color = MaterialTheme.colorScheme.primary)
                }
            },
            title = stringResource(R.string.contacts_scan_align),
            message = stringResource(R.string.qr_code_disabled),
        )
        return
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val scanAlignPrompt = stringResource(R.string.contacts_scan_align)
    val state = remember {
        ScanScreenUiState(
            context = context,
            scope = scope,
            onBack = onBack,
            onAddContact = onAddContact,
            onOpenChat = onOpenChat,
            onJoinGroupInvite = onJoinGroupInvite,
            safetyTrustedMsg = context.getString(R.string.contacts_safety_trusted),
            safetyTrustFailedMsg = context.getString(R.string.contacts_safety_trust_failed),
        )
    }

    // 旧 CaptureActivity 兑底路径（保留可用，主入口已改为页内嵌入扫码）
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@rememberLauncherForActivityResult
        state.handleScanResult(raw)
    }
    // 相册图片 QR 解码（Photo Picker 免权限，zxing core 本地解码）
    var decodingGallery by remember { mutableStateOf(false) }
    val galleryQrLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        decodingGallery = true
        scope.launch {
            val text = withContext(Dispatchers.IO) { state.decodeQrFromImage(context, uri) }
            decodingGallery = false
            if (text == null) {
                Toast.makeText(context, context.getString(R.string.contacts_gallery_qr_not_found), Toast.LENGTH_SHORT).show()
            } else {
                state.handleScanResult(text)
            }
        }
    }
    // 相机权限状态（页内预览需要）
    var cameraGranted by remember {
        mutableStateOf(context.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { cameraGranted = it }
    val lifecycleOwner = LocalLifecycleOwner.current

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text(stringResource(R.string.contacts_scan), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() }) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(MaodouDesign.Size.iconWide))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
        )

        // 页内嵌入扫码器（替代第三方复古 CaptureActivity 页面），实时预览 + 自定义观感
        Box(modifier = Modifier.weight(1f).fillMaxWidth().background(androidx.compose.ui.graphics.Color.Black)) {
            if (cameraGranted) {
                val barcodeView = remember {
                    com.journeyapps.barcodescanner.DecoratedBarcodeView(context).apply {
                        setStatusText("")
                        barcodeView.decoderFactory = com.journeyapps.barcodescanner.DefaultDecoderFactory(listOf(com.google.zxing.BarcodeFormat.QR_CODE))
                    }
                }
                val scanConsumed = remember { mutableStateOf(false) }
                // 任一结果弹窗可见（加载中/资料/无效码/安全码）都不恢复扫描
                val dialogVisible =
                    state.scannedTarget != null || state.invalidQr || state.loading || state.safetyScanResult != null
                val dialogVisibleState = rememberUpdatedState(dialogVisible)

                // 唯一相机开关：生命周期事件和弹窗关闭后的重新武装都只经这里判定 pause/resume，
                // 避免两处 Effect 各自调 resume() 抢状态。
                val syncCamera: (Lifecycle.Event) -> Unit = remember(barcodeView) {
                    { event ->
                        when {
                            ScanCameraPolicy.shouldPause(event) -> barcodeView.pause()
                            ScanCameraPolicy.shouldResume(
                                event = event,
                                cameraGranted = cameraGranted,
                                scanConsumed = scanConsumed.value,
                                dialogVisible = dialogVisibleState.value,
                            ) -> barcodeView.resume()
                        }
                    }
                }

                DisposableEffect(barcodeView, lifecycleOwner) {
                    barcodeView.decodeContinuous { result ->
                        if (!scanConsumed.value && !result.text.isNullOrBlank()) {
                            scanConsumed.value = true
                            barcodeView.pause()
                            state.handleScanResult(result.text)
                        }
                    }
                    val observer = LifecycleEventObserver { _, event -> syncCamera(event) }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        barcodeView.pause()
                    }
                }
                // 结果弹窗关闭后重新武装扫描；恢复仍交给 syncCamera（退到后台时不恢复，等下一次 ON_START/ON_RESUME）
                LaunchedEffect(dialogVisible) {
                    if (!dialogVisible) {
                        scanConsumed.value = false
                        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            syncCamera(Lifecycle.Event.ON_START)
                        }
                    }
                }
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { barcodeView },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(MaodouDesign.Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.primaryButtonHeight))
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
                    Text(stringResource(R.string.contacts_camera_permission_needed), style = MaterialTheme.typography.bodyMedium, color = androidx.compose.ui.graphics.Color.White)
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
                    MaodouButton(
                        onClick = { cameraPermLauncher.launch(android.Manifest.permission.CAMERA) },
                        style = MaodouButtonStyle.Filled,
                    ) {
                        Text(stringResource(R.string.contacts_camera_grant))
                    }
                }
            }
            if (decodingGallery) {
                Box(modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // 底部操作区：从相册选择 + 传统扫描兑底
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)
        ) {
            MaodouButton(
                onClick = { galleryQrLauncher.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                style = MaodouButtonStyle.Outlined,
                modifier = Modifier.weight(1f).height(MaodouDesign.Size.minTouchTarget)
            ) {
                Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
                Text(stringResource(R.string.contacts_scan_from_gallery))
            }
            if (!cameraGranted) {
                MaodouButton(
                    onClick = {
                        val options = ScanOptions().apply {
                            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            setPrompt(scanAlignPrompt)
                            setBeepEnabled(true)
                            setOrientationLocked(false)
                            setBarcodeImageEnabled(false)
                        }
                        scanLauncher.launch(options)
                    },
                    style = MaodouButtonStyle.Filled,
                    modifier = Modifier.weight(1f).height(MaodouDesign.Size.minTouchTarget)
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
                    Text(stringResource(R.string.contacts_start_scan))
                }
            }
        }
    }

    ScanResultDialogs(state)
}

@androidx.compose.ui.tooling.preview.Preview
@Composable
private fun PreviewScanScreen() {
    MaodouchatTheme { ScanScreen() }
}

/**
 * 扫码页相机生命周期纯策略：给定生命周期事件与门控状态，决定 pause()/resume()。
 * 独立成纯函数以便 JVM 单测覆盖完整真值表（Composable 内只做接线）。
 */
internal object ScanCameraPolicy {
    /** 退到后台（ON_PAUSE / ON_STOP）必须释放相机与解码线程。 */
    fun shouldPause(event: Lifecycle.Event): Boolean =
        event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP

    /** 回到前台（ON_START / ON_RESUME）时，仅在已授权、未消费结果且无弹窗遮挡时才恢复。 */
    fun shouldResume(
        event: Lifecycle.Event,
        cameraGranted: Boolean,
        scanConsumed: Boolean,
        dialogVisible: Boolean,
    ): Boolean =
        (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) &&
            cameraGranted &&
            !scanConsumed &&
            !dialogVisible
}
