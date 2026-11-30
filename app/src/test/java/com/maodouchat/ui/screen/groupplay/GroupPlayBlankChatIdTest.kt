package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 四个群玩页的 `chatId` 都来自 SavedStateHandle。缺参时 `init` 直接跳过 refresh，
 * 但 UiState 默认 `loading = true`，页面会永久转圈且没有任何错误/重试入口。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GroupPlayBlankChatIdTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `poll without chatId is not stuck loading`() {
        val vm = GroupPollViewModel(app, SavedStateHandle())
        assertFalse(vm.uiState.value.loading)
        assertNotNull(vm.uiState.value.error)
    }

    @Test
    fun `checkin without chatId is not stuck loading`() {
        val vm = GroupCheckinViewModel(app, SavedStateHandle())
        assertFalse(vm.uiState.value.loading)
        assertNotNull(vm.uiState.value.error)
    }

    @Test
    fun `chain without chatId is not stuck loading`() {
        val vm = GroupChainViewModel(app, SavedStateHandle())
        assertFalse(vm.uiState.value.loading)
        assertNotNull(vm.uiState.value.error)
    }

    @Test
    fun `pk without chatId is not stuck loading`() {
        val vm = GroupPkViewModel(app, SavedStateHandle())
        assertFalse(vm.uiState.value.loading)
        assertNotNull(vm.uiState.value.error)
    }
}
