package com.maodouchat.ui.screen.explore

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AuthorProfileRefreshTest {

    private val author = UserDto(id = "author-1", name = "Ada")
    private var commentCount = 1

    private val post
        get() = PostDto(
            id = "post-1",
            author = author,
            content = "hello",
            createdAt = 1L,
            commentCount = commentCount,
        )

    @Test
    fun foregroundRefreshReplacesStaleCommentCountWithoutClearingAuthorPage() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, _, _, _ -> Result.success(listOf(post)) },
        )

        viewModel.load(author.id)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.posts.single().commentCount)

        commentCount = 0
        viewModel.refreshOnForeground(author.id)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(0, state.posts.single().commentCount)
        assertTrue(state.author != null)
        assertEquals(false, state.isLoading)
    }

    @After
    fun tearDown() {
        CurrentSession.override = null
        Dispatchers.resetMain()
    }
}
