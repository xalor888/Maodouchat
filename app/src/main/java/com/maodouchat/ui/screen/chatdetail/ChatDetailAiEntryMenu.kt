package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 输入框 AI 入口面板：将原先 28 项垂堆 DropdownMenu 收口为 Telegram 式 3 标签 BottomSheet
 * （草稿改写 / 智能回复 / 聊天辅助），100% 保留既有回调与安全守卫：
 * 1. 草稿改写仅改输入框文本，不发送、不改历史；
 * 2. 语气建议与情感回复读取上下文，与改写分标签隔离；
 * 3. 消息分类为纯本地规则统计，不依赖 AI 开关（密聊仍禁用）；
 * 4. 任一动作先关闭面板再执行，避免遮挡输入框。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChatDetailAiEntryMenu(
    expanded: Boolean,
    aiEnabled: Boolean,
    isSecretChat: Boolean,
    isGroupChat: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    onOpenTranslationLanguages: () -> Unit,
    onDismiss: () -> Unit,
    onRewrite: (String, String?) -> Unit,
    onSuggestReplies: (String) -> Unit,
    onSummarize: () -> Unit,
    onOpenConversationProfile: () -> Unit,
    onOpenWeeklyReport: () -> Unit,
    onEmotionReply: () -> Unit,
    onOpenAiSummaryHistory: () -> Unit,
    onOpenMessageClassify: () -> Unit,
    onOpenAiTasks: () -> Unit,
    onAiEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!expanded) return

    var selectedTab by remember { mutableIntStateOf(0) }
    val aiUsable = aiEnabled && !isSecretChat
    val palette = LocalChatPalette.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = MaodouDesign.Spacing.lg)
                .verticalScroll(rememberScrollState()),
        ) {
            // 顶部标题与当前会话 AI 开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.chat_ai_assistant),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.chat_ai_entry_primary_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textHint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = aiEnabled,
                    onCheckedChange = { enabled ->
                        onDismiss()
                        onAiEnabledChange(enabled)
                    },
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))

            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            stringResource(R.string.chat_ai_section_draft),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            stringResource(R.string.chat_ai_smart_replies),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = {
                        Text(
                            stringResource(R.string.chat_ai_section_chat),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))

            when (selectedTab) {
                0 -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        REWRITE_MODES.forEach { (mode, labelRes) ->
                            FilterChip(
                                selected = false,
                                enabled = aiUsable,
                                onClick = { onDismiss(); onRewrite(mode, null) },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                        FilterChip(
                            selected = false,
                            enabled = aiUsable,
                            onClick = { onDismiss(); onOpenTranslationLanguages() },
                            label = { Text(stringResource(R.string.chat_ai_translate_draft)) },
                        )
                    }
                }

                1 -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        REPLY_TONES.forEach { (tone, labelRes) ->
                            FilterChip(
                                selected = false,
                                enabled = aiUsable,
                                onClick = { onDismiss(); onSuggestReplies(tone) },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                    }
                    AiSheetActionRow(
                        label = stringResource(R.string.chat_ai_emotion_reply),
                        enabled = aiUsable,
                        onClick = { onDismiss(); onEmotionReply() },
                    )
                }

                else -> {
                    AiSheetActionRow(
                        label = stringResource(R.string.chat_ai_summarize_recent),
                        enabled = aiUsable,
                        onClick = { onDismiss(); onSummarize() },
                    )
                    AiSheetActionRow(
                        label = stringResource(R.string.chat_ai_conversation_profile),
                        enabled = aiUsable,
                        onClick = { onDismiss(); onOpenConversationProfile() },
                    )
                    AiSheetActionRow(
                        label = stringResource(R.string.chat_ai_weekly_report),
                        enabled = aiUsable,
                        onClick = { onDismiss(); onOpenWeeklyReport() },
                    )
                    AiSheetActionRow(
                        label = stringResource(R.string.chat_ai_summary_history_menu),
                        enabled = true,
                        onClick = { onDismiss(); onOpenAiSummaryHistory() },
                    )
                    if (isGroupChat) {
                        AiSheetActionRow(
                            label = stringResource(R.string.chat_group_ai_title),
                            enabled = aiUsable,
                            onClick = {
                                onDismiss()
                                if (!value.trimStart().startsWith("@AI", ignoreCase = true)) {
                                    onValueChange("@AI ${value.trimStart()}")
                                }
                            },
                        )
                        AiSheetActionRow(
                            label = stringResource(R.string.ai_tasks_menu),
                            enabled = true,
                            onClick = { onDismiss(); onOpenAiTasks() },
                        )
                    }
                    // 消息分类为纯本地词典统计，不依赖 AI 开关；密聊仍不参与
                    AiSheetActionRow(
                        label = stringResource(R.string.ai_enhance_classify_title),
                        enabled = !isSecretChat,
                        onClick = { onDismiss(); onOpenMessageClassify() },
                    )
                }
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            HorizontalDivider(color = palette.textHint.copy(alpha = 0.25f))
            Text(
                text = stringResource(R.string.chat_ai_menu_footer),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textHint,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.sm),
            )
        }
    }
}

@Composable
private fun AiSheetActionRow(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private val REWRITE_MODES = listOf(
    "polish" to R.string.chat_ai_polish,
    "shorten" to R.string.chat_ai_shorter,
    "formal" to R.string.chat_ai_formal,
    "gentle" to R.string.chat_ai_gentle,
    "casual" to R.string.chat_ai_casual,
    "professional" to R.string.chat_ai_professional,
    "expand" to R.string.chat_ai_expand,
    "bullet" to R.string.chat_ai_bullet,
    "clarify" to R.string.chat_ai_clarify,
)

private val REPLY_TONES = listOf(
    "friendly" to R.string.chat_ai_reply_tone_friendly,
    "natural" to R.string.chat_ai_reply_tone_natural,
    "formal" to R.string.chat_ai_reply_tone_formal,
    "concise" to R.string.chat_ai_reply_tone_concise,
    "warm" to R.string.chat_ai_reply_tone_warm,
    "humorous" to R.string.chat_ai_reply_tone_humorous,
    "direct" to R.string.chat_ai_reply_tone_direct,
    "empathetic" to R.string.chat_ai_reply_tone_empathetic,
    "encouraging" to R.string.chat_ai_reply_tone_encouraging,
)
