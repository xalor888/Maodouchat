package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.contacts.BlockedUsersFilterPolicy
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch

@Composable
fun BlockedUsersScreen(onBack: () -> Unit = {}) {
    val blocked = remember { mutableStateOf<List<UserDto>>(emptyList()) }
    val isLoading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val unblockingIds = remember { mutableStateOf<Set<String>>(emptySet()) }
    var blockedSearch by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val blockedLoadFailedText = stringResource(R.string.blocked_load_failed)
    val unblockFailedText = stringResource(R.string.blocked_unblock_failed)
    val filteredBlocked = remember(blocked.value, blockedSearch) {
        BlockedUsersFilterPolicy.filter(blocked.value, blockedSearch)
    }

    suspend fun load() {
        isLoading.value = true
        error.value = null
        com.maodouchat.data.repository.AccountSecurityNetworkRepository().blockedUserDetails()
            .onSuccess { blocked.value = it }
            .onFailure { error.value = blockedLoadFailedText }
        isLoading.value = false
    }
    LaunchedEffect(Unit) { load() }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_blocked_users),
                onBack = onBack,
                listState = listState,
                largeTitle = true,
            )
        },
    ) { innerPadding ->
        when {
            isLoading.value -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                MaodouProgressRing(size = MaodouDesign.Size.progressRing)
            }

            error.value != null && blocked.value.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                MaodouEmptyState(
                    title = stringResource(R.string.blocked_load_failed),
                    icon = {
                        Icon(
                            Icons.Outlined.Block,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MaodouDesign.Size.iconLarge),
                        )
                    },
                    action = {
                        MaodouButton(
                            onClick = { scope.launch { load() } },
                            style = MaodouButtonStyle.Tonal,
                        ) {
                            Text(stringResource(R.string.chat_load_failed_retry))
                        }
                    },
                )
            }

            blocked.value.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                MaodouEmptyState(
                    title = stringResource(R.string.blocked_empty),
                    icon = {
                        Icon(
                            Icons.Outlined.Block,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MaodouDesign.Size.iconLarge),
                        )
                    },
                )
            }

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding() + MaodouDesign.Spacing.xs,
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
            ) {
                error.value?.let { message ->
                    item(key = "blocked_action_error", contentType = "error") {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = MaodouDesign.Spacing.sm),
                        )
                    }
                }
                item(key = "blocked_search", contentType = "search") {
                    OutlinedTextField(
                        value = blockedSearch,
                        onValueChange = { blockedSearch = it.take(100) },
                        singleLine = true,
                        shape = MaodouDesign.DesignShapes.capsule,
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        placeholder = { Text(stringResource(R.string.blocked_search_hint)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = MaodouDesign.Spacing.sm),
                    )
                }
                if (filteredBlocked.isEmpty()) {
                    item(key = "blocked_search_empty", contentType = "empty") {
                        Text(
                            stringResource(R.string.blocked_search_empty),
                            color = LocalChatPalette.current.textHint,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = MaodouDesign.Spacing.xl),
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    items(filteredBlocked, key = { it.id }) { user ->
                        MaodouListCard(
                            modifier = Modifier.padding(
                                horizontal = MaodouDesign.Spacing.screenHorizontal,
                                vertical = MaodouDesign.Spacing.xs,
                            ),
                            showDividers = false,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (!user.avatar.isNullOrBlank()) {
                                    AsyncImage(
                                        model = user.avatar,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(MaodouDesign.Size.controlTile)
                                            .clip(CircleShape),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(MaodouDesign.Size.controlTile)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            user.name.firstOrNull()?.toString() ?: "?",
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                                Text(
                                    text = user.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                val unblocking = user.id in unblockingIds.value
                                TextButton(
                                    enabled = !unblocking,
                                    onClick = {
                                        unblockingIds.value = unblockingIds.value + user.id
                                        scope.launch {
                                            com.maodouchat.data.repository.AccountSecurityNetworkRepository().unblock(userId = user.id)
                                                .onSuccess {
                                                    error.value = null
                                                    blocked.value = blocked.value.filter { it.id != user.id }
                                                }
                                                .onFailure { error.value = unblockFailedText }
                                            unblockingIds.value = unblockingIds.value - user.id
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.blocked_unblock), color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
