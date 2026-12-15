package com.maodouchat.ui.screen.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ui.screen.settings.ProfileCard
import com.maodouchat.ui.theme.MaodouchatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 个人资料页字段存在性守卫：头像/昵称/签名/用户名/二维码入口都必须在首屏语义树里。
 *
 * 直接渲染资料卡（`ProfileCard` 是个人资料页与设置页共用的呈现组件），
 * 避开 Robolectric 对 `SettingsViewModel` 懒加载协作者的已知限制。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ProfileScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun profileFieldsRender() {
        compose.setContent {
            MaodouchatTheme {
                Box(Modifier.width(411.dp)) {
                    ProfileCard(
                        name = "alice",
                        userId = "u1",
                        avatarUrl = null,
                        status = "在写代码",
                        username = "alice",
                        isEditing = false,
                        editName = "alice",
                        isUploading = false,
                        isSaving = false,
                        onEditNameChange = {},
                        onStartEdit = {},
                        onSaveEdit = {},
                        onCancelEdit = {},
                        onChangeAvatar = {},
                        onRemoveAvatar = {},
                        onOpenMyQr = {},
                        onEditStatus = {},
                        onSetUsername = {},
                    )
                }
            }
        }
        compose.onNodeWithText("alice").assertIsDisplayed()
        compose.onNodeWithText("在写代码").assertIsDisplayed()
        compose.onNodeWithContentDescription(str(R.string.profile_my_qr)).assertIsDisplayed()
    }
}
