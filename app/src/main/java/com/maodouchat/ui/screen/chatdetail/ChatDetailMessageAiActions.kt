package com.maodouchat.ui.screen.chatdetail

import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.messaging.MessageActionOrderPolicy
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ChatDetailMessageTranslateAction(
    message: Message,
    state: ChatDetailUiState,
    context: android.content.Context,
    onMessageToTranslate: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
    val busy = message.id in state.translatingMessageIds
    val enabled = com.maodouchat.ai.AiEntryPolicy.canRunContextAction(context, state.aiEnabled, busy)
    MessageActionSheetItem(
        label = stringResource(if (busy) R.string.chat_translating else R.string.chat_translate),
        subtitle = if (!state.aiEnabled) stringResource(R.string.chat_ai_disabled_short) else null,
        color = MaterialTheme.colorScheme.primary,
        enabled = enabled,
        onClick = {
            if (!state.aiEnabled) {
                Toast.makeText(context, context.getString(R.string.chat_ai_disabled_short), Toast.LENGTH_SHORT).show()
                return@MessageActionSheetItem
            }
            onMessageToTranslate(message)
            onMessageToActions(null)
        },
    )
}

// 长按弹层的 AI 场景入口：翻译/转写/图片与文件分析（密聊不展示）。
@Composable
internal fun ChatDetailMessageAiActions(
    message: Message,
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    context: android.content.Context,
    voiceTranscript: String?,
    chatAiSurfacesVisible: Boolean,
    onMessageToTranslate: (Message?) -> Unit,
    onMessageToAnalyzeImage: (Message?) -> Unit,
    onMessageToAnalyzeFile: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
    includeTranslate: Boolean = true,
) {
    // AI 场景入口（与输入栏主入口分区视觉统一）；密聊会话不提供（防解密明文送 AI）
    val allContextAiActions = com.maodouchat.ai.AiEntryPolicy.contextActionsFor(
        messageType = message.type.name,
        hasTranscript = !voiceTranscript.isNullOrBlank()
    )
    val contextAiActions = if (includeTranslate) {
        allContextAiActions
    } else {
        MessageActionOrderPolicy.nonTranslateAiActions(allContextAiActions)
    }
    if (
        contextAiActions.isNotEmpty() &&
        state.isSecretChat != true &&
        chatAiSurfacesVisible
    ) {
        Text(
            stringResource(R.string.chat_ai_section_context),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.tight)
        )
        contextAiActions.forEach { action ->
            when (action) {
                com.maodouchat.domain.messaging.MessageAiAction.TRANSLATE -> {
                    ChatDetailMessageTranslateAction(
                        message = message,
                        state = state,
                        context = context,
                        onMessageToTranslate = onMessageToTranslate,
                        onMessageToActions = onMessageToActions,
                    )
                }
                com.maodouchat.domain.messaging.MessageAiAction.TRANSCRIBE -> {
                    val busy = message.id in state.transcribingVoiceMessageIds
                    MessageActionSheetItem(
                        label = stringResource(if (busy) R.string.chat_transcribing else R.string.chat_transcribe),
                        subtitle = if (!state.aiEnabled) stringResource(R.string.chat_ai_disabled_short) else null,
                        color = MaterialTheme.colorScheme.primary,
                        enabled = com.maodouchat.ai.AiEntryPolicy.canRunContextAction(context, state.aiEnabled, busy),
                        onClick = {
                            if (!state.aiEnabled) {
                                Toast.makeText(context, context.getString(R.string.chat_ai_disabled_short), Toast.LENGTH_SHORT).show()
                                return@MessageActionSheetItem
                            }
                            viewModel.requestVoiceTranscription(message.id)
                            onMessageToActions(null)
                        },
                    )
                }
                com.maodouchat.domain.messaging.MessageAiAction.ANALYZE_IMAGE -> {
                    val busy = message.id in state.analyzingImageMessageIds
                    MessageActionSheetItem(
                        label = stringResource(if (busy) R.string.chat_ai_image_analyzing else R.string.chat_ai_image_action),
                        subtitle = if (!state.aiEnabled) stringResource(R.string.chat_ai_disabled_short) else null,
                        color = MaterialTheme.colorScheme.primary,
                        enabled = com.maodouchat.ai.AiEntryPolicy.canRunContextAction(context, state.aiEnabled, busy),
                        onClick = {
                            if (!state.aiEnabled) {
                                Toast.makeText(context, context.getString(R.string.chat_ai_disabled_short), Toast.LENGTH_SHORT).show()
                                return@MessageActionSheetItem
                            }
                            onMessageToAnalyzeImage(message)
                            onMessageToActions(null)
                        },
                    )
                }
                com.maodouchat.domain.messaging.MessageAiAction.ANALYZE_FILE -> {
                    val busy = message.id in state.analyzingFileMessageIds
                    MessageActionSheetItem(
                        label = stringResource(if (busy) R.string.chat_ai_file_analyzing else R.string.chat_ai_file_action),
                        subtitle = if (!state.aiEnabled) stringResource(R.string.chat_ai_disabled_short) else null,
                        color = MaterialTheme.colorScheme.primary,
                        enabled = com.maodouchat.ai.AiEntryPolicy.canRunContextAction(context, state.aiEnabled, busy),
                        onClick = {
                            if (!state.aiEnabled) {
                                Toast.makeText(context, context.getString(R.string.chat_ai_disabled_short), Toast.LENGTH_SHORT).show()
                                return@MessageActionSheetItem
                            }
                            onMessageToAnalyzeFile(message)
                            onMessageToActions(null)
                        },
                    )
                }
            }
        }
    }
}
