package com.maodouchat.ui.screen.explore

import com.maodouchat.ui.theme.MaodouDesign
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.core.model.ExplorePublicProfilePolicy
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.core.model.PublicProfileData
import com.maodouchat.data.repository.PublicServerInfoRepository
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.component.mochi.MaodouToastHost
import com.maodouchat.ui.component.mochi.rememberMaodouToastState
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.TextHint

/**
 * 外部用户详情页 — 类似 t.me 的个人主页
 * 通过 chat.mdou.me/u/{username} 打开
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串均在回调/协程内读取，非组合作用域
fun PublicProfileScreen(
    username: String,
    onBack: () -> Unit,
    onStartChat: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val toastState = rememberMaodouToastState()
    @Suppress("DEPRECATION")

    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var profile by remember { mutableStateOf<PublicProfileData?>(null) }
    // 重试计数：自增后触发 LaunchedEffect 重新拉取
    var retryKey by remember { mutableIntStateOf(0) }

    val normalizedUsername = remember(username) { ExplorePublicProfilePolicy.normalizeUsername(username) }

    LaunchedEffect(normalizedUsername, retryKey) {
        loading = true
        error = null
        profile = null
        try {
            if (!ExplorePublicProfilePolicy.isValidUsername(normalizedUsername)) {
                error = context.getString(R.string.public_profile_not_found)
                return@LaunchedEffect
            }
            PublicServerInfoRepository().publicProfile(normalizedUsername).fold(
                onSuccess = { response ->
                    val u = response.user
                    if (response.ok && u != null) {
                        profile = PublicProfileData(
                            id = u.id,
                            name = u.name,
                            username = u.username ?: normalizedUsername,
                            avatar = u.avatar,
                            status = u.status,
                            isOnline = u.isOnline,
                            isModerator = u.isModerator,
                            lastSeen = u.lastSeen
                        )
                    } else {
                        error = context.getString(R.string.public_profile_not_found)
                    }
                },
                onFailure = { failure ->
                    error = UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        ExplorePublicProfilePolicy.displayLoadError(
                            failure = failure,
                            notFound = context.getString(R.string.public_profile_not_found),
                            loadFailed = context.getString(R.string.public_profile_load_failed),
                            networkError = context.getString(R.string.public_profile_network_error)
                        ),
                        context.getString(R.string.public_profile_load_failed)
                    )
                }
            )
        } catch (e: Exception) {
            error = UserFacingErrorPolicy.resolve(
                error = e,
                fallback = context.getString(R.string.public_profile_load_failed),
                networkFallback = context.getString(R.string.public_profile_network_error)
            )
        } finally {
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.public_profile_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
        ) {
            when {
                loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MaodouProgressRing(size = MaodouDesign.Size.controlTile, strokeWidth = MaodouDesign.Spacing.xs, color = MaterialTheme.colorScheme.primary, sweep = 360f)
                    }
                }
                error != null -> {
                    // 守卫处单次断言捕获，后续不再需要 !!
                    val errorMessage = error!!
                    ProfileErrorView(
                        error = errorMessage,
                        onRetry = { retryKey++ }
                    )
                }
                profile != null -> {
                    // 9.219：守卫处单次断言捕获局部 profile——回调延迟执行时不再重复 !!（委托属性无法智能转换）
                    val loadedProfile = profile!!
                    // 9.289：主页链接跟随当前服务器地址（自建部署不再复制/分享无效的官服域名）
                    val profileLink = com.maodouchat.network.ApiConfig.BASE_URL.trimEnd('/') + "/u/" +
                        (loadedProfile.username?.takeIf { it.isNotBlank() } ?: normalizedUsername)
                    ProfileContentView(
                        profile = loadedProfile,
                        onStartChat = { onStartChat(loadedProfile.id) },
                        onCopyLink = {
                            SensitiveClipboard.copyNonSensitive(
                                context = context,
                                label = context.getString(R.string.public_profile_link_copied),
                                text = profileLink,
                                reason = SensitiveClipboard.NonSensitiveReason.PROFILE_LINK,
                            )
                            toastState.show(context.getString(R.string.public_profile_link_copied))
                        },
                        onShare = {
                            val sendIntent = Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(Intent.EXTRA_TEXT, context.getString(R.string.public_profile_share_text, loadedProfile.name, profileLink))
                                type = "text/plain"
                            }
                            context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.public_profile_share_chooser)))
                        }
                    )
                }
            }
            MaodouToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

@Composable
private fun ProfileErrorView(error: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("😿", fontSize = 48.sp)
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Text(
                error,
                style = MaterialTheme.typography.bodyLarge,
                color = LocalChatPalette.current.textSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            MaodouButton(onClick = onRetry, style = MaodouButtonStyle.Outlined) {
                Text(stringResource(R.string.public_profile_retry))
            }
        }
    }
}

@Composable
private fun ProfileContentView(
    profile: PublicProfileData,
    onStartChat: () -> Unit,
    onCopyLink: () -> Unit,
    onShare: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))

        // 头像
        Box(
            modifier = Modifier
        .size(100.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            // 跨模块公开属性无法 smart cast，先取到局部变量
            val avatar = profile.avatar
            if (avatar != null && avatar.isNotBlank()) {
                // 使用统一的 Avatar 组件（本地密钥隔离缓存）
                com.maodouchat.ui.component.Avatar(
                    name = profile.name,
                    avatarUrl = avatar,
                    size = com.maodouchat.ui.component.AvatarSize.LG
                )
            } else {
                Text(
                    profile.name.firstOrNull()?.toString() ?: "?",
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))

        // 用户名
        profile.username?.let { uname ->
            Text(
                "@$uname",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
        }

        // 名称
        Text(
            profile.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))

        // 状态
        if (profile.status.isNotBlank() && com.maodouchat.ui.component.localizedCustomStatusLabel(profile.status) != stringResource(R.string.chat_online)) {
            Text(
                com.maodouchat.ui.component.localizedCustomStatusLabel(profile.status),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
        }

        // 在线状态
        val statusText = if (profile.isOnline) {
            "🟢 " + stringResource(R.string.public_profile_online)
        } else {
            "💤 " + stringResource(R.string.public_profile_offline)
        }
        Text(
            statusText,
            style = MaterialTheme.typography.labelMedium,
            color = if (profile.isOnline) MaterialTheme.colorScheme.primary else TextHint
        )

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl))

        // 操作按钮
        MaodouButton(
            onClick = onStartChat,
            style = MaodouButtonStyle.Filled,
            modifier = Modifier.fillMaxWidth().height(MaodouDesign.Size.listRowMinHeight)
        ) {
            Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            Text(stringResource(R.string.public_profile_start_chat), fontWeight = FontWeight.SemiBold)
        }

        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
        ) {
            MaodouButton(
                onClick = onCopyLink,
                style = MaodouButtonStyle.Outlined,
                modifier = Modifier.weight(1f).height(MaodouDesign.Size.composerButton)
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.public_profile_copy_link), fontSize = 13.sp)
            }

            MaodouButton(
                onClick = onShare,
                style = MaodouButtonStyle.Outlined,
                modifier = Modifier.weight(1f).height(MaodouDesign.Size.composerButton)
            ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.public_profile_share), fontSize = 13.sp)
            }
        }
    }
}
