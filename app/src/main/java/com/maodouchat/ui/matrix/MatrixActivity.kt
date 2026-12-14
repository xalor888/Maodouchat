package com.maodouchat.ui.matrix

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.maodouchat.feature.matrix.ui.MatrixEntryScreen
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.util.AppLocaleManager

/**
 * Isolated host for the first Matrix slice.
 *
 * This activity is the only production entry into `:feature:matrix`; the main
 * Maodouchat nav graph and login flow are untouched. Removing this file, its
 * manifest entry, and the module dependency reverts the integration.
 */
class MatrixActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaodouchatTheme {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    MatrixEntryScreen(onExit = { finish() })
                }
            }
        }
    }
}
