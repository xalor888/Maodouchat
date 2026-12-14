package com.maodouchat.ui.matrix

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.maodouchat.feature.matrix.domain.MatrixRuntimeHooks
import com.maodouchat.feature.matrix.domain.MatrixAiServiceHolder
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import com.maodouchat.feature.matrix.domain.MatrixNotificationRoute
import com.maodouchat.feature.matrix.ui.MatrixEntryScreen
import com.maodouchat.ui.theme.MaodouchatTheme

/**
 * Isolated host for the Matrix slice.
 *
 * This activity is the only production entry into `:feature:matrix`; the main
 * Maodouchat nav graph and login flow are untouched. It also owns the local
 * notification deep link (`EXTRA_ROOM_ID`) and installs the foreground sync
 * service hooks the feature module calls.
 */
class MatrixActivity : ComponentActivity() {

    private var initialRoomId by mutableStateOf<String?>(null)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(MatrixHostSettings.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MatrixRuntimeHooks.startSyncService = { MatrixSyncService.start(it) }
        MatrixRuntimeHooks.stopSyncService = { MatrixSyncService.stop(it) }
        MatrixAiServiceHolder.service = AppMatrixAiService(applicationContext)
        // Matrix follows the same persisted theme mode/accent and language mode
        // as the main app; this activity supplies no colours or locale of its own.
        MatrixHostSettings.ensureThemeLoaded(this)
        MatrixNotificationCenter.createChannels(this)
        handleIntent(intent)
        requestNotificationPermissionIfNeeded()
        if (MatrixSessionStore(this).load() != null) {
            MatrixRuntimeHooks.start(this)
        }

        setContent {
            MaodouchatTheme {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    MatrixEntryScreen(
                        onExit = { finish() },
                        initialRoomId = initialRoomId,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        MatrixRuntimeHooks.appForeground = true
    }

    override fun onStop() {
        MatrixRuntimeHooks.appForeground = false
        super.onStop()
    }

    private fun handleIntent(intent: Intent?) {
        val roomId = intent?.getStringExtra(MatrixNotificationCenter.EXTRA_ROOM_ID)
            ?: intent?.data?.toString()?.let(MatrixNotificationRoute::roomIdFromDeepLink)
        if (!roomId.isNullOrBlank()) {
            initialRoomId = roomId
            MatrixNotificationCenter.clearRoom(this, roomId)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
