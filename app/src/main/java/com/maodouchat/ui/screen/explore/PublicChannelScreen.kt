package com.maodouchat.ui.screen.explore

import android.annotation.SuppressLint
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.core.model.ExplorePublicProfilePolicy
import com.maodouchat.core.model.PublicChannelData
import com.maodouchat.core.model.PublicChannelJoinErrorKind
import com.maodouchat.core.model.PublicChannelPolicy
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.data.repository.ContactNetworkRepository
import com.maodouchat.data.repository.PublicServerInfoRepository
import com.maodouchat.network.ApiConfig
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.component.mochi.MaodouToastHost
import com.maodouchat.ui.component.mochi.rememberMaodouToastState
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch

/**
 * 公开频道预览页 — 通过 `https://chat.mdou.me/ch/{username}` 或 `maodouchat://ch/{username}` 打开。
 * 频道消息为 E2EE，本页仅展示公开元数据，点击「订阅频道」后调 join 接口并跳转聊天详情。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串均在回调/协程内读取，非组合作用域
fun PublicChannelScreen(
    username: String,
    onBack: () -> Unit,
    onSubscribed: (chatId: String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toastState = rememberMaodouToastState()

    var loading by remember { mutableStateOf(true) }
    var subscribing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var channel by remember { mutableStateOf<PublicChannelData?>(null) }
    var retryKey by remember { mutableIntStateOf(0) }

    val normalizedUsername = remember(username) { PublicChannelPolicy.normalizeUsername(username) }

    LaunchedEffect(normalizedUsername, retryKey) {
        loading = true
        error = null
        channel = null
        try {
            if (!PublicChannelPolicy.isValidUsername(normalizedUsername)) {
                error = context.getString(R.string.public_channel_not_found)
                return@LaunchedEffect
            }
            PublicServerInfoRepository().publicChannel(normalizedUsername).fold(
                onSuccess = { response ->
                    val data = PublicChannelPolicy.toPreviewData(response, normalizedUsername)
                    if (data != null) {
                        channel = data
                    } else {
                        error = context.getString(R.string.public_channel_not_found)
                    }
                },
                onFailure = { failure ->
                    error = UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        ExplorePublicProfilePolicy.displayLoadError(
                            failure = failure,
                            notFound = context.getString(R.string.public_channel_not_found),
                            loadFailed = context.getString(R.string.public_channel_load_failed),
                            networkError = context.getString(R.string.public_channel_network_error),
                        ),
                        context.getString(R.string.public_channel_load_failed),
                    )
                },
            )
        } catch (e: Exception) {
            error = UserFacingErrorPolicy.resolve(
                error = e,
                fallback = context.getString(R.string.public_channel_load_failed),
                networkFallback = context.getString(R.string.public_channel_network_error),
            )
        } finally {
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.public_channel_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding),
        ) {
            when {
                loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MaodouProgressRing(
                            size = MaodouDesign.Size.controlTile,
                            strokeWidth = MaodouDesign.Stroke.progressRing,
                            color = MaterialTheme.colorScheme.primary,
                            sweep = 360f,
                        )
                    }
                }
                error != null -> {
                    val errorMessage = error!!
                    ChannelErrorView(
                        error = errorMessage,
                        onRetry = { retryKey++ },
                    )
                }
                channel != null -> {
                    val loadedChannel = channel!!
                    val channelLink = ApiConfig.BASE_URL.trimEnd('/') + "/ch/" + loadedChannel.username
                    ChannelContentView(
                        channel = loadedChannel,
                        subscribing = subscribing,
                        onSubscribe = {
                            if (subscribing) return@ChannelContentView
                            val token = CurrentSession.snapshot().token?.takeIf(String::isNotBlank)
                            if (token == null) {
                                toastState.show(context.getString(R.string.public_channel_login_required))
                                return@ChannelContentView
                            }
                            subscribing = true
                            scope.launch {
                                try {
                                    ContactNetworkRepository()
                                        .joinChannel(token = token, username = loadedChannel.username)
                                        .fold(
                                            onSuccess = { chat ->
                                                onSubscribed(chat.id)
                                            },
                                            onFailure = { failure ->
                                                val msg = channelJoinErrorMessage(context, failure)
                                                toastState.show(msg)
                                            },
                                        )
                                } catch (e: Exception) {
                                    toastState.show(
                                        UserFacingErrorPolicy.resolve(
                                            error = e,
                                            fallback = context.getString(R.string.public_channel_join_failed),
                                            networkFallback = context.getString(R.string.public_channel_network_error),
                                        ),
                                    )
                                } finally {
                                    subscribing = false
                                }
                            }
                        },
                        onCopyLink = {
                            SensitiveClipboard.copyNonSensitive(
                                context = context,
                                label = context.getString(R.string.public_channel_link_copied),
                                text = channelLink,
                                reason = SensitiveClipboard.NonSensitiveReason.PROFILE_LINK,
                            )
                            toastState.show(context.getString(R.string.public_channel_link_copied))
                        },
                        onShare = {
                            val sendIntent = Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    context.getString(
                                        R.string.public_channel_share_text,
                                        loadedChannel.name,
                                        channelLink,
                                    ),
                                )
                                type = "text/plain"
                            }
                            context.startActivity(
                                Intent.createChooser(
                                    sendIntent,
                                    context.getString(R.string.public_channel_share_chooser),
                                ),
                            )
                        },
                    )
                }
            }
            MaodouToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun ChannelErrorView(error: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Outlined.Campaign,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Size.emptyIcon),
                tint = LocalChatPalette.current.textHint,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Text(
                error,
                style = MaterialTheme.typography.bodyLarge,
                color = LocalChatPalette.current.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            MaodouButton(onClick = onRetry, style = MaodouButtonStyle.Outlined) {
                Text(stringResource(R.string.public_channel_retry))
            }
        }
    }
}

@Composable
private fun ChannelContentView(
    channel: PublicChannelData,
    subscribing: Boolean,
    onSubscribe: () -> Unit,
    onCopyLink: () -> Unit,
    onShare: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))

        Box(
            modifier = Modifier
                .size(MaodouDesign.Size.taskIcon)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            val avatar = channel.avatar
            if (avatar != null && avatar.isNotBlank()) {
                Avatar(
                    name = channel.name,
                    avatarUrl = avatar,
                    size = AvatarSize.LG,
                )
            } else {
                Icon(
                    Icons.Outlined.Campaign,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.controlTile),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))

        Text(
            "@${channel.username}",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))

        Text(
            channel.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))

        Text(
            pluralStringResource(
                R.plurals.public_channel_subscriber_count,
                channel.subscriberCount,
                channel.subscriberCount,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = LocalChatPalette.current.textHint,
        )

        channel.description?.takeIf { it.isNotBlank() }?.let { desc ->
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Text(
                desc,
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
                textAlign = TextAlign.Center,
            )
        }

        if (channel.isEncrypted) {
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(MaodouDesign.Radius.compact),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            ) {
                Row(
                    modifier = Modifier.padding(MaodouDesign.Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    Icon(
                        Icons.Outlined.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        stringResource(R.string.public_channel_e2ee_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl))

        MaodouButton(
            onClick = onSubscribe,
            enabled = !subscribing,
            style = MaodouButtonStyle.Filled,
            modifier = Modifier
                .fillMaxWidth()
                .height(MaodouDesign.Size.listRowMinHeight),
        ) {
            Icon(
                Icons.Outlined.Campaign,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            Text(
                stringResource(
                    if (subscribing) R.string.public_channel_subscribing
                    else R.string.public_channel_subscribe,
                ),
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
        ) {
            MaodouButton(
                onClick = onCopyLink,
                style = MaodouButtonStyle.Outlined,
                modifier = Modifier
                    .weight(1f)
                    .height(MaodouDesign.Size.composerButton),
            ) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.public_channel_copy_link), fontSize = 13.sp)
            }

            MaodouButton(
                onClick = onShare,
                style = MaodouButtonStyle.Outlined,
                modifier = Modifier
                    .weight(1f)
                    .height(MaodouDesign.Size.composerButton),
            ) {
                Icon(
                    Icons.Outlined.Share,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.public_channel_share), fontSize = 13.sp)
            }
        }
    }
}

private fun channelJoinErrorMessage(
    context: android.content.Context,
    failure: Throwable,
): String = when (PublicChannelPolicy.classifyJoinError(failure)) {
    PublicChannelJoinErrorKind.CHANNELS_DISABLED ->
        context.getString(R.string.public_channel_join_disabled)
    PublicChannelJoinErrorKind.BLOCKED ->
        context.getString(R.string.public_channel_join_blocked)
    PublicChannelJoinErrorKind.MEMBER_LIMIT_EXCEEDED ->
        context.getString(R.string.public_channel_join_limit)
    PublicChannelJoinErrorKind.NOT_FOUND ->
        context.getString(R.string.public_channel_not_found)
    PublicChannelJoinErrorKind.UNAUTHORIZED ->
        context.getString(R.string.public_channel_login_required)
    PublicChannelJoinErrorKind.RATE_LIMITED ->
        context.getString(R.string.public_channel_join_rate_limited)
    PublicChannelJoinErrorKind.NETWORK ->
        context.getString(R.string.public_channel_network_error)
    PublicChannelJoinErrorKind.UNKNOWN ->
        context.getString(R.string.public_channel_join_failed)
}
