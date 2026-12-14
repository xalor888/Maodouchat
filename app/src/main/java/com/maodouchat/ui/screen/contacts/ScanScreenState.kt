@file:Suppress("DEPRECATION")

package com.maodouchat.ui.screen.contacts

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.groups.QrScanFeedbackPolicy
import com.maodouchat.core.model.QrTarget
import com.maodouchat.core.session.SafetyScanResult
import com.maodouchat.domain.messaging.SafetyScanStatusKind
import com.maodouchat.domain.messaging.safetyScanStatusKind
import com.maodouchat.domain.contacts.QrScanFeedbackLabelKind
import com.maodouchat.domain.contacts.qrScanFeedbackLabelKind
import com.maodouchat.core.model.User
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.util.QrCodeGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.maodouchat.domain.groups.Feedback
import kotlin.math.roundToInt

/**
 * 扫一扫页的可变状态与结果处理：从 ScanScreen 拆出的非 UI 簇。
 * 所有 state 原先是 ScanScreen 内的 remember 局部变量，语义不变（remember 一次、读写触发重组）。
 */
internal class ScanScreenUiState(
    val context: Context,
    val scope: CoroutineScope,
    val onBack: () -> Unit,
    val onAddContact: (User) -> Unit,
    val onOpenChat: (String) -> Unit,
    val onJoinGroupInvite: (inviteCode: String) -> Unit,
    val safetyTrustedMsg: String,
    val safetyTrustFailedMsg: String,
) {
    var scannedTarget by mutableStateOf<QrTarget?>(null)
    var scannedUser by mutableStateOf<User?>(null)
    var scannedUserError by mutableStateOf<String?>(null)
    var scannedUserFriendBusy by mutableStateOf(false)
    var scannedUserFriendMessage by mutableStateOf<String?>(null)
    var safetyScanResult by mutableStateOf<SafetyScanResult?>(null)
    var invalidQr by mutableStateOf(false)
    var loading by mutableStateOf(false)

    // 扫码结果统一入口：页内嵌入扫码 / 相册解码 / 旧 CaptureActivity 三路共用。
    // 原先是 ScanScreen 内的 lambda，捕获的 state 全部收进本类，逻辑逐字保留。
    fun handleScanResult(raw: String) {
        val target = QrCodeGenerator.parsePayload(raw)
        invalidQr = false
        if (target == null) {
            scannedTarget = null
            scannedUser = null
            scannedUserError = null
            scannedUserFriendBusy = false
            scannedUserFriendMessage = null
            safetyScanResult = null
            invalidQr = true
            return
        }
        when (target) {
            is QrTarget.Chat -> onOpenChat(target.chatId)
            is QrTarget.ChatInvite -> {
                // QR 邀请与深链统一经 JoinGroupInvite 路由，不再页内直调 join API。
                onJoinGroupInvite(target.token)
            }
            is QrTarget.Safety -> {
                scannedTarget = target
                loading = true
                scope.launch {
                    try {
                        // 核验决策收进非 ui 的 QrSafetyScanEvaluator（含 app 单例/信号访问），
                        // 本处只做「QrTarget → 请求」「状态 → 结果」的映射。
                        val currentUserId = com.maodouchat.session.CurrentSession.ownerUserId()
                        val result = withContext(Dispatchers.IO) {
                            val status = com.maodouchat.core.session.QrSafetyScanEvaluator.evaluate(
                                request = com.maodouchat.core.session.SafetyScanRequest(
                                    ownerUserId = target.ownerUserId,
                                    ownerDeviceId = target.ownerDeviceId,
                                    peerUserId = target.peerUserId,
                                    peerDeviceId = target.peerDeviceId,
                                    ownerIdentityFingerprint = target.ownerIdentityFingerprint,
                                    peerIdentityFingerprint = target.peerIdentityFingerprint,
                                    safetyCode = target.safetyCode,
                                ),
                                currentUserId = currentUserId,
                                signal = com.maodouchat.security.SignalIdentityAccess,
                            )
                            SafetyScanResult(target, status)
                        }
                        safetyScanResult = result
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        loading = false
                        throw error
                    } finally {
                        loading = false
                    }
                }
            }
            is QrTarget.User -> {
                scannedTarget = target
                scannedUserError = null
                scannedUserFriendBusy = false
                scannedUserFriendMessage = null
                loading = true
                // 解析对方资料（用页面的 CoroutineScope，离开页面会自动取消）
                val scanOwnerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
                scope.launch {
                    try {
                        val userRepo = com.maodouchat.data.repository.AppRepositories.users
                        val cached = userRepo.getUserById(target.userId)
                        if (cached != null) scannedUser = cached
                        if (!com.maodouchat.session.CurrentSession.hasSession()) {
                            if (cached == null) {
                                scannedUserError = qrScanMessage(context, QrScanFeedbackPolicy.forSessionExpired())
                            }
                            return@launch
                        }
                        if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                            expectedUserId = scanOwnerUserId,
                        )
                        ) {
                            if (cached == null) {
                                scannedUserError = qrScanMessage(context, QrScanFeedbackPolicy.forSessionExpired())
                            }
                            return@launch
                        }
                        // 按 id 定向查询：全量 getUsers() 会把「有效用户码」误判为「查不到用户」，
                        // 且无法区分网络错误。
                        com.maodouchat.data.repository.UserNetworkRepository().user(userId = target.userId).onSuccess { dto ->
                            if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                                expectedUserId = scanOwnerUserId,
                            )
                            ) {
                                return@onSuccess
                            }
                            val u = User(dto.id, dto.name, dto.avatar, dto.email, dto.isOnline, dto.status, lastSeen = dto.lastSeen)
                            scannedUser = u
                            userRepo.insertUsers(listOf(u))
                        }.onFailure { error ->
                            // 网络错误保留缓存，不覆盖为「查不到用户」；无缓存时给出具体错误。
                            if (cached == null) {
                                val api = error as? ApiException
                                scannedUserError = qrScanMessage(
                                    context,
                                    QrScanFeedbackPolicy.forUserLookup(
                                        httpStatus = api?.statusCode,
                                        isNetwork = api?.kind == ApiFailureKind.NETWORK,
                                        isTimeout = api?.kind == ApiFailureKind.TIMEOUT
                                    )
                                )
                            }
                        }
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        loading = false
                        throw error
                    } finally {
                        loading = false
                    }
                }
            }
        }
    }

    /** 安全码核验结果文案。 */
    @Composable
    // 资源字符串均在回调/协程内读取，非组合作用域
    @SuppressLint("LocalContextGetResourceValueCall")
    fun safetyScanMessage(result: SafetyScanResult): String {
        val (kind, deviceId) = safetyScanStatusKind(
            result.status,
            result.target.peerDeviceId,
            result.target.ownerDeviceId
        )
        val res = when (kind) {
            SafetyScanStatusKind.SESSION_EXPIRED -> R.string.error_session_expired
            SafetyScanStatusKind.WRONG_ACCOUNT -> R.string.contacts_safety_wrong_account
            SafetyScanStatusKind.WRONG_DEVICE -> R.string.contacts_safety_use_device
            SafetyScanStatusKind.NO_SESSION -> R.string.contacts_safety_no_session
            SafetyScanStatusKind.WRONG_DEVICE_QR -> R.string.contacts_safety_wrong_device_qr
            SafetyScanStatusKind.FINGERPRINT_MATCH -> R.string.contacts_safety_fingerprint_match
            SafetyScanStatusKind.FINGERPRINT_MISMATCH -> R.string.contacts_safety_fingerprint_mismatch
            SafetyScanStatusKind.INVALID_CODE -> R.string.contacts_safety_invalid_code
            SafetyScanStatusKind.CODE_MATCH -> R.string.contacts_safety_code_match
            SafetyScanStatusKind.CODE_MISMATCH -> R.string.contacts_safety_code_mismatch
        }
        return if (deviceId == null) stringResource(res) else stringResource(res, deviceId)
    }

    /** 扫码反馈策略 → 用户可读文案。 */
    fun qrScanMessage(context: Context, feedback: Feedback): String =
        when (qrScanFeedbackLabelKind(feedback.kind)) {
            QrScanFeedbackLabelKind.INVALID_PAYLOAD -> context.getString(R.string.contacts_invalid_qr_message)
            QrScanFeedbackLabelKind.SESSION_EXPIRED -> context.getString(R.string.error_session_expired)
            QrScanFeedbackLabelKind.USER_NOT_FOUND -> context.getString(R.string.contacts_user_not_found_hint)
            QrScanFeedbackLabelKind.INVITE_INVALID_OR_EXPIRED -> context.getString(R.string.contacts_invite_invalid_or_expired)
            QrScanFeedbackLabelKind.INVITE_BLOCKED -> context.getString(R.string.contacts_invite_blocked)
            QrScanFeedbackLabelKind.GROUP_FULL -> context.getString(R.string.contacts_invite_group_full)
            QrScanFeedbackLabelKind.NETWORK -> context.getString(R.string.contacts_invite_network)
            QrScanFeedbackLabelKind.UNKNOWN -> context.getString(R.string.contacts_join_group_failed)
        }

    /**
     * 从相册图片解码 QR（zxing core，本地无需网络）。
     * 大图先按原始宽高等比缩放到最长边 ≤1600（避免拉伸变形与 OOM）；解码失败/无码返回 null。
     */
    fun decodeQrFromImage(context: Context, uri: Uri): String? = runCatching {
        val bitmap: Bitmap = if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.graphics.ImageDecoder.decodeBitmap(
                android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
            ) { decoder, info, _ ->
                val target = ScanImageScalePolicy.scaleToMaxSide(info.size.width, info.size.height)
                if (target != null &&
                    (target.width != info.size.width || target.height != info.size.height)
                ) {
                    decoder.setTargetSize(target.width, target.height)
                }
                decoder.setMutableRequired(true)
            }
        } else {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
            boundsStream.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth <= 0 || options.outHeight <= 0) return@runCatching null
            val sample = ScanImageScalePolicy.sampleSizeFor(options.outWidth, options.outHeight)
            val realOptions = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val decodeStream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
            decodeStream.use { android.graphics.BitmapFactory.decodeStream(it, null, realOptions) }
                ?: return@runCatching null
        }
        try {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return@runCatching null
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val source = com.google.zxing.RGBLuminanceSource(w, h, pixels)
            val reader = com.google.zxing.MultiFormatReader().apply {
                setHints(mapOf(com.google.zxing.DecodeHintType.POSSIBLE_FORMATS to listOf(com.google.zxing.BarcodeFormat.QR_CODE)))
            }
            // 先 Hybrid 二值化解码，失败后换 GlobalHistogram 再试一次（截图/暗色背景兼容）
            runCatching { reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))) }
                .recoverCatching { reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.GlobalHistogramBinarizer(source))) }
                .getOrThrow()
                .text
        } finally {
            // getPixels 已复制像素，解码结束（含提前 return/异常）后回收原生位图
            bitmap.recycle()
        }
    }.getOrNull()
}

/**
 * 相册二维码图片的等比缩放纯策略（JVM 可测）。
 * 最长边 ≤ [MAX_SIDE]；非正尺寸/上限一律拒绝并交给调用方保持原样，避免除零与死循环。
 */
internal object ScanImageScalePolicy {
    const val MAX_SIDE = 1600

    data class Size(val width: Int, val height: Int)

    /** 等比缩放到最长边 ≤ [maxSide]；尺寸或上限非正时返回 null。 */
    fun scaleToMaxSide(width: Int, height: Int, maxSide: Int = MAX_SIDE): Size? {
        if (width <= 0 || height <= 0 || maxSide <= 0) return null
        val longest = maxOf(width, height)
        if (longest <= maxSide) return Size(width, height)
        val scale = maxSide.toDouble() / longest.toDouble()
        val scaledWidth = (width * scale).roundToInt().coerceIn(1, maxSide)
        val scaledHeight = (height * scale).roundToInt().coerceIn(1, maxSide)
        return Size(scaledWidth, scaledHeight)
    }

    /**
     * BitmapFactory 路径的 inSampleSize：按最长边倍增 2 的幂，直到降采样后最长边 ≤ [maxSide]。
     * 尺寸或上限非正时返回 1，避免除零与死循环。
     */
    fun sampleSizeFor(width: Int, height: Int, maxSide: Int = MAX_SIDE): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        val longest = maxOf(width, height)
        var sample = 1
        while (longest / sample > maxSide) sample *= 2
        return sample
    }
}
