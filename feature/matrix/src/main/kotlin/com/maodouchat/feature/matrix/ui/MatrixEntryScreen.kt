package com.maodouchat.feature.matrix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Single entry point the app shell hosts. Keeping the navigation inside this
 * feature means `:app` only needs one composable + one route.
 */
@Composable
fun MatrixEntryScreen(
    onExit: () -> Unit,
    viewModel: MatrixViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selectedRoom = state.selectedRoom
    val session = state.session

    when {
        session == null -> MatrixLoginScreen(
            isLoading = state.isLoading,
            errorMessage = state.errorMessage,
            onLogin = viewModel::login,
        )
        selectedRoom != null -> MatrixRoomScreen(
            room = selectedRoom,
            messages = state.messages,
            isLoading = state.isLoading,
            isSending = state.isSending,
            errorMessage = state.errorMessage,
            onBack = viewModel::closeRoom,
            onSend = viewModel::send,
        )
        else -> MatrixRoomListScreen(
            rooms = state.rooms,
            userId = session.userId,
            syncStatus = state.syncStatus,
            isLoading = state.isLoading,
            onRefresh = viewModel::refresh,
            onOpenRoom = viewModel::openRoom,
            onLogout = {
                viewModel.logout()
                onExit()
            },
        )
    }
}
