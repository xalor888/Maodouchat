package com.maodouchat.ui.screen.chatdetail.group

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.groups.GroupAnnouncementPolicy
import com.maodouchat.domain.groups.GroupMemberLimitPolicy
import com.maodouchat.domain.groups.GroupNamePolicy
import com.maodouchat.domain.groups.GroupNicknamePolicy
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.rememberSecretPageWatermarkPayload
import com.maodouchat.ui.component.secretPageBlindWatermark
import com.maodouchat.ui.screen.chatdetail.GroupDetailViewModel
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("HardwareIds")
fun GroupEditScreen(
    onBack: () -> Unit,
    onDissolved: () -> Unit,
    onOpenFederation: () -> Unit = {},
    onOpenPublicChannel: (String) -> Unit = {},
    viewModel: GroupDetailViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val chatId = viewModel.chatId
    var groupNameDraft by rememberSaveable(chatId) { mutableStateOf(state.groupName) }
    var announcementDraft by rememberSaveable(chatId) { mutableStateOf(state.groupAnnouncement) }
    var nicknameDraft by rememberSaveable(chatId) { mutableStateOf(state.myNickname) }
    var lastSyncedGroupName by remember(chatId) { mutableStateOf(state.groupName) }
    var lastSyncedAnnouncement by remember(chatId) { mutableStateOf(state.groupAnnouncement) }
    var lastSyncedNickname by remember(chatId) { mutableStateOf(state.myNickname) }
    var showAvatarFull by remember { mutableStateOf(false) }
    var showMemberLimitDialog by rememberSaveable(chatId) { mutableStateOf(false) }
    var showDissolveDialog by rememberSaveable(chatId) { mutableStateOf(false) }
    val defaultMemberLimit = state.memberLimitDefault ?: GroupMemberLimitPolicy.HARD_MAX
    val context = LocalContext.current
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(viewModel::uploadGroupAvatar)
    }

    LaunchedEffect(chatId, state.groupName, state.groupAnnouncement, state.myNickname, state.isLoading) {
        if (state.isLoading) return@LaunchedEffect
        if (groupNameDraft == lastSyncedGroupName || groupNameDraft.isBlank()) groupNameDraft = state.groupName
        lastSyncedGroupName = state.groupName
        if (announcementDraft == lastSyncedAnnouncement || announcementDraft.isBlank()) {
            announcementDraft = state.groupAnnouncement
        }
        lastSyncedAnnouncement = state.groupAnnouncement
        if (nicknameDraft == lastSyncedNickname || nicknameDraft.isBlank()) nicknameDraft = state.myNickname
        lastSyncedNickname = state.myNickname
    }

    val secretPagePayload = rememberSecretPageWatermarkPayload(
        isSecretChat = state.isSecretChat,
        userId = state.currentUserId,
        chatId = chatId,
        deviceHint = android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .secretPageBlindWatermark(secretPagePayload)
    ) {
        GroupDissolveCompletionEffect(state.dissolved, onDissolved)
        GroupDetailFeedbackDialog(state, viewModel)
        if (showMemberLimitDialog) {
            GroupMemberLimitDialog(
                currentLimit = state.memberLimit,
                defaultLimit = defaultMemberLimit,
                saving = state.isUpdating,
                onDismiss = { showMemberLimitDialog = false },
                onSave = { limit ->
                    showMemberLimitDialog = false
                    viewModel.updateMemberLimit(limit)
                },
            )
        }
        if (showDissolveDialog) {
            GroupDissolveConfirmDialog(
                saving = state.isUpdating,
                onDismiss = { showDissolveDialog = false },
                onConfirm = {
                    showDissolveDialog = false
                    viewModel.dissolveGroup()
                },
            )
        }
        if (showAvatarFull && !state.groupAvatar.isNullOrBlank()) {
            GroupAvatarPreview(
                avatarUrl = state.groupAvatar.orEmpty(),
                groupName = state.groupName,
                onDismiss = { showAvatarFull = false }
            )
        }
        Scaffold(
            containerColor = LocalChatPalette.current.chatBackground,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.group_detail_edit), color = MaterialTheme.colorScheme.onSurface) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.shadow(MaodouDesign.Elevation.subtle)
                )
            }
        ) { padding ->
            if (state.isLoading) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.none)
                ) {
                    item(key = "edit_avatar", contentType = "edit_avatar") {
                        GroupEditAvatar(
                            groupName = state.groupName,
                            groupAvatar = state.groupAvatar,
                            canChangeAvatar = state.canManageGroup,
                            isUploadingAvatar = state.isUploadingAvatar,
                            onChangeAvatar = {
                                avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onShowAvatarFull = { showAvatarFull = true }
                        )
                    }
                    item(key = "edit_settings_title", contentType = "section_header") {
                        SectionTitle(stringResource(R.string.group_detail_settings))
                    }
                    if (state.canManageGroup) {
                        item(key = "edit_group_name", contentType = "setting") {
                            SettingTextFieldRow(
                                label = stringResource(R.string.chat_group_name),
                                value = groupNameDraft,
                                onValueChange = { groupNameDraft = GroupNamePolicy.filterInput(it) },
                                enabled = !state.isUpdating,
                                onSave = { viewModel.renameGroup(groupNameDraft) },
                                saveEnabled = groupNameDraft.trim().isNotBlank() && groupNameDraft.trim() != state.groupName
                            )
                        }
                        item(key = "edit_announcement", contentType = "setting") {
                            AnnouncementRow(
                                value = announcementDraft,
                                onValueChange = { announcementDraft = GroupAnnouncementPolicy.filterInput(it) },
                                enabled = !state.isUpdating,
                                onSave = { viewModel.updateAnnouncement(announcementDraft) },
                                saveEnabled = announcementDraft.trim() != state.groupAnnouncement,
                                canManage = true
                            )
                        }
                    } else {
                        item(key = "edit_read_only", contentType = "empty") {
                            EmptyRow(stringResource(R.string.group_detail_read_only_hint))
                        }
                    }
                    if (!state.isChannel) {
                        item(key = "edit_member_limit", contentType = "setting") {
                            GroupMemberLimitRow(
                                memberLimit = state.memberLimit,
                                defaultLimit = defaultMemberLimit,
                                canManage = state.canManageGroup,
                                enabled = !state.isUpdating,
                                onClick = { showMemberLimitDialog = true },
                            )
                        }
                    }
                    if (state.isChannel && state.isOwner) {
                        item(key = "edit_federation", contentType = "setting") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onOpenFederation)
                                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.group_detail_federation_entry),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    if (state.isChannel && state.canManageGroup) {
                        item(key = "edit_channel_username_title", contentType = "section_header") {
                            SectionTitle(stringResource(R.string.channel_username_section_title))
                        }
                        item(key = "edit_channel_username", contentType = "setting") {
                            ChannelUsernameSection(
                                chatId = chatId,
                                channelName = state.groupName,
                                enabled = !state.isUpdating,
                                onOpenPublicChannel = onOpenPublicChannel,
                            )
                        }
                    }
                    if (state.isChannel) {
                        item(key = "edit_channel_discussion_title", contentType = "section_header") {
                            SectionTitle(stringResource(R.string.channel_discussion_section_title))
                        }
                        item(key = "edit_channel_discussion", contentType = "setting") {
                            ChannelDiscussionGroupSection(
                                chatId = chatId,
                                isOwner = state.isOwner,
                                enabled = !state.isUpdating,
                            )
                        }
                        item(key = "edit_channel_publishers_title", contentType = "section_header") {
                            SectionTitle(stringResource(R.string.channel_publishers_section_title))
                        }
                        item(key = "edit_channel_publishers", contentType = "setting") {
                            ChannelPublishersSection(
                                chatId = chatId,
                                members = state.members,
                                myRole = state.myRole,
                                isUpdating = state.isUpdating,
                                onPromotePublisher = { userId -> viewModel.updateRole(userId, "ADMIN") },
                                onDemotePublisher = { userId -> viewModel.updateRole(userId, "MEMBER") },
                                onSetTitle = { userId, title -> viewModel.updateTitle(userId, title) },
                            )
                        }
                    }
                    item(key = "edit_nickname", contentType = "setting") {
                        SettingTextFieldRow(
                            label = stringResource(R.string.group_detail_my_nickname),
                            value = nicknameDraft,
                            onValueChange = { nicknameDraft = GroupNicknamePolicy.filterInput(it) },
                            enabled = !state.isUpdating,
                            onSave = { viewModel.setMyNickname(nicknameDraft) },
                            saveEnabled = nicknameDraft.trim() != state.myNickname
                        )
                    }
                    if (state.isOwner && !state.isChannel) {
                        item(key = "edit_danger_title", contentType = "section_header") {
                            SectionTitle(stringResource(R.string.group_danger_zone))
                        }
                        item(key = "edit_dissolve", contentType = "setting") {
                            GroupDissolveRow(
                                enabled = !state.isUpdating,
                                onClick = { showDissolveDialog = true },
                            )
                        }
                    }
                    item(key = "edit_footer", contentType = "footer") { Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl)) }
                }
            }
        }
    }
}

@Composable
fun GroupEditAvatar(
    groupName: String,
    groupAvatar: String?,
    canChangeAvatar: Boolean,
    isUploadingAvatar: Boolean,
    onChangeAvatar: () -> Unit,
    onShowAvatarFull: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
    ) {
        Box(
            modifier = Modifier
                .size(MaodouDesign.Group.avatar)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), CircleShape)
                .clickable(
                    enabled = (canChangeAvatar && !isUploadingAvatar) || (!canChangeAvatar && !groupAvatar.isNullOrBlank())
                ) {
                    if (canChangeAvatar) onChangeAvatar() else onShowAvatarFull()
                },
            contentAlignment = Alignment.Center
        ) {
            Avatar(name = groupName, avatarUrl = groupAvatar, size = AvatarSize.LG)
            when {
                isUploadingAvatar -> CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = MaodouDesign.Stroke.actionIndicator,
        modifier = Modifier.size(MaodouDesign.Size.actionButton)
                )
                canChangeAvatar -> Icon(
                    Icons.Outlined.CameraAlt,
                    contentDescription = stringResource(R.string.group_detail_change_avatar),
                    tint = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(MaodouDesign.Size.composerIcon)
                        .background(MaterialTheme.colorScheme.primary, MaodouDesign.DesignShapes.small)
                        .padding(MaodouDesign.Spacing.hairline)
                )
            }
        }
        if (canChangeAvatar) {
            Text(
                stringResource(R.string.group_detail_change_avatar),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
