package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.SettingsUiState
import com.maodouchat.ui.component.mochi.MaodouListButton
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.theme.MaodouDesign

/** 搜索用的一条可点击设置项（标题 + 动作）。 */
private data class SettingsSearchRow(val title: String, val onClick: () -> Unit)

/**
 * 设置一级页的列表主体：ProfileCard + 五个吸顶分组 + 退出登录卡。
 *
 * 分组标题由 [SettingsSectionHeader] 绘制并吸顶；每组的显隐读 [collapsed]。
 * 搜索激活时改为扁平过滤列表（按标题子串匹配），点击即执行对应动作。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
internal fun SettingsHomeList(
    listState: LazyListState,
    contentPadding: PaddingValues,
    state: SettingsUiState,
    animPlayed: Boolean,
    motionDuration: Int,
    searchActive: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    collapsed: SnapshotStateMap<String, Boolean>,
    serverSubtitle: String,
    showAgent: Boolean,
    onAvatarPicker: () -> Unit,
    onStartEdit: () -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onEditNameChange: (String) -> Unit,
    onRemoveAvatar: () -> Unit,
    onEditStatus: () -> Unit,
    onSetUsername: () -> Unit,
    onOpenMyQrCode: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenAccountSecurity: () -> Unit,
    onOpenMyReports: () -> Unit,
    onOpenBlockedUsers: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenGeneral: () -> Unit,
    onOpenAiPrivacy: () -> Unit,
    onOpenAgent: () -> Unit,
    onOpenModeration: () -> Unit,
    onOpenStarredMessages: () -> Unit,
    onOpenMyPosts: () -> Unit,
    onOpenServer: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onLogoutRequested: () -> Unit,
) {
    val context = LocalContext.current
    val shareProfile: () -> Unit = {
        val url = state.publicProfileUrl ?: com.maodouchat.network.ApiConfig.BASE_URL.trimEnd('/')
        val sendIntent = android.content.Intent().apply {
            action = android.content.Intent.ACTION_SEND
            putExtra(
                android.content.Intent.EXTRA_TEXT,
                context.getString(R.string.public_profile_share_text, state.userName, url),
            )
            type = "text/plain"
        }
        context.startActivity(
            android.content.Intent.createChooser(sendIntent, context.getString(R.string.common_share))
        )
    }
    val searchRows = buildSearchRows(
        showAgent = showAgent,
        isModerator = state.isModerator,
        onOpenAccountSecurity = onOpenAccountSecurity,
        onOpenMyQrCode = onOpenMyQrCode,
        onOpenStarredMessages = onOpenStarredMessages,
        onOpenMyPosts = onOpenMyPosts,
        onOpenMyReports = onOpenMyReports,
        onOpenBlockedUsers = onOpenBlockedUsers,
        onOpenPrivacy = onOpenPrivacy,
        onOpenAiPrivacy = onOpenAiPrivacy,
        onOpenAgent = onOpenAgent,
        onOpenModeration = onOpenModeration,
        onOpenNotifications = onOpenNotifications,
        onOpenGeneral = onOpenGeneral,
        onOpenServer = onOpenServer,
        onShareProfile = shareProfile,
        onOpenAbout = onOpenAbout,
    )

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .testTag(SettingsScreenListTestTag),
        contentPadding = contentPadding,
    ) {
        item(key = "profile") {
            AnimatedVisibility(visible = animPlayed, enter = fadeIn(tween(motionDuration))) {
                ProfileCard(
                    name = state.userName,
                    userId = state.userId,
                    avatarUrl = state.userAvatar,
                    status = state.userStatus,
                    username = state.userUsername,
                    isEditing = state.isEditing,
                    editName = state.editName,
                    isUploading = state.isUploading,
                    isSaving = state.isSaving,
                    onEditNameChange = onEditNameChange,
                    onStartEdit = onStartEdit,
                    onSaveEdit = onSaveEdit,
                    onCancelEdit = onCancelEdit,
                    onChangeAvatar = onAvatarPicker,
                    onRemoveAvatar = onRemoveAvatar,
                    onOpenMyQr = onOpenMyQrCode,
                    onOpenProfile = onOpenProfile,
                    onEditStatus = onEditStatus,
                    onSetUsername = onSetUsername,
                )
            }
        }
        if (searchActive) {
            item(key = "search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.settings_search_hint)) },
                    modifier = Modifier
                        .padding(
                            horizontal = MaodouDesign.Spacing.screenHorizontal,
                            vertical = MaodouDesign.Spacing.xs,
                        )
                        .testTag(SettingsSearchFieldTestTag),
                )
            }
        }
        val query = searchQuery.trim()
        if (query.isNotEmpty()) {
            items(searchRows.filter { it.title.contains(query, ignoreCase = true) }, key = { it.title }) { row ->
                SettingsGroup {
                    SettingsItem(icon = null, title = row.title, onClick = row.onClick)
                }
            }
        } else {
            settingsSection("appearance", R.string.settings_section_appearance, collapsed) {
                AppearanceSection(onOpenGeneral)
            }
            settingsSection("notifications", R.string.settings_section_notifications, collapsed) {
                NotificationSection(onOpenNotifications)
            }
            settingsSection("security", R.string.settings_section_security_privacy, collapsed) {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
                    AccountCollectionsSection(
                        isModerator = state.isModerator,
                        showAgent = showAgent,
                        onOpenAccountSecurity = onOpenAccountSecurity,
                        onOpenMyQrCode = onOpenMyQrCode,
                        onOpenStarredMessages = onOpenStarredMessages,
                        onOpenMyPosts = onOpenMyPosts,
                        onOpenMyReports = onOpenMyReports,
                        onOpenBlockedUsers = onOpenBlockedUsers,
                        onOpenPrivacy = onOpenPrivacy,
                        onOpenAiPrivacy = onOpenAiPrivacy,
                        onOpenAgent = onOpenAgent,
                        onOpenModeration = onOpenModeration,
                    )
                    SecurityPrivacySection(onOpenAccountSecurity)
                }
            }
            settingsSection("chat_storage", R.string.settings_section_chat_storage, collapsed) {
                ChatStorageSection(onOpenGeneral)
            }
            settingsSection("about", R.string.settings_section_about, collapsed) {
                AboutSection(
                    serverSubtitle = serverSubtitle,
                    onOpenServer = onOpenServer,
                    onShareProfile = shareProfile,
                    onOpenAbout = onOpenAbout,
                )
            }
            item(key = "logout") {
                MaodouListCard(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal)) {
                    MaodouListButton(
                        text = stringResource(R.string.settings_logout),
                        destructive = true,
                        centered = true,
                        onClick = onLogoutRequested,
                    )
                }
            }
        }
    }
}

/** 单测用搜索框探针。 */
internal const val SettingsSearchFieldTestTag = "settingsSearchField"

/**
 * 吸顶分组：标题吸顶 + 折叠开关；展开时插入一行内容。
 *
 * `collapsed` 是 `SnapshotStateMap`，在 LazyListScope 内读取会让列表内容随切换重组。
 */
@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.settingsSection(
    key: String,
    titleRes: Int,
    collapsed: SnapshotStateMap<String, Boolean>,
    content: @Composable () -> Unit,
) {
    val isCollapsed = collapsed[key] == true
    stickyHeader(key = "header_$key") {
        SettingsSectionHeader(
            title = stringResource(titleRes),
            collapsed = isCollapsed,
            onToggleCollapse = { collapsed[key] = !isCollapsed },
        )
    }
    if (!isCollapsed) {
        item(key = "content_$key") {
            Column(modifier = Modifier.padding(bottom = MaodouDesign.Spacing.md)) {
                content()
            }
        }
    }
}

/**
 * 搜索索引：与分组里的可点击行保持同一批文案与动作（开关行不在此列，按分组滚动可达）。
 * 这是一个纯呈现层索引，不改变任何设置语义。
 */
@Composable
private fun buildSearchRows(
    showAgent: Boolean,
    isModerator: Boolean,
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
    onOpenNotifications: () -> Unit,
    onOpenGeneral: () -> Unit,
    onOpenServer: () -> Unit,
    onShareProfile: () -> Unit,
    onOpenAbout: () -> Unit,
): List<SettingsSearchRow> {
    val rows = mutableListOf(
        SettingsSearchRow(stringResource(R.string.settings_account_security), onOpenAccountSecurity),
        SettingsSearchRow(stringResource(R.string.profile_my_qr), onOpenMyQrCode),
        SettingsSearchRow(stringResource(R.string.settings_starred_messages), onOpenStarredMessages),
        SettingsSearchRow(stringResource(R.string.settings_my_posts), onOpenMyPosts),
        SettingsSearchRow(stringResource(R.string.settings_my_reports), onOpenMyReports),
        SettingsSearchRow(stringResource(R.string.settings_blocked_users), onOpenBlockedUsers),
        SettingsSearchRow(stringResource(R.string.settings_privacy), onOpenPrivacy),
        SettingsSearchRow(stringResource(R.string.settings_ai_privacy), onOpenAiPrivacy),
        SettingsSearchRow(stringResource(R.string.settings_app_lock), onOpenAccountSecurity),
        SettingsSearchRow(stringResource(R.string.settings_secret_security), onOpenAccountSecurity),
        SettingsSearchRow(stringResource(R.string.disappear_title), onOpenAccountSecurity),
        SettingsSearchRow(stringResource(R.string.settings_data_export), onOpenAccountSecurity),
        SettingsSearchRow(stringResource(R.string.notifications_enable_title), onOpenNotifications),
        SettingsSearchRow(stringResource(R.string.notifications_dnd_title), onOpenNotifications),
        SettingsSearchRow(stringResource(R.string.general_theme_title), onOpenGeneral),
        SettingsSearchRow(stringResource(R.string.general_chat_wallpaper_title), onOpenGeneral),
        SettingsSearchRow(stringResource(R.string.general_bubble_shape_title), onOpenGeneral),
        SettingsSearchRow(stringResource(R.string.general_chat_font_title), onOpenGeneral),
        SettingsSearchRow(stringResource(R.string.general_link_preview_title), onOpenGeneral),
        SettingsSearchRow(stringResource(R.string.settings_server), onOpenServer),
        SettingsSearchRow(stringResource(R.string.settings_share_profile), onShareProfile),
        SettingsSearchRow(stringResource(R.string.about_title), onOpenAbout),
    )
    if (showAgent) rows += SettingsSearchRow(stringResource(R.string.agent_title), onOpenAgent)
    if (isModerator) rows += SettingsSearchRow(stringResource(R.string.settings_moderation), onOpenModeration)
    return rows
}
