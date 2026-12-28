package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperBotsScreen(
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit = {},
    onOpenMiniApp: (String, String) -> Unit = { _, _ -> },
    viewModel: DeveloperBotsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val copiedLabel = stringResource(R.string.chat_copied)
    val knownErrorStrings = rememberSettingsServerErrorStrings()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnOpenChat by rememberUpdatedState(onOpenChat)

    LaunchedEffect(viewModel) {
        viewModel.ensureLoaded()
    }

    LaunchedEffect(viewModel) {
        viewModel.openChatEvents.collect { chatId ->
            currentOnOpenChat(chatId)
        }
    }

    val feedbackText = when (val feedback = uiState.feedback) {
        is DeveloperBotsFeedback.Message -> stringResource(feedback.resId)
        null -> null
    }
    val errorText = uiState.error?.let { err ->
        val fallback = stringResource(err.fallbackResId)
        if (err.cause != null) {
            SettingsServerErrorText.localize(err.cause, fallback, knownErrorStrings)
        } else {
            fallback
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.developer_bots_title),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::refreshBots,
                        enabled = uiState.canRefresh,
                    ) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.common_refresh),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .imePadding()
                .fillMaxSize()
                .padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            item {
                DeveloperBotsIntroSection()
            }
            item {
                DeveloperBotCreateCard(
                    name = uiState.name,
                    username = uiState.username,
                    fieldsEnabled = !uiState.isCreating,
                    createEnabled = uiState.canCreate,
                    onNameChange = viewModel::updateName,
                    onUsernameChange = viewModel::updateUsername,
                    onCreate = viewModel::createBot,
                )
            }
            uiState.lastToken?.let { token ->
                item {
                    DeveloperBotTokenOnceCard(
                        token = token,
                        onHide = viewModel::hideToken,
                        onCopy = { secret ->
                            SensitiveClipboard.copySensitive(context, copiedLabel, secret)
                            viewModel.onTokenCopied()
                        },
                    )
                }
            }
            if (uiState.isRefreshing) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (uiState.isLoading) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (uiState.bots.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.developer_bots_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(uiState.bots, key = { it.id }) { bot ->
                    DeveloperBotItemCard(
                        bot = bot,
                        webhookDraft = uiState.webhookDraftFor(bot),
                        actionsEnabled = !uiState.isBusy,
                        webhookFieldEnabled = uiState.activeBotActionId != bot.id,
                        onWebhookDraftChange = { viewModel.updateWebhookDraft(bot.id, it) },
                        onSaveWebhook = { viewModel.saveWebhook(bot.id) },
                        onRotateToken = { viewModel.rotateToken(bot.id) },
                        onToggleEnabled = { viewModel.toggleBotEnabled(bot.id) },
                        onDelete = { viewModel.requestDelete(bot) },
                        onOpenMiniApp = { onOpenMiniApp(bot.id, bot.name) },
                        onOpenChat = { viewModel.openDirectChat(bot.id) },
                    )
                }
            }
            feedbackText?.let { text ->
                item {
                    Text(
                        text,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            errorText?.let { text ->
                item {
                    Text(
                        text,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            item { Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl)) }
        }
    }

    uiState.pendingDelete?.let { bot ->
        DeveloperBotDeleteDialog(
            bot = bot,
            busy = uiState.isBusy,
            onDismiss = viewModel::dismissDelete,
            onConfirm = viewModel::confirmDeleteBot,
        )
    }
}
