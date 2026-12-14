package com.maodouchat.ui.screen.explore

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.core.model.PostCommentDto
import com.maodouchat.ui.screen.explore.ExploreViewModel
import com.maodouchat.security.SensitiveClipboard

// 详情页评论操作弹层宿主（迁移到 MaodouDialog 后从 ExplorePostDetailScreen 抽出，纯搬移，回调语义不变）。

@Composable
internal fun PostDetailCommentDialogHost(
    viewModel: ExploreViewModel,
    currentUserId: String,
    commentMenuFor: MutableState<PostCommentDto?>,
    editingCommentFor: MutableState<PostCommentDto?>,
    editingCommentText: MutableState<String>,
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    commentMenuFor.value?.let { target ->
        PostDetailCommentMenuDialog(
            isOwn = target.author.id == currentUserId,
            onReply = { viewModel.setReplyToComment(target); commentMenuFor.value = null },
            onCopy = {
                copyCommentText(context, target.content)
                commentMenuFor.value = null
            },
            onEdit = {
                editingCommentFor.value = target
                editingCommentText.value = target.content
                commentMenuFor.value = null
            },
            onDelete = { viewModel.deleteComment(target); commentMenuFor.value = null },
            onReport = { viewModel.reportComment(target); commentMenuFor.value = null },
            onDismiss = { commentMenuFor.value = null }
        )
    }

    editingCommentFor.value?.let { target ->
        PostDetailEditCommentDialog(
            text = editingCommentText.value,
            onTextChange = { editingCommentText.value = it.take(1_000) },
            isSaving = uiState.isSavingCommentEdit,
            onSave = { viewModel.saveCommentEdit(target, editingCommentText.value); editingCommentFor.value = null },
            onDismiss = { editingCommentFor.value = null }
        )
    }
}

private fun copyCommentText(context: Context, text: String) {
    SensitiveClipboard.copyNonSensitive(
        context = context,
        label = context.getString(R.string.explore_comment),
        text = text,
        reason = SensitiveClipboard.NonSensitiveReason.POST_CONTENT,
    )
    Toast.makeText(context, context.getString(R.string.chat_copied), Toast.LENGTH_SHORT).show()
}
