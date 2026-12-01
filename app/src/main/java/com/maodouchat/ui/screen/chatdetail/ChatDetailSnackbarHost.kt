package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ChatDetailSnackbarHost(chatSnackbarHostState: SnackbarHostState) {
    SnackbarHost(
        hostState = chatSnackbarHostState,
        modifier = Modifier
            .navigationBarsPadding()
            .padding(bottom = MaodouDesign.Size.taskIcon)
    )
}

// Route 里裸写 `remember { SnackbarHostState() }` 的接线下沉：调用点和调用顺序都不动，槽位语义逐字等价。
@Composable
internal fun rememberChatDetailSnackbarHostState(): SnackbarHostState =
    remember { SnackbarHostState() }
