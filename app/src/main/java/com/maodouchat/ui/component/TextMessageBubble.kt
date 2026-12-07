package com.maodouchat.ui.component

import com.maodouchat.util.RuntimeFlags
import com.maodouchat.domain.conversation.CaptureAlertPolicy
import com.maodouchat.domain.groups.GroupPlayPolicy
import com.maodouchat.domain.messaging.ReplyPreview
import android.annotation.SuppressLint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.core.model.MessageType
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.OnSurface
import com.maodouchat.ui.theme.Primary
import com.maodouchat.ui.theme.TextHint
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.navigation.AppLinkOpener
import com.maodouchat.domain.messaging.MarkdownDetectionPolicy
import com.maodouchat.ui.theme.MaodouDesign

@Composable
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串均在回调/协程内读取，非组合作用域
internal fun TextBubble(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    showSenderName: Boolean,
    isGroupEdge: Boolean,
    senderName: String?,
    mentionedUserIds: List<String> = emptyList(),
    replyToPreview: ReplyPreview? = null,
    onReply: ((Message) -> Unit)? = null,
    onReplyPreviewClick: ((Message) -> Unit)? = null,
    onBoundsMeasured: ((IntOffset, IntSize) -> Unit)? = null,
    translationText: String? = null,
    isTranslating: Boolean = false,
    isAiAssisted: Boolean = false,
    currentUserId: String? = null,
    safetyWarning: String? = null,
    onDismissSafety: (() -> Unit)? = null,
    onReactionClick: ((String) -> Unit)? = null,
    onPollVote: ((String, Int) -> Unit)? = null,
    secretChatId: String? = null,
    onInlineKeyboardClick: ((String, String) -> Unit)? = null,
    /** 1.17：点击消息内联系人名片 → 打开该用户资料。 */
    onContactCardClick: ((String) -> Unit)? = null,
    /** 1.44：点击消息发送者名称 → 打开其资料。 */
    onSenderClick: ((String) -> Unit)? = null,
    /** 9.1xx：点击已读状态图标（✓✓）→ 打开阅读详情。 */
    onStatusClick: ((Message) -> Unit)? = null,
    /** 0.65：发送者群内角色（群主/管理员徽章，仅群聊显示）。 */
    memberRole: String? = null,
    showStatusIcon: Boolean = true
) {
    val displayBody = if (presentation.requiresDecryptPlaceholder) {
        stringResource(R.string.chat_decrypt_pending)
    } else {
        presentation.body
    }
    val palette = LocalChatPalette.current
    // 12.5：TG 式动态气泡宽度——TG ChatMessageCell.java:7401（手机：min(父宽, 屏高) − 80dp）
    // 与 :7399（平板：getMinTabletSide() − 80dp，同为 min(宽, 高)）；不再是 9.252 的
    // 「屏宽 × 0.78、封顶 480dp」——口径见 resolveBubbleMaxWidth()
    val bubbleMaxWidth = resolveBubbleMaxWidth()
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start
    ) {
        if (!isOwnMessage && senderName != null && showSenderName) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = MaodouDesign.Size.composerButton, bottom = MaodouDesign.Spacing.xxs)
            ) {
                Text(
                    text = senderName,
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalChatPalette.current.textHint,
                    modifier = Modifier.clickable(enabled = onSenderClick != null) {
                        onSenderClick?.invoke(message.senderId)
                    }
                )
                when (memberRole) {
                    "OWNER" -> RoleBadge(stringResource(R.string.chat_role_owner), owner = true)
                    "ADMIN" -> RoleBadge(stringResource(R.string.chat_role_admin), owner = false)
                    else -> Unit
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (isOwnMessage) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom
        ) {
            if (!isOwnMessage) {
                if (showAvatar) {
                    Avatar(
                        name = senderName ?: "?",
                        size = AvatarSize.SM,
                    )
                } else {
                    Spacer(modifier = Modifier.width(MaodouDesign.Size.controlDense))
                }
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            }
            Column(
                horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start,
                modifier = Modifier.widthIn(max = bubbleMaxWidth)
            ) {
            // 0.67 新功能：已转发标记（E2EE meta 内传输，密聊转发仅标记不露来源名）
            val forwardedFrom = presentation.meta.forwardedFrom
            if (forwardedFrom != null) {
                Text(
                    text = stringResource(R.string.message_forwarded_from, forwardedFrom),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.xs, bottom = MaodouDesign.Spacing.xxs)
                )
            }

            if (replyToPreview != null) {
                ReplyQuoteBlock(
                    preview = replyToPreview,
                    isOwnMessage = isOwnMessage,
                    onClick = onReplyPreviewClick?.let { click -> { click(message) } },
                    modifier = Modifier.padding(bottom = MaodouDesign.Spacing.xs),
                )
            }

            // 9.267：TG 式角尾——showAvatar 即组尾（含单条消息组），尾角侧用小圆角
            val bubbleShape = resolveBubbleShape(isOwnMessage, isGroupEdge = isGroupEdge)
            Column(
                modifier = Modifier
                    .captureBubbleBounds(onBoundsMeasured)
                    .clip(bubbleShape)
                    .background(
                        if (isOwnMessage) LocalChatBubbleColor.current.copy(alpha = 0.9f)
                        else palette.chatBubbleReceived
                    )
                    .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.sm)
            ) {
                if (isAiAssisted) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = if (isOwnMessage) LocalSentBubbleContentSecondary.current else Primary,
                            modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                        )
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.iconGap))
                        Text(
                            text = stringResource(R.string.message_ai_assisted_shared),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else Primary
                        )
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
                }
                val parsedMeta = presentation.meta
                val dice = GroupPlayPolicy.parseDice(displayBody)
                if (dice != null) {
                    val (sides, value) = dice
                    Text(
                        text = "🎲 $value / $sides",
                        style = MaterialTheme.typography.headlineSmall,
                        color = if (isOwnMessage) LocalSentBubbleContent.current else OnSurface
                    )
                    return@Column
                }
                val lucky = GroupPlayPolicy.parseLuckyDraw(displayBody)
                if (lucky != null) {
                    val (picker, target) = lucky
                    Text(
                        text = "🎉 $picker → $target",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isOwnMessage) LocalSentBubbleContent.current else OnSurface
                    )
                    return@Column
                }
                val parsedBody = displayBody
                if (CaptureAlertPolicy.isCaptureAlert(parsedBody)) {
                    // 8.49 防御：解析失败直接跳过（此前 parse()!! 依赖「isCaptureAlert 与 parse 永远一致」的脆弱不变量）
                    val parsedAlert = CaptureAlertPolicy.parse(parsedBody) ?: return@Column
                    val (_, detail) = parsedAlert
                    Text(
                        text = "ALERT: $detail",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isOwnMessage) LocalSentBubbleContent.current else Error,
                        fontWeight = FontWeight.SemiBold
                    )
                    return@Column
                }
                val poll = GroupPlayPolicy.parsePoll(parsedBody)
                if (poll != null) {
                    InteractivePollCard(
                        pollJson = poll,
                        isOwnMessage = isOwnMessage,
                        onVote = onPollVote
                    )
                    return@Column
                }
                val playLabel = MessagePlayLabel.of(displayBody)
                if (playLabel != null) {
                    Text(
                        text = playLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isOwnMessage) LocalSentBubbleContent.current else OnSurface,
                        fontWeight = FontWeight.Medium
                    )
                    return@Column
                }
                val markdownAllowed = RuntimeFlags.isEnabled(LocalContext.current, RuntimeFlags.MARKDOWN)
                val linkContext = LocalContext.current
                val useMarkdown = markdownAllowed && (
                    message.type == MessageType.MARKDOWN ||
                    parsedMeta.markdown ||
                    MarkdownDetectionPolicy.looksLikeMarkdown(displayBody)
                )
                if (useMarkdown) {
                    MarkdownMessageContent(
                        text = displayBody,
                        isOwnMessage = isOwnMessage,
                        allowSelection = secretChatId.isNullOrBlank(),
                        onLinkClick = { url ->
                            if (!secretChatId.isNullOrBlank() &&
                                RuntimeFlags.isEnabled(linkContext, RuntimeFlags.SECRET_EXTERNAL_LINK_BLOCK)
                            ) {
                                android.widget.Toast.makeText(
                                    linkContext,
                                    linkContext.getString(com.maodouchat.R.string.secret_external_link_blocked),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                                return@MarkdownMessageContent
                            }
                            com.maodouchat.navigation.AppLinkOpener.openUserFacingUrl(linkContext, url)
                        }
                    )
                } else {
                    RichTextContent(
                        // 9.146：正文为空白时不得回退渲染原始 content——其中含 <meta> JSON
                        //（附件解密密钥/转写文本等），曾整块显示在气泡上
                        text = displayBody,
                        mentionedUserIds = mentionedUserIds,
                        isOwnMessage = isOwnMessage,
                        onContactCardClick = onContactCardClick,
                        // 9.266：TG 式内嵌时间戳——非 Markdown 文本消息时间戳随行尾渲染
                        inlineTimeSuffix = ChatDateDisplay.formatHourMinute(message.timestamp),
                        onLinkClick = { url ->
                            // 1.17：名片点击 → 打开该用户资料
                            if (url.startsWith("contactcard://")) {
                                val cardUserId = url.removePrefix("contactcard://")
                                if (onContactCardClick != null) {
                                    onContactCardClick(cardUserId)
                                } else {
                                    android.widget.Toast.makeText(linkContext, linkContext.getString(com.maodouchat.R.string.chat_contact_card_tap_hint), android.widget.Toast.LENGTH_SHORT).show()
                                }
                                return@RichTextContent
                            }
                            if (!secretChatId.isNullOrBlank() &&
                                RuntimeFlags.isEnabled(linkContext, RuntimeFlags.SECRET_EXTERNAL_LINK_BLOCK)
                            ) {
                                android.widget.Toast.makeText(
                                    linkContext,
                                    linkContext.getString(com.maodouchat.R.string.secret_external_link_blocked),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                                return@RichTextContent
                            }
                            com.maodouchat.navigation.AppLinkOpener.openUserFacingUrl(linkContext, url)
                        }
                    )
                }
            }

            LinkPreviewSlot(
                messageContent = displayBody,
                isOwnMessage = isOwnMessage,
                secretChat = !secretChatId.isNullOrBlank(),
                modifier = Modifier
                    .padding(top = MaodouDesign.Spacing.xs)
                    .widthIn(max = bubbleMaxWidth)
            )

            if (isTranslating || !translationText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .widthIn(max = bubbleMaxWidth)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.bubbleCard))
                        .background(if (isOwnMessage) LocalChatBubbleColor.current.copy(alpha = 0.58f) else palette.chatInputBackground)
                        .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.micro)
                ) {
                    // 稳定尺寸：翻译进度占位恒为 20dp（14dp 转圈 + 6dp 间距），翻译开始/结束时气泡宽度不再跳变
                    Box(Modifier.width(MaodouDesign.Size.iconCompact), contentAlignment = Alignment.CenterStart) {
                        if (isTranslating) CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator), strokeWidth = MaodouDesign.Stroke.actionIndicator, color = if (isOwnMessage) LocalSentBubbleContent.current else Primary)
                    }
                    Text(
                        text = translationText?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_translating),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isOwnMessage) LocalSentBubbleContent.current else OnSurface
                    )
                }
            }

            if (!safetyWarning.isNullOrBlank()) {
                val dismissInteractionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val dismissPressed by dismissInteractionSource.collectIsPressedAsState()
                val dismissScale by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (dismissPressed) 0.9f else 1f,
                    animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 480f),
                    label = "safetyDismissScale"
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .widthIn(max = bubbleMaxWidth)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.bubbleCard))
                        .background(Error.copy(alpha = if (isOwnMessage) 0.18f else 0.10f))
                        .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.micro)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = safetyWarning,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isOwnMessage) LocalSentBubbleContent.current else OnSurface
                        )
                        if (onDismissSafety != null) {
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                            Text(
                                text = stringResource(R.string.chat_safety_dismiss),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .graphicsLayer { scaleX = dismissScale; scaleY = dismissScale }
                                    .clickable(
                                        interactionSource = dismissInteractionSource,
                                        indication = androidx.compose.material3.ripple(),
                                        onClick = onDismissSafety
                                    )
                            )
                        }
                    }
                }
            }

            // @ 提示（"@我"）
            if (mentionedUserIds.isNotEmpty()) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                Text(
                    text = pluralStringResource(R.plurals.message_mentions_count, mentionedUserIds.size, mentionedUserIds.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            val kb = presentation.meta.inlineKeyboard
            if (kb.isNotEmpty()) {
                InlineKeyboardGrid(
                    rows = kb,
                    isOwnMessage = isOwnMessage,
                    messageId = message.id,
                    onClick = onInlineKeyboardClick
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.xxs, end = MaodouDesign.Spacing.xs)
            ) {
                if (message.starred) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = stringResource(R.string.chat_starred_status),
                        tint = if (isOwnMessage) LocalSentBubbleContentSecondary.current else Primary,
                        modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon)
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.dense))
                }
                if (presentation.meta.silent) {
                    Icon(
                        imageVector = Icons.Outlined.NotificationsOff,
                        contentDescription = null,
                        tint = if (isOwnMessage) LocalSentBubbleContentSecondary.current else TextHint,
                        modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon)
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.dense))
                }
                // 9.266：非 Markdown 文本消息时间戳已内嵌正文行尾，此处不重复；
                // Markdown/其它类型仍走底部时间行（判定与正文渲染分支同构）
                val timeInline = !(RuntimeFlags.isEnabled(LocalContext.current, RuntimeFlags.MARKDOWN) && (
                    message.type == MessageType.MARKDOWN ||
                        presentation.meta.markdown ||
                        MarkdownDetectionPolicy.looksLikeMarkdown(displayBody)
                    ))
                if (!timeInline) {
                    Text(
                        text = ChatDateDisplay.formatHourMinute(message.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else TextHint
                    )
                }
                // 条件调用：普通消息不该为倒计时的冷组合 scope 买单（§12）。
                if (hasDisappearCountdown(message.expiresAt)) DisappearCountdownLabel(expiresAt = message.expiresAt, isOwnMessage = isOwnMessage)
                if (message.editedAt != null) {
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                    Text(
                        text = stringResource(R.string.message_edited),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else TextHint
                    )
                }
                if (isOwnMessage && showStatusIcon) {
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                    if (onStatusClick != null) {
                        Box(modifier = Modifier.clickable { onStatusClick(message) }) {
                            MessageStatusIcon(message.status)
                        }
                    } else {
                        MessageStatusIcon(message.status)
                    }
                }
            }
            }
        }
        if (onReply != null && message.type != MessageType.SYSTEM) {
            androidx.compose.material3.TextButton(
                onClick = { onReply(message) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = MaodouDesign.Spacing.xs),
                modifier = Modifier.padding(start = if (isOwnMessage) 0.dp else MaodouDesign.Size.composerButton)
            ) {
                Text(
                    stringResource(R.string.message_reply),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else TextHint
                )
            }
        }
        // 条件调用：没有表情回应时不组合（每次调用都是一个冷组合 scope，§12）。
        if (message.reactions.isNotEmpty()) ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
    }
}
