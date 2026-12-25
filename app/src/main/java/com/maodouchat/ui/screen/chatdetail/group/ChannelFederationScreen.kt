package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.ChannelFederationPolicy
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 频道联邦关注（B1 客户端面）。
 *
 * 两个方向各一块：**订阅者**（对端 → 我，`federation-followers`）与**我关注的**（我 → 对端，
 * `federation-following`，带 `PENDING`/`ACCEPTED` 状态）。顶部一个输入框发起新的关注。
 * 全部走频道主专属端点；非频道主服务端 403。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelFederationScreen(
    chatId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var followers by remember(chatId) { mutableStateOf<List<ChannelFederationPolicy.Follower>>(emptyList()) }
    var following by remember(chatId) { mutableStateOf<List<ChannelFederationPolicy.Following>>(emptyList()) }
    var loading by remember(chatId) { mutableStateOf(true) }
    var loadError by remember(chatId) { mutableStateOf<String?>(null) }
    var actorDraft by remember(chatId) { mutableStateOf("") }
    var submitting by remember(chatId) { mutableStateOf(false) }
    var actionMessage by remember(chatId) { mutableStateOf<String?>(null) }
    var actionError by remember(chatId) { mutableStateOf<String?>(null) }

    val invalidUriText = stringResource(R.string.channel_federation_invalid_uri)
    val followFailedText = stringResource(R.string.channel_federation_follow_failed)
    val followSentText = stringResource(R.string.channel_federation_follow_sent)
    // **不直接展示 Throwable.message**（UserFacingErrorDirectReadGuardTest 的守卫）：
    // 失败一律给本地化文案，原始异常只进日志。
    val loadFailedText = stringResource(R.string.channel_federation_load_failed)

    suspend fun reload() {
        loading = true
        loadError = null
        try {
            if (!CurrentSession.hasSession()) {
                loadError = null
                followers = emptyList()
                following = emptyList()
                return
            }
            val repo = com.maodouchat.data.repository.ChannelFederationRepository()
            val f1 = withContext(Dispatchers.IO) { repo.followers(chatId = chatId) }
            val f2 = withContext(Dispatchers.IO) { repo.following(chatId = chatId) }
            f1.onSuccess { followers = ChannelFederationPolicy.parseFollowers(it) }
                .onFailure { loadError = loadFailedText }
            f2.onSuccess { following = ChannelFederationPolicy.parseFollowing(it) }
                .onFailure { if (loadError == null) loadError = loadFailedText }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadError = loadFailedText
        } finally {
            loading = false
        }
    }

    LaunchedEffect(chatId) { reload() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.channel_federation_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            item(key = "follow_input") {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    OutlinedTextField(
                        value = actorDraft,
                        onValueChange = { actorDraft = it.take(ChannelFederationPolicy.MAX_ACTOR_URI_LENGTH) },
                        label = { Text(stringResource(R.string.channel_federation_actor_label)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                        Button(
                            onClick = {
                                if (submitting) return@Button
                                val uri = actorDraft.trim()
                                if (!ChannelFederationPolicy.isAcceptableActorUri(uri)) {
                                    actionError = invalidUriText
                                    actionMessage = null
                                    return@Button
                                }
                                submitting = true
                                actionError = null
                                actionMessage = null
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            com.maodouchat.data.repository.ChannelFederationRepository()
                                                .follow(chatId = chatId, actorUri = uri)
                                        }
                                        result.onSuccess { raw ->
                                            if (ChannelFederationPolicy.parseFollowAccepted(raw) != null) {
                                                actionMessage = followSentText
                                                actorDraft = ""
                                                reload()
                                            } else {
                                                actionError = followFailedText
                                            }
                                        }.onFailure {
                                            actionError = followFailedText
                                        }
                                    } finally {
                                        submitting = false
                                    }
                                }
                            },
                            enabled = !submitting,
                        ) {
                            Text(stringResource(R.string.channel_federation_follow_action))
                        }
                    }
                    actionMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    actionError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
            if (loading) {
                item(key = "loading") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (loadError != null) {
                item(key = "load_error") {
                    Text(loadError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                item(key = "followers_header") {
                    Text(stringResource(R.string.channel_federation_followers_title), style = MaterialTheme.typography.titleSmall)
                }
                if (followers.isEmpty()) {
                    item(key = "followers_empty") {
                        Text(
                            stringResource(R.string.channel_federation_followers_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(followers, key = { "f_${it.actorUri}" }) { row ->
                        Column {
                            Text(row.actorUri, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            row.actorName?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                item(key = "following_header") {
                    Text(stringResource(R.string.channel_federation_following_title), style = MaterialTheme.typography.titleSmall)
                }
                if (following.isEmpty()) {
                    item(key = "following_empty") {
                        Text(
                            stringResource(R.string.channel_federation_following_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(following, key = { "g_${it.actorUri}" }) { row ->
                        Column {
                            Text(row.actorUri, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                stringResource(
                                    if (row.accepted) R.string.channel_federation_status_accepted
                                    else R.string.channel_federation_status_pending
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (row.accepted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
