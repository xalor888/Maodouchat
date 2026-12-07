package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.DisappearCountdownKind
import com.maodouchat.domain.messaging.DisappearingMessagePolicy
import com.maodouchat.domain.messaging.disappearCountdownKind
import com.maodouchat.domain.messaging.disappearCountdownRefreshDelayMs
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.MaodouDesign

/** 阅后即焚剩余时间文案；无期限或已过期返回 null。 */
@Composable
internal fun formatDisappearCountdown(expiresAt: Long?, nowMs: Long): String? {
    return when (val kind = disappearCountdownKind(expiresAt, nowMs)) {
        null -> null
        is DisappearCountdownKind.Seconds -> stringResource(R.string.disappear_countdown_s, kind.totalSec)
        is DisappearCountdownKind.Minutes -> stringResource(R.string.disappear_countdown_m, kind.minutes, kind.seconds)
        is DisappearCountdownKind.Hours -> stringResource(R.string.disappear_countdown_h, kind.hours, kind.minutes)
    }
}

/**
 * 是否真的需要渲染阅后即焚倒计时。
 *
 * 调用点先用它做条件调用：`DisappearCountdownLabel` 自己会 early-return，但一次
 * composable 调用本身就是一个冷组合 scope——普通文本行不该为它买单（第 10 轮 §12）。
 */
internal fun hasDisappearCountdown(expiresAt: Long?): Boolean = expiresAt != null && expiresAt > 0L

@Composable
internal fun DisappearCountdownLabel(
    expiresAt: Long?,
    isOwnMessage: Boolean,
    modifier: Modifier = Modifier
) {
    if (!hasDisappearCountdown(expiresAt)) return
    var nowMs by remember(expiresAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAt) {
        while (true) {
            nowMs = System.currentTimeMillis()
            val remaining = DisappearingMessagePolicy.remainingMs(expiresAt, nowMs)
            if (remaining <= 0L) break
            val delayMs = disappearCountdownRefreshDelayMs(remaining)
            kotlinx.coroutines.delay(delayMs)
        }
    }
    val label = formatDisappearCountdown(expiresAt, nowMs) ?: return
    val tokens = rememberBubblePaletteColors(isOwnMessage = isOwnMessage)
    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else tokens.accentColor,
        modifier = modifier
    )
}
