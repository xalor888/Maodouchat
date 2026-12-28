package com.maodouchat.ui.screen.stories

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maodouchat.data.repository.StoryNetworkRepository
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.AppRuntime
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.StoryPreferences
import com.maodouchat.util.StoryVideoCache
import com.maodouchat.util.StoryVoiceCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val STORIES_CHANGED_EVENT_KIND = "stories_changed"

@Composable
internal fun rememberStoryStripController(
    currentUserId: String,
    repository: StoryNetworkRepository = remember { StoryNetworkRepository() },
): StoryStripController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var syncRequestTick by remember(currentUserId) { mutableIntStateOf(0) }
    val controller = remember(context, currentUserId) {
        StoryStripController(
            persist = { updatedData, nowMs ->
                scope.launch(Dispatchers.IO) {
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    StoryPreferences.save(context, updatedData, nowMs = nowMs)
                    val activeVoiceUrls = updatedData.stories.mapNotNullTo(HashSet()) { it.voiceUrl }
                    StoryVoiceCache.pruneForUser(context, currentUserId, activeVoiceUrls)
                    val activeVideoUrls = updatedData.stories.mapNotNullTo(HashSet()) { it.videoUrl }
                    StoryVideoCache.pruneForUser(context, currentUserId, activeVideoUrls)
                }
            },
            trustServerVisibility = true,
        )
    }
    DisposableEffect(lifecycleOwner, currentUserId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                currentUserId.isNotBlank() &&
                BackgroundSessionGate.mayContinue(currentUserId)
            ) {
                syncRequestTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(context, currentUserId) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        val expectedVersion = controller.mutationVersion
        val loaded = withContext(Dispatchers.IO) {
            StoryPreferences.load(context)
        }
        if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
        controller.applyLoadedData(loaded, expectedVersion)
    }
    LaunchedEffect(currentUserId, syncRequestTick) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        if (!BackgroundSessionGate.mayContinue(currentUserId)) return@LaunchedEffect
        val expectedVersion = controller.mutationVersion
        val syncGeneration = controller.beginSync()
        try {
            val result = repository.listStories()
            if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
            result.onSuccess { snapshot ->
                controller.applySyncedFeed(snapshot, expectedVersion, currentUserId)
            }
        } finally {
            controller.finishSync(syncGeneration)
        }
    }
    LaunchedEffect(context, currentUserId) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        val application = context.applicationContext as? Application ?: return@LaunchedEffect
        val events = AppRuntime.realtimeDispatcherOrNull(application)?.socialEvents ?: return@LaunchedEffect
        events.filter { event ->
            event.kind == STORIES_CHANGED_EVENT_KIND &&
                CurrentSession.ownerUserId() == currentUserId &&
                BackgroundSessionGate.mayContinue(currentUserId)
        }.collect {
            syncRequestTick += 1
        }
    }
    return controller
}
