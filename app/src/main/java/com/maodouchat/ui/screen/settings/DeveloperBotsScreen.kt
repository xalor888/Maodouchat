package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.messaging.BotCreateInputPolicy
import com.maodouchat.domain.messaging.BotUi
import com.maodouchat.domain.messaging.extractTokenOnce
import com.maodouchat.domain.messaging.parseBots
import com.maodouchat.session.CurrentSession
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
// 资源字符串均在回调/协程内读取，非组合作用域
@SuppressLint("LocalContextGetResourceValueCall")
fun DeveloperBotsScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit = {}, onOpenMiniApp: (String, String) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copiedLabel = stringResource(R.string.chat_copied)
    var bots by remember { mutableStateOf<List<BotUi>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var lastToken by remember { mutableStateOf<String?>(null) }
    var activeBotActionId by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<BotUi?>(null) }

    suspend fun reload() {
        loading = true
        error = null
        try {
            if (!CurrentSession.hasSession()) {
                error = context.getString(R.string.developer_bots_load_failed)
                bots = emptyList()
                return
            }
            val result = withContext(Dispatchers.IO) { com.maodouchat.data.repository.BotNetworkRepository().listBots() }
            result.onSuccess { raw ->
                bots = parseBots(raw)
            }.onFailure {
                error = SettingsServerErrorText.localize(it, R.string.developer_bots_load_failed) { id -> context.getString(id) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = SettingsServerErrorText.localize(failure, R.string.developer_bots_load_failed) { id -> context.getString(id) }
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.developer_bots_title), color = MaterialTheme.colorScheme.onSurface) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)
        ) {
            item {
                Text(
                    stringResource(R.string.developer_bots_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Text(
                    stringResource(R.string.developer_bots_commands_title),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    stringResource(R.string.developer_bots_commands_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = BotCreateInputPolicy.clipName(it) },
                            label = { Text(stringResource(R.string.developer_bots_name)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = BotCreateInputPolicy.sanitizeUsername(it) },
                            label = { Text(stringResource(R.string.developer_bots_username)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                if (name.isBlank() || username.isBlank() || creating || activeBotActionId != null) return@Button
                                creating = true
                                error = null
                                info = null
                                scope.launch {
                                    try {
                                        if (!CurrentSession.hasSession()) {
                                            error = context.getString(R.string.developer_bots_create_failed)
                                            return@launch
                                        }
                                        val result = withContext(Dispatchers.IO) {
                                            com.maodouchat.data.repository.BotNetworkRepository().createBot(name = name.trim(), username = username.trim())
                                        }
                                        result.onSuccess { raw ->
                                            lastToken = extractTokenOnce(raw)
                                            info = context.getString(R.string.developer_bots_created)
                                            name = ""
                                            username = ""
                                            reload()
                                        }.onFailure {
                                            error = context.getString(R.string.developer_bots_create_failed)
                                        }
                                    } finally {
                                        creating = false
                                    }
                                }
                            },
                            enabled = !creating && activeBotActionId == null && name.isNotBlank() && username.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.developer_bots_create))
                        }
                    }
                }
            }
            lastToken?.let { tok ->
                item {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(R.string.developer_bots_token_once),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error
                                )
                                TextButton(onClick = { lastToken = null }) {
                                    Text(stringResource(R.string.developer_bots_token_hide))
                                }
                            }
                            Text(tok, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                SensitiveClipboard.copySensitive(context, copiedLabel, tok)
                                info = copiedLabel
                            }) {
                                Text(stringResource(R.string.common_copy))
                            }
                        }
                    }
                }
            }
            if (loading) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (bots.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.developer_bots_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(bots, key = { it.id }) { bot ->
                    var webhookDraft by remember(bot.id) { mutableStateOf(bot.webhookUrl) }
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(MaodouDesign.Spacing.rowGutter), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                            Text(bot.name, fontWeight = FontWeight.SemiBold)
                            Text("@${bot.username}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                stringResource(R.string.developer_bots_id, bot.id),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                stringResource(R.string.developer_bots_token_prefix, bot.tokenPrefix),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                stringResource(if (bot.enabled) R.string.developer_bots_enabled else R.string.developer_bots_disabled),
                                style = MaterialTheme.typography.labelSmall
                            )
                            OutlinedTextField(
                                value = webhookDraft,
                                onValueChange = { webhookDraft = BotCreateInputPolicy.clipWebhookUrl(it) },
                                label = { Text(stringResource(R.string.developer_bots_webhook_url)) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
                            ) {
                                Button(
                                    onClick = {
                                    if (activeBotActionId != null || creating) return@Button
                                    val url = webhookDraft.trim()
                                    if (!BotCreateInputPolicy.isValidWebhookUrl(webhookDraft)) {
                                        error = context.getString(R.string.developer_bots_webhook_invalid)
                                        return@Button
                                    }
                                    activeBotActionId = bot.id
                                    error = null
                                    info = null
                                    scope.launch {
                                        try {
                                            if (!CurrentSession.hasSession()) {
                                                error = context.getString(R.string.developer_bots_webhook_failed)
                                                return@launch
                                            }
                                            val result = withContext(Dispatchers.IO) {
                                                com.maodouchat.data.repository.BotNetworkRepository().setWebhook(
                                                    botId = bot.id,
                                                    url = url.ifBlank { null }
                                                )
                                            }
                                            result.onSuccess {
                                                info = context.getString(R.string.developer_bots_webhook_updated)
                                                reload()
                                            }.onFailure {
                                                error = SettingsServerErrorText.localize(it, R.string.developer_bots_webhook_failed) { id -> context.getString(id) }
                                            }
                                        } finally {
                                            activeBotActionId = null
                                        }
                                    }
                                    },
                                    enabled = !creating && activeBotActionId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        stringResource(R.string.developer_bots_webhook_save),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = {
                                    if (activeBotActionId != null || creating) return@Button
                                    activeBotActionId = bot.id
                                    error = null
                                    info = null
                                    scope.launch {
                                        try {
                                            if (!CurrentSession.hasSession()) {
                                                error = context.getString(R.string.developer_bots_rotate_failed)
                                                return@launch
                                            }
                                            val result = withContext(Dispatchers.IO) {
                                                com.maodouchat.data.repository.BotNetworkRepository().regenerateToken(botId = bot.id)
                                            }
                                            result.onSuccess { raw ->
                                                lastToken = extractTokenOnce(raw)
                                                info = context.getString(R.string.developer_bots_token_rotated)
                                                reload()
                                            }.onFailure {
                                                error = SettingsServerErrorText.localize(it, R.string.developer_bots_rotate_failed) { id -> context.getString(id) }
                                            }
                                        } finally {
                                            activeBotActionId = null
                                        }
                                    }
                                    },
                                    enabled = !creating && activeBotActionId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        stringResource(R.string.developer_bots_rotate_token),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
                            ) {
                                Button(
                                    onClick = {
                                    if (activeBotActionId != null || creating) return@Button
                                    activeBotActionId = bot.id
                                    error = null
                                    info = null
                                    scope.launch {
                                        try {
                                            if (!CurrentSession.hasSession()) {
                                                error = context.getString(R.string.developer_bots_enable_failed)
                                                return@launch
                                            }
                                            val result = withContext(Dispatchers.IO) {
                                                com.maodouchat.data.repository.BotNetworkRepository().setEnabled(botId = bot.id, enabled = !bot.enabled)
                                            }
                                            result.onSuccess {
                                                info = context.getString(
                                                    if (!bot.enabled) R.string.developer_bots_enabled_feedback
                                                    else R.string.developer_bots_disabled_feedback
                                                )
                                                reload()
                                            }.onFailure {
                                                error = SettingsServerErrorText.localize(it, R.string.developer_bots_enable_failed) { id -> context.getString(id) }
                                            }
                                        } finally {
                                            activeBotActionId = null
                                        }
                                    }
                                    },
                                    enabled = !creating && activeBotActionId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        stringResource(if (bot.enabled) R.string.developer_bots_disable else R.string.developer_bots_enable),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { pendingDelete = bot },
                                    enabled = !creating && activeBotActionId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        stringResource(R.string.developer_bots_delete),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            // Mini App 入口：只有服务端配了 `webAppUrl` 的 bot 才显示。
                            if (bot.webAppUrl.isNotBlank()) {
                                Button(
                                    onClick = { onOpenMiniApp(bot.id, bot.name) },
                                    enabled = !creating && activeBotActionId == null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        stringResource(R.string.developer_bots_open_miniapp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (activeBotActionId != null || creating) return@Button
                                    activeBotActionId = bot.id
                                    error = null
                                    info = null
                                    scope.launch {
                                        try {
                                            if (!CurrentSession.hasSession()) {
                                                error = context.getString(R.string.developer_bots_open_chat_failed)
                                                return@launch
                                            }
                                            val result = withContext(Dispatchers.IO) {
                                                com.maodouchat.data.repository.BotNetworkRepository().openDirectChat(botId = bot.id)
                                            }
                                            result.onSuccess { chat ->
                                                onOpenChat(chat.id)
                                            }.onFailure {
                                                error = SettingsServerErrorText.localize(it, R.string.developer_bots_open_chat_failed) { id -> context.getString(id) }
                                            }
                                        } finally {
                                            activeBotActionId = null
                                        }
                                    }
                                },
                                enabled = !creating && activeBotActionId == null && bot.enabled,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.developer_bots_open_chat))
                            }
                        }
                    }
                }
            }
            info?.let {
                item { Text(it, color = MaterialTheme.colorScheme.primary) }
            }
            error?.let {
                item { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            item { Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl)) }
        }
    }

    pendingDelete?.let { bot ->
        MaodouDialog(
            onDismissRequest = { if (activeBotActionId == null) pendingDelete = null },
            title = stringResource(R.string.developer_bots_delete_confirm_title),
            message = stringResource(R.string.developer_bots_delete_confirm_message, bot.name),
            confirmButton = {
                TextButton(
                    enabled = activeBotActionId == null,
                    onClick = {
                        if (activeBotActionId != null) return@TextButton
                        pendingDelete = null
                        activeBotActionId = bot.id
                        error = null
                        info = null
                        scope.launch {
                            try {
                                if (!CurrentSession.hasSession()) {
                                    error = context.getString(R.string.developer_bots_delete_failed)
                                    return@launch
                                }
                                val result = withContext(Dispatchers.IO) { com.maodouchat.data.repository.BotNetworkRepository().deleteBot(botId = bot.id) }
                                result.onSuccess {
                                    info = context.getString(R.string.developer_bots_deleted)
                                    reload()
                                }.onFailure {
                                    error = SettingsServerErrorText.localize(it, R.string.developer_bots_delete_failed) { id -> context.getString(id) }
                                }
                            } finally {
                                activeBotActionId = null
                            }
                        }
                    }
                ) {
                    Text(
                        stringResource(R.string.developer_bots_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}
