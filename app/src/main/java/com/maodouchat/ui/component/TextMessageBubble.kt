package com.maodouchat.ui.component

import com.maodouchat.util.RuntimeFlags
import com.maodouchat.domain.conversation.CaptureAlertPolicy
import com.maodouchat.domain.groups.GroupPlayPolicy
import com.maodouchat.domain.messaging.ReplyPreview
import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.LinkPreviewPolicy
import com.maodouchat.core.model.MessageType
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.LocalBubbleShapes
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.Primary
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
    showStatusIcon: Boolean = true,
    /** 回复话题串：该根消息的直接回复条数（0 = 不显示徽章）。 */
    replyCount: Int = 0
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
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
            }
            Column(
                horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start,
                modifier = Modifier.widthIn(max = bubbleMaxWidth)
            ) {
            // 0.67 新功能：已转发标记（E2EE meta 内传输，密聊转发仅标记不露来源名）
            val forwardedFrom = presentation.meta.forwardedFrom
            if (forwardedFrom != null) {
                BubbleForwardedHeader(
                    forwardedFrom = forwardedFrom,
                    isOwnMessage = isOwnMessage,
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.xs),
                )
            }

            if (replyToPreview != null) {
                BubbleReplyQuoteBlock(
                    quotedSender = replyToPreview.senderName,
                    quotedPreview = replyToPreview.preview,
                    isOwnMessage = isOwnMessage,
                    onClick = onReplyPreviewClick?.let { click -> { click(message) } },
                )
            }

            // 9.267：TG 式角尾——showAvatar 即组尾（含单条消息组），尾角侧用小圆角。
            // 形状/内边距都在本作用域直接派生，不再多调 composable，少两个冷组合 scope。
            val bubbleShapes = LocalBubbleShapes.current
            val bubbleShape = bubbleShapeFor(
                if (isOwnMessage) bubbleShapes.sent else bubbleShapes.received,
                isOwnMessage,
                LocalBubbleGroupPosition.current,
            )
            val bubbleRadius = bubbleShapes.radius
            Column(
                modifier = Modifier
                    .captureBubbleBounds(onBoundsMeasured)
                    .clip(bubbleShape)
                    .background(
                        if (isOwnMessage) LocalChatBubbleColor.current.copy(alpha = 0.9f)
                        else palette.chatBubbleReceived
                    )
                    .padding(
                        horizontal = bubbleTextHorizontalPadding(isOwnMessage, isGroupEdge, bubbleRadius),
                        vertical = MaodouDesign.Spacing.sm,
                    )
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
                        color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface
                    )
                    return@Column
                }
                val lucky = GroupPlayPolicy.parseLuckyDraw(displayBody)
                if (lucky != null) {
                    val (picker, target) = lucky
                    Text(
                        text = "🎉 $picker → $target",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface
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
                        color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface,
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

            // 没有 URL 的消息不必为 LinkPreviewSlot 付一个冷组合 scope（它函数体第一段就是
            // `url == null` 早退）。这里只做「一定没有候选 URL」的快速判定；真正的解析仍在
            // 槽内按用户偏好 / 密聊开关重算，行为不变。
            if (remember(displayBody) { hasLinkPreviewCandidate(displayBody) }) {
                LinkPreviewSlot(
                    messageContent = displayBody,
                    isOwnMessage = isOwnMessage,
                    secretChat = !secretChatId.isNullOrBlank(),
                    modifier = Modifier
                        .padding(top = MaodouDesign.Spacing.xs)
                        .widthIn(max = bubbleMaxWidth)
                )
            }

            if (isTranslating || !translationText.isNullOrBlank()) {
                TextBubbleTranslationRow(isOwnMessage, isTranslating, translationText, bubbleMaxWidth)
            }

            if (!safetyWarning.isNullOrBlank()) {
                BubbleSafetyBanner(
                    safetyWarning = safetyWarning,
                    isOwnMessage = isOwnMessage,
                    onDismissSafety = onDismissSafety,
                    maxWidth = bubbleMaxWidth,
                )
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

            // 9.266：非 Markdown 文本消息时间戳已内嵌正文行尾，此处不重复。
            val timeInline = isTimestampInlinedInBody(
                LocalContext.current,
                message.type,
                presentation.meta.markdown,
                displayBody,
            )
            // 状态行统一走 UnifiedBubbleChrome：时间 / 已编辑 / 收藏 / 静音 / 倒计时 / 状态图标。
            BubbleFooterMetaRow(
                timestampMs = message.timestamp,
                status = message.status,
                isOwnMessage = isOwnMessage,
                showStatusIcon = showStatusIcon,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.xxs, end = MaodouDesign.Spacing.xs),
                editedAt = message.editedAt,
                isStarred = message.starred,
                isSilent = presentation.meta.silent,
                expiresAt = message.expiresAt,
                showTimestamp = !timeInline,
                onStatusClick = onStatusClick?.let { click -> { click(message) } },
                replyCount = replyCount,
            )
            }
        }
        if (onReply != null && message.type != MessageType.SYSTEM) {
            androidx.compose.material3.TextButton(
                onClick = { onReply(message) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = MaodouDesign.Spacing.xs),
                modifier = Modifier.padding(start = if (isOwnMessage) MaodouDesign.Elevation.none else MaodouDesign.Size.composerButton)
            ) {
                Text(
                    stringResource(R.string.message_reply),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textSecondary
                )
            }
        }
        // 条件调用：没有表情回应时不组合（每次调用都是一个冷组合 scope，§12）。
        if (message.reactions.isNotEmpty()) ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
    }
}

/**
 * 正文里是否可能存在链接预览。
 *
 * 与 [LinkPreviewSlot] 函数体里的 `url == null` 早退同一口径（同一份 [LinkPreviewPolicy.firstHttpUrl]），
 * 用来把整个槽的调用变成条件调用——没有 URL 的消息不必为它付一个冷组合 scope。
 */
internal fun hasLinkPreviewCandidate(body: String): Boolean =
    LinkPreviewPolicy.firstHttpUrl(body) != null
