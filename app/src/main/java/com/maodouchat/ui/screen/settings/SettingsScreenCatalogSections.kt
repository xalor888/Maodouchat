package com.maodouchat.ui.screen.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.maodouchat.R

/**
 * 安全与隐私分组的账户/收藏簇：安全中心、二维码、星标、动态、举报、黑名单，
 * 以及隐私、AI 隐私、助手、内容审核入口。保留既有测试与语义审计的目标项。
 */
@Composable
internal fun AccountCollectionsSection(
    isModerator: Boolean,
    showAgent: Boolean,
    onOpenAccountSecurity: () -> Unit,
    onOpenMyQrCode: () -> Unit,
    onOpenStarredMessages: () -> Unit,
    onOpenMyPosts: () -> Unit,
    onOpenMyReports: () -> Unit,
    onOpenBlockedUsers: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenAiPrivacy: () -> Unit,
    onOpenAgent: () -> Unit,
    onOpenModeration: () -> Unit,
) {
    SettingsGroup {
        SettingsItem(icon = Icons.Outlined.Security, title = stringResource(R.string.settings_account_security), onClick = onOpenAccountSecurity)
        SettingsItem(icon = Icons.Outlined.QrCode, title = stringResource(R.string.profile_my_qr), onClick = onOpenMyQrCode)
        SettingsItem(icon = Icons.Outlined.StarOutline, title = stringResource(R.string.settings_starred_messages), onClick = onOpenStarredMessages)
        SettingsItem(icon = Icons.AutoMirrored.Outlined.Article, title = stringResource(R.string.settings_my_posts), onClick = onOpenMyPosts)
        SettingsItem(icon = Icons.Outlined.Flag, title = stringResource(R.string.settings_my_reports), onClick = onOpenMyReports)
        SettingsItem(icon = Icons.Outlined.Block, title = stringResource(R.string.settings_blocked_users), onClick = onOpenBlockedUsers)
        SettingsItem(icon = Icons.Outlined.PrivacyTip, title = stringResource(R.string.settings_privacy), onClick = onOpenPrivacy)
        SettingsItem(icon = Icons.Outlined.VerifiedUser, title = stringResource(R.string.settings_ai_privacy), onClick = onOpenAiPrivacy)
        if (showAgent) {
            SettingsItem(icon = Icons.Outlined.AutoAwesome, title = stringResource(R.string.agent_title), onClick = onOpenAgent)
        }
        if (isModerator) {
            SettingsItem(icon = Icons.Outlined.Security, title = stringResource(R.string.settings_moderation), onClick = onOpenModeration)
        }
    }
}

/**
 * 安全与隐私分组：应用锁 / 密聊 / 阅后即焚 / 数据导出。
 *
 * PIN/应用锁、密聊、阅后即焚的既有逻辑在安全中心页，这里只做入口对齐（不重复实现）；
 * 全局数据导出无既有后端，入口对齐到安全中心，不伪造状态。
 */
@Composable
internal fun SecurityPrivacySection(
    onOpenAccountSecurity: () -> Unit,
) {
    SettingsGroup {
        SettingsItem(
            icon = Icons.Outlined.Lock,
            title = stringResource(R.string.settings_app_lock),
            onClick = onOpenAccountSecurity,
        )
        SettingsItem(
            icon = Icons.Outlined.Security,
            title = stringResource(R.string.settings_secret_security),
            subtitle = stringResource(R.string.settings_secret_security_hint),
            onClick = onOpenAccountSecurity,
        )
        SettingsItem(
            icon = Icons.Outlined.DeleteOutline,
            title = stringResource(R.string.disappear_title),
            onClick = onOpenAccountSecurity,
        )
        SettingsItem(
            icon = Icons.Outlined.Cloud,
            title = stringResource(R.string.settings_data_export),
            onClick = onOpenAccountSecurity,
        )
    }
}

/** 聊天与存储分组：聊天外观与链接预览的入口（既有逻辑在通用页，这里只做入口对齐）。 */
@Composable
internal fun ChatStorageSection(
    onOpenGeneral: () -> Unit,
) {
    SettingsGroup {
        SettingsItem(
            icon = Icons.Outlined.Palette,
            title = stringResource(R.string.general_chat_wallpaper_title),
            onClick = onOpenGeneral,
        )
        SettingsItem(
            icon = Icons.Outlined.Save,
            title = stringResource(R.string.general_link_preview_title),
            subtitle = stringResource(R.string.general_link_preview_subtitle),
            onClick = onOpenGeneral,
        )
        SettingsItem(
            icon = Icons.Outlined.Storage,
            title = stringResource(R.string.settings_general),
            onClick = onOpenGeneral,
        )
    }
}

/** 关于分组：连接地址 / 分享主页 / 版本信息。 */
@Composable
internal fun AboutSection(
    serverSubtitle: String,
    onOpenServer: () -> Unit,
    onShareProfile: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    SettingsGroup {
        SettingsItem(
            icon = Icons.Outlined.Public,
            title = stringResource(R.string.settings_server),
            subtitle = serverSubtitle,
            onClick = onOpenServer,
        )
        SettingsItem(
            icon = Icons.Outlined.Share,
            title = stringResource(R.string.settings_share_profile),
            onClick = onShareProfile,
        )
        SettingsItem(
            icon = Icons.Outlined.Info,
            title = stringResource(R.string.about_title),
            onClick = onOpenAbout,
        )
    }
}
