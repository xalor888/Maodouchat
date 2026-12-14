package com.maodouchat.ui.screen.chatdetail

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.ui.component.FloatingGlassTopBar
import com.maodouchat.ui.component.ReplyTargetBar
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.MaodouDesign
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatDetailScreenshotEvidenceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val outputDir: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        File(requireNotNull(directory), "docs/evidence/chatdetail-shell")
    }

    private fun render(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                CompositionLocalProvider(LocalLiquidGlassEnabled provides true) {
                    Column(
                        Modifier
                            .width(411.dp)
                            .fillMaxSize()
                            .background(Color(0xFF0F172A))
                            .padding(12.dp),
                    ) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
        capture(name)
    }

    @Test
    fun composerEmpty() {
        render("01-composer-empty.png") {
            ChatDetailComposerInput(value = "", onValueChange = {}, isSending = false, onSend = {})
            ChatDetailVoiceAndSendBar(
                isRecording = false,
                canSend = false,
                silentSend = false,
                isSending = false,
                attachmentsEnabled = true,
                disabledMessage = "",
                holdCancelArmed = false,
                cancelThresholdPx = 56f,
                onHoldCancelArmedChange = {},
                onRecordStart = {},
                onRecordStop = {},
                onRecordCancel = {},
                onSend = {},
                onScheduleSend = {},
            )
        }
    }

    @Test
    fun composerText() {
        render("02-composer-text.png") {
            ChatDetailComposerInput(value = "Hello Bob", onValueChange = {}, isSending = false, onSend = {})
            ChatDetailVoiceAndSendBar(
                isRecording = false,
                canSend = true,
                silentSend = false,
                isSending = false,
                attachmentsEnabled = true,
                disabledMessage = "",
                holdCancelArmed = false,
                cancelThresholdPx = 56f,
                onHoldCancelArmedChange = {},
                onRecordStart = {},
                onRecordStop = {},
                onRecordCancel = {},
                onSend = {},
                onScheduleSend = {},
            )
        }
    }

    @Test
    fun attachPanel() {
        render("03-attach-panel.png") {
            ChatDetailAttachMenu(
                visible = true,
                isGroup = false,
                isChannel = false,
                aiEnabled = false,
                attachmentsEnabled = true,
                value = "",
                onScheduleSend = {},
                disabledMessage = "",
                onSendImage = {},
                onSendViewOnceImage = {},
                onSendSpoilerImage = {},
                onPasteFromClipboard = {},
                onSendVideo = {},
                onSendFile = {},
                onSendCamera = {},
                onSendGif = {},
                onSendSticker = {},
                onSendLocation = {},
                onSendLiveLocation = {},
                onSendNudge = {},
                onRecordStart = {},
                isAiWorking = false,
                onLoadForwardTargets = {},
                isUpdatingAiSetting = false,
                silentSend = false,
                onToggleSilentSend = {},
                onOpenAiMenu = {},
                onOpenQuickPhrases = {},
                onOpenContactCardPicker = {},
                onDismiss = {},
            )
        }
    }

    @Test
    fun replyAndEditStrips() {
        render("04-reply-edit-strips.png") {
            ReplyTargetBar(senderName = "Bob Smith", preview = "Hey Alex, quoted preview", onCancel = {})
            ComposerEditingStrip(originalPreview = "Original message being edited", onCancel = {})
        }
    }

    @Test
    fun topBarScrolledGlass() {
        render("05-topbar-scrolled.png") {
            FloatingGlassTopBar(
                title = { Text("Bob Smith") },
                navigationIcon = { Text("←") },
                actions = { Text("⋮") },
                scrollProgress = 1f,
            )
            FloatingGlassTopBar(
                title = { Text("Bob Smith") },
                navigationIcon = { Text("←") },
                actions = { Text("⋮") },
                scrollProgress = 0f,
            )
        }
    }

    private fun capture(name: String) {
        outputDir.mkdirs()
        var bitmap: Bitmap? = null
        compose.activityRule.scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val view = root.getChildAt(0) as ComposeView
            val target = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(target))
            bitmap = target
        }
        FileOutputStream(File(outputDir, name)).use {
            requireNotNull(bitmap) { "ComposeView 没有画出来" }.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
