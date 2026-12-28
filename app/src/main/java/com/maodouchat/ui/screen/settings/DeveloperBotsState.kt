package com.maodouchat.ui.screen.settings

import androidx.annotation.StringRes
import com.maodouchat.domain.messaging.BotUi
import com.maodouchat.domain.messaging.parseBots

internal sealed interface DeveloperBotsFeedback {
    data class Message(@StringRes val resId: Int) : DeveloperBotsFeedback
}

internal data class DeveloperBotsError(
    @StringRes val fallbackResId: Int,
    val cause: Throwable? = null,
)

internal data class DeveloperBotsUiState(
    val bots: List<BotUi> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isCreating: Boolean = false,
    val activeBotActionId: String? = null,
    val name: String = "",
    val username: String = "",
    val webhookDrafts: Map<String, String> = emptyMap(),
    val lastToken: String? = null,
    val lastTokenBotId: String? = null,
    val pendingDelete: BotUi? = null,
    val feedback: DeveloperBotsFeedback? = null,
    val error: DeveloperBotsError? = null,
) {
    val isBusy: Boolean
        get() = isCreating || activeBotActionId != null

    val canCreate: Boolean
        get() = !isBusy && name.isNotBlank() && username.isNotBlank()

    val canRefresh: Boolean
        get() = !isBusy && !isLoading && !isRefreshing

    fun webhookDraftFor(bot: BotUi): String = webhookDrafts[bot.id] ?: bot.webhookUrl
}

internal fun resolveMutationBot(raw: String, expectedBotId: String? = null): BotUi? {
    val parsed = parseBots(raw)
    return if (expectedBotId == null) {
        parsed.singleOrNull()
    } else {
        parsed.firstOrNull { it.id == expectedBotId }
    }
}

internal fun upsertCreatedBot(existing: List<BotUi>, created: BotUi): List<BotUi> =
    listOf(created) + existing.filterNot { it.id == created.id }

internal fun replaceBot(existing: List<BotUi>, updated: BotUi): List<BotUi> =
    if (existing.any { it.id == updated.id }) {
        existing.map { if (it.id == updated.id) updated else it }
    } else {
        listOf(updated) + existing
    }

internal fun pruneWebhookDrafts(
    drafts: Map<String, String>,
    bots: List<BotUi>,
): Map<String, String> {
    if (drafts.isEmpty()) return drafts
    val validIds = bots.mapTo(HashSet()) { it.id }
    return drafts.filterKeys { it in validIds }
}
