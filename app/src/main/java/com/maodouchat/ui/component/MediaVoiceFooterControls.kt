package com.maodouchat.ui.component

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Primary

/**
 * 语音气泡状态行的尾部控件（倍速切换 + 听筒/扬声器切换）。
 *
 * 从 `MediaVoiceBubble` 抽出，避免那个热点文件继续增长；渲染与行为保持原样。
 */
@Composable
internal fun VoiceSpeedControls(
    isOwnMessage: Boolean,
    messageId: String,
    mediaContent: String,
    speedLabel: String,
    earpiece: Boolean,
    isThisActive: Boolean,
    enabled: Boolean,
    context: Context,
) {
    if (!enabled) return
    Text(
        text = speedLabel,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = if (isOwnMessage) LocalSentBubbleContent.current else Primary,
        modifier = Modifier
            .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
            .clickable {
                com.maodouchat.util.VoicePlayer.ensureContext(context)
                if (!isThisActive) {
                    com.maodouchat.util.VoicePlayer.play(messageId, mediaContent, context)
                }
                com.maodouchat.util.VoicePlayer.cycleSpeed()
            }
            .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.xxs)
    )
    // 无障碍：可见字形只有「S」/「T」，TalkBack 念不出是扬声器还是听筒——补一条名字。
    val routeLabel = stringResource(if (earpiece) R.string.message_voice_earpiece else R.string.message_voice_speaker)
    Text(
        text = if (earpiece) "T" else "S",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = if (isOwnMessage) LocalSentBubbleContent.current else Primary,
        modifier = Modifier
            .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
            .clickable(onClickLabel = stringResource(if (earpiece) R.string.message_voice_speaker else R.string.message_voice_earpiece)) {
                com.maodouchat.util.VoicePlayer.ensureContext(context)
                com.maodouchat.util.VoicePlayer.toggleEarpiece(context)
            }
            .semantics { contentDescription = routeLabel }
            .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.xxs),
    )
}
