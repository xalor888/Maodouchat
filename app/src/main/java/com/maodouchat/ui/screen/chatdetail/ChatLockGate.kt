package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.domain.messaging.ChatPinUnlockPolicy
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.security.findActivity

/**
 * 会话 PIN 锁屏：4-8 位数字 PIN，解锁后才能进入 ChatDetail
 */
@Composable
fun ChatLockGate(
    chatName: String,
    onUnlock: (pin: String, onResult: (Boolean) -> Unit) -> Unit,
    onForgotPin: () -> Unit = {}
) {
    // P0-02：PIN 输入表面由 ChatLockGate 自己统一兜底 FLAG_SECURE。
    // 任何宿主页面（ChatDetail / MediaCenter / AiTasks / Starred）只要组合本门闩即自动受保护。
    val context = LocalContext.current
    DisposableEffect(context) {
        val activity = context.findActivity() as? com.maodouchat.MainActivity
        activity?.notifyChatLockSurfaceChanged(true)
        // MainActivity 的路由 LaunchedEffect 在进入 chat_detail 时会把 onChatLockSurface 复位为
        // false（只按密聊路由重算）。下一帧再钉一次，确保 PIN 表面最终处于 FLAG_SECURE。
        val decorView = activity?.window?.decorView
        val reassert = Runnable { activity?.notifyChatLockSurfaceChanged(true) }
        decorView?.post(reassert)
        onDispose {
            decorView?.removeCallbacks(reassert)
            activity?.notifyChatLockSurfaceChanged(false)
        }
    }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf(false) }
    val wrongPinText = stringResource(R.string.chat_lock_wrong_pin)
    val pinLengthText = stringResource(R.string.chat_lock_pin_length)

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(MaodouDesign.Spacing.xxl)
        ) {
            Box(
                modifier = Modifier.size(MaodouDesign.Size.taskIcon).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.controlDense))
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            Text(stringResource(R.string.chat_lock_title), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
            Text(stringResource(R.string.chat_lock_enter_pin, chatName), style = MaterialTheme.typography.bodyMedium, color = LocalChatPalette.current.textSecondary)
            Spacer(modifier = Modifier.height(MaodouDesign.Size.iconWide))

            Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)) {
                repeat(ChatPinUnlockPolicy.MAX_PIN_LENGTH) { i ->
                    val filled = i < pin.length
                    Box(
                        modifier = Modifier
                            .size(width = MaodouDesign.Size.leadingTileSize, height = MaodouDesign.Size.controlTile)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(MaodouDesign.Radius.sm))
                            .background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (filled) Text("•", color = MaterialTheme.colorScheme.onPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            error?.let {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Size.iconWide))
            NumberPad(
                onDigit = { d ->
                    if (pin.length < 8) {
                        pin += d
                        error = null
                    }
                },
                onBackspace = { if (pin.isNotEmpty()) pin = pin.dropLast(1) },
                onSubmit = {
                    if (verifying) {
                        // 等待异步 PIN 校验结果，防连点重复提交
                    } else if (pin.length in 4..8) {
                        verifying = true
                        onUnlock(pin) { ok ->
                            verifying = false
                            if (ok) {
                                pin = ""
                                error = null
                            } else {
                                error = wrongPinText
                                pin = ""
                            }
                        }
                    } else {
                        error = pinLengthText
                    }
                }
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            TextButton(onClick = onForgotPin) { Text(stringResource(R.string.chat_lock_forgot_pin), color = LocalChatPalette.current.textSecondary) }
        }
    }
}

@Composable
private fun NumberPad(
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit
) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("", "0", "DEL")
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.lg)) {
                row.forEach { key ->
                    when (key) {
                        "" -> Spacer(modifier = Modifier.size(MaodouDesign.Size.lockAvatar))
                        "DEL" -> Box(
                            modifier = Modifier.size(MaodouDesign.Size.lockAvatar).clip(CircleShape).background(MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.Center
                        ) {
                            IconButton(onClick = onBackspace) {
                                Icon(Icons.AutoMirrored.Outlined.Backspace, contentDescription = stringResource(R.string.chat_lock_delete_digit), tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        else -> Box(
                            modifier = Modifier
                                .size(MaodouDesign.Size.lockAvatar)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surface)
                                .clickableNumber { onDigit(key) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(key, color = MaterialTheme.colorScheme.onSurface, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Box(
            modifier = Modifier
                .height(MaodouDesign.Size.minTouchTarget)
                .width(MaodouDesign.Size.pickerHeight)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(MaodouDesign.Radius.sheet))
                .background(MaterialTheme.colorScheme.primary)
                .clickableNumber { onSubmit() },
            contentAlignment = Alignment.Center
        ) {
            Text(stringResource(R.string.chat_lock_unlock), color = MaterialTheme.colorScheme.onPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Modifier.clickableNumber(onClick: () -> Unit): Modifier =
    this.clickable { onClick() }
