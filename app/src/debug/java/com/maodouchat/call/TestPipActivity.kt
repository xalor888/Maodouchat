package com.maodouchat.call

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import java.util.concurrent.CountDownLatch

/** Debug-only Compose host used by PiP route-effect instrumentation tests. */
class TestPipActivity : ComponentActivity() {

    companion object {
        @Volatile
        var inPip: Boolean = false
            private set

        @Volatile
        var destroyLatch: CountDownLatch = CountDownLatch(0)
            private set

        fun resetPipObservation() {
            inPip = false
            destroyLatch = CountDownLatch(1)
        }
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onDestroy() {
        super.onDestroy()
        destroyLatch.countDown()
    }
}
