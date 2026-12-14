package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.MessageSafetyScanner
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.ChatDateLabel
import com.maodouchat.domain.messaging.ForwardTargetName
import com.maodouchat.domain.messaging.ForwardTargetNamePolicy
import com.maodouchat.domain.messaging.MessageSafetyDetailKind
import com.maodouchat.domain.messaging.messageSafetyDetailKind
import com.maodouchat.ui.theme.MaodouDesign
import java.util.Date

/**
 * 从 ChatDetailScreen.kt 拆分的纯工具函数和小型 Composable。
 * 这些函数不依赖 ChatDetailScreen 的局部状态，可在同包内复用。
 */

// ── 纯函数 ────────────────────────────


internal fun forwardTargetName(context: Context, chat: Chat, currentUserId: String): String =
    when (val target = ForwardTargetNamePolicy.resolve(chat, currentUserId)) {
        is ForwardTargetName.GroupNamed -> target.name
        is ForwardTargetName.GroupCount -> context.resources.getQuantityString(R.plurals.chat_group_summary, target.count, target.count)
        is ForwardTargetName.Private -> target.name
        ForwardTargetName.PrivateFallback -> context.getString(R.string.chat_private)
    }

internal fun formatDateLabel(context: Context, timestamp: Long): String =
    when (ChatDateDisplay.dateLabelBucket(timestamp)) {
        ChatDateLabel.Today -> context.getString(R.string.chat_today)
        ChatDateLabel.Yesterday -> context.getString(R.string.chat_yesterday)
        ChatDateLabel.Date -> android.text.format.DateFormat.getMediumDateFormat(context).format(Date(timestamp))
    }

internal fun formatDateTime(context: Context, timestamp: Long): String =
    ChatDateDisplay.formatChatDateTime(timestamp, context.resources.configuration.locales[0])

// ── 小型 Composable ──────────────────

@Composable
internal fun AttachMenuItem(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onDisabledClick: () -> Unit = {},
) {
    val itemColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
    val itemAlpha = if (enabled) 0.10f else 0.05f
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .testTag(ChatAttachItemTestTag)
            // W35a：宽度交给内容自适应——原先写死 56dp，英文标签（"Send view once"）
            // 在 labelSmall 下要约 85dp，于是全部被省略号截断。min 56dp 保住单字
            // 标签（中文「图片」「文件」）的九宫格列宽，上限交给 Text 的 widthIn。
            .widthIn(min = MaodouDesign.Size.topBarCollapsedHeight)
            .clickable(onClick = if (enabled) onClick else onDisabledClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(MaodouDesign.Size.controlTile)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = itemAlpha), MaodouDesign.DesignShapes.control)
        ) {
            Icon(icon, contentDescription = label, tint = itemColor, modifier = Modifier.size(MaodouDesign.Size.iconMedium))
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = itemColor,
            // 两行才截断：单行时英文标签几乎全部放不下。
            maxLines = 2,
            modifier = Modifier.widthIn(max = MaodouDesign.Size.lockAvatar),
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

internal const val ChatAttachItemTestTag = "chatAttachItem"

@Composable
internal fun messageSafetyWarning(text: String, enabled: Boolean): String? {
    if (!enabled) return null
    val findings = remember(text) { MessageSafetyScanner.scan(text) }
    if (findings.isEmpty()) return null
    val primary = findings.first()
    // Android 的 getString(id, vararg) 忽略多余实参，所以统一把 host 传下去，
    // 只有「可疑链接（带主机）」那一支真的用到它。
    val (detailRes, host) = safetyDetailText(primary.code, primary.matched)
    val detail = if (host == null) stringResource(detailRes) else stringResource(detailRes, host)
    return stringResource(R.string.chat_safety_banner, detail)
}

/**
 * 安全告警码 → 详情文案（G162 从 `messageSafetyWarning` 抽出的纯映射）。
 *
 * 抽开之前这段 `when` 和 `stringResource` 耦在一起，只能靠仪器测试覆盖；
 * 现在返回 (资源 id, 是否带 host 实参) 二元组，普通 JVM 单测就能逐分支断言。
 *
 * `CODE_SUSPICIOUS_LINK` 按 `matched` 是否空白二选一：有主机时文案带上主机名，
 * 用户才知道是哪个链接可疑——漏了 host 会变成一句泛泛的「请谨慎点击」。
 */
internal fun safetyDetailText(code: String, matched: String?): Pair<Int, String?> {
    val (kind, host) = messageSafetyDetailKind(code, matched)
    val res = when (kind) {
        MessageSafetyDetailKind.SuspiciousLink -> R.string.chat_safety_suspicious_link
        MessageSafetyDetailKind.SuspiciousLinkHost -> R.string.chat_safety_suspicious_link_host
        MessageSafetyDetailKind.PaymentInducement -> R.string.chat_safety_payment
        MessageSafetyDetailKind.Impersonation -> R.string.chat_safety_impersonation
        MessageSafetyDetailKind.CredentialRequest -> R.string.chat_safety_credential
        MessageSafetyDetailKind.SensitiveData -> R.string.chat_safety_sensitive_data
        MessageSafetyDetailKind.Generic -> R.string.chat_safety_generic
    }
    return res to host
}

/**
 * G363：标题语义小助手——给屏级标题挂 `heading()`（TalkBack 标题导航）。
 * 供零松量上限文件（如 MediaCenterScreen）单 import 使用，避免为两个 semantics import 腾行数。
 */
internal fun androidx.compose.ui.Modifier.headingSemantics(): androidx.compose.ui.Modifier =
    this.semantics { heading() }
