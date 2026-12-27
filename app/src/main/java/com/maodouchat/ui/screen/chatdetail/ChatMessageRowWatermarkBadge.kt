package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.watermark.InboundWatermarkBadgeResolver
import com.maodouchat.watermark.WatermarkInspection
import com.maodouchat.watermark.WatermarkSignatureStatus

/**
 * 聊天气泡下方可验证溯源水印徽标的 UI 渲染模型（留在 app UI 层，标注 `@Immutable` 以保证行跳过重组）。
 */
@Immutable
internal data class WatermarkBadgeUi(
    val senderId: String,
    val timestampMs: Long,
    val keyId: String,
    val keyIdShort: String,
    /** 三档签名结论（B5）：决定徽标图标、颜色与文案。 */
    val signatureStatus: WatermarkSignatureStatus = WatermarkSignatureStatus.UNSIGNED,
    /** 验签所用公钥指纹；未验签为 `null`。 */
    val signerKeyFingerprint: String? = null,
)

internal fun WatermarkInspection.toWatermarkBadgeUi(): WatermarkBadgeUi = WatermarkBadgeUi(
    senderId = senderId,
    timestampMs = timestampMs,
    keyId = keyId,
    keyIdShort = keyId.take(InboundWatermarkBadgeResolver.KEY_ID_SHORT_LENGTH),
    signatureStatus = signatureStatus,
    signerKeyFingerprint = signerKeyFingerprint,
)

/**
 * 气泡下方的极简「可验证溯源水印」徽标（仅在后台验签通过时组合，普通消息零额外 scope）。
 *
 * 对齐口径与 [ChatMessageRowPluginBadges] / [ChatMessageRowChannelViews] 一致：
 * 他人消息左对齐避开头像位，自己消息右对齐贴近气泡尾缘；全部尺寸/间距/圆角均取自 [MaodouDesign]。
 */
@Composable
internal fun ChatMessageRowWatermarkBadge(
    badge: WatermarkBadgeUi,
    isOwn: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.watermark_badge_label)
    val statusLabel = stringResource(
        when (badge.signatureStatus) {
            WatermarkSignatureStatus.VERIFIED -> R.string.watermark_badge_status_signed
            WatermarkSignatureStatus.INVALID -> R.string.watermark_badge_status_signature_invalid
            WatermarkSignatureStatus.UNSIGNED -> R.string.watermark_badge_status_hmac_only
        },
    )
    val icon = when (badge.signatureStatus) {
        WatermarkSignatureStatus.VERIFIED -> Icons.Outlined.VerifiedUser
        WatermarkSignatureStatus.INVALID -> Icons.Outlined.Warning
        WatermarkSignatureStatus.UNSIGNED -> Icons.Outlined.Lock
    }
    val tint = when (badge.signatureStatus) {
        WatermarkSignatureStatus.VERIFIED -> MaterialTheme.colorScheme.primary
        WatermarkSignatureStatus.INVALID -> MaterialTheme.colorScheme.error
        WatermarkSignatureStatus.UNSIGNED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    val borderColor = if (badge.signatureStatus == WatermarkSignatureStatus.INVALID) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        modifier = (if (isOwn) {
            Modifier.padding(
                top = MaodouDesign.Spacing.xxs,
                end = MaodouDesign.Spacing.rowGutter,
            )
        } else {
            Modifier.padding(
                top = MaodouDesign.Spacing.xxs,
                start = MaodouDesign.Size.composerButton,
            )
        })
            .clip(MaodouDesign.DesignShapes.full)
            .background(containerColor)
            .border(
                width = MaodouDesign.Stroke.hairline,
                color = borderColor,
                shape = MaodouDesign.DesignShapes.full,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(
                horizontal = MaodouDesign.Spacing.tight,
                vertical = MaodouDesign.Spacing.xxs,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$label $statusLabel"
            },
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = statusLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (badge.signatureStatus == WatermarkSignatureStatus.INVALID) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 点击水印徽标后弹出的验签详情对话框：展示发送方 ID、时间戳、完整 keyId 与诚实局限说明。
 */
@Composable
internal fun ChatDetailWatermarkBadgeDialog(
    badge: WatermarkBadgeUi,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.watermark_badge_detail_title),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                WatermarkDetailRow(
                    label = stringResource(R.string.watermark_badge_sender),
                    value = badge.senderId,
                )
                WatermarkDetailRow(
                    label = stringResource(R.string.watermark_badge_timestamp),
                    value = formatDateTime(context, badge.timestampMs),
                )
                WatermarkDetailRow(
                    label = stringResource(R.string.watermark_badge_key_id),
                    value = badge.keyId,
                )
                WatermarkDetailRow(
                    label = stringResource(R.string.watermark_badge_signature_status),
                    value = when (badge.signatureStatus) {
                        WatermarkSignatureStatus.VERIFIED -> stringResource(R.string.watermark_badge_status_signed)
                        WatermarkSignatureStatus.INVALID -> stringResource(R.string.watermark_badge_status_signature_invalid)
                        WatermarkSignatureStatus.UNSIGNED -> stringResource(R.string.watermark_badge_status_hmac_only)
                    },
                )
                badge.signerKeyFingerprint?.let { fingerprint ->
                    WatermarkDetailRow(
                        label = stringResource(R.string.watermark_badge_signer_fingerprint),
                        value = fingerprint,
                    )
                }
                Text(
                    text = stringResource(R.string.watermark_badge_honest_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textHint,
                    modifier = Modifier.padding(top = MaodouDesign.Spacing.xxs),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
private fun WatermarkDetailRow(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textHint,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
