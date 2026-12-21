package com.maodouchat.server.service

import com.maodouchat.server.db.Users
import com.maodouchat.server.model.UserPrivacyResponse
import com.maodouchat.server.repository.PrivacyUpdateResult
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

/** 隐私服务（B02「拆 PrivacyService」）：在线/状态/搜索/动态可见性读写。 */
class PrivacyService {

    fun getPrivacy(userId: String): UserPrivacyResponse? {
        return transaction {
            Users.selectAll().where { Users.id eq userId }.firstOrNull()?.let {
                UserPrivacyResponse(
                    showOnline = it[Users.showOnline],
                    showStatus = it[Users.showStatus],
                    searchable = it[Users.searchable],
                    defaultPostVisibility = normalizeVisibility(it[Users.defaultPostVisibility]),
                    onlineVisibility = normalizeOnlineVisibility(it[Users.onlineVisibility], it[Users.showOnline])
                )
            }
        }
    }

    fun updatePrivacyWithTransitions(
        userId: String,
        showOnline: Boolean? = null,
        showStatus: Boolean? = null,
        searchable: Boolean? = null,
        defaultPostVisibility: String? = null,
        onlineVisibility: String? = null
    ): PrivacyUpdateResult? {
        return transaction {
            val normalizedVisibility = defaultPostVisibility?.let(::normalizeVisibility)
            val previous = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
                ?: return@transaction null
            val previousShowOnline = previous[Users.showOnline]
            val previousOnlineVis = normalizeOnlineVisibility(previous[Users.onlineVisibility], previousShowOnline)
            val nextOnlineVis = onlineVisibility?.let(::normalizeOnlineVisibility) ?: when {
                showOnline == true -> previousOnlineVis.takeUnless { it == "nobody" } ?: "everyone"
                showOnline == false -> "nobody"
                else -> previousOnlineVis
            }
            // showOnline 是全局总闸，onlineVisibility 是范围。此前 onlineVisibility=nobody 会强制
            // 把 showOnline 写成 false，导致 TG 式「nobody + Always Share With 例外」永远不可达。
            // 现在：显式传 showOnline 时以它为准；只改范围且非 nobody 时打开总闸；设 nobody 时保留总闸原值。
            val nextShowOnline = when {
                showOnline != null -> showOnline
                onlineVisibility != null -> if (nextOnlineVis == "nobody") previousShowOnline else true
                else -> previousShowOnline
            }
            Users.update({ Users.id eq userId }) {
                if (showOnline != null || onlineVisibility != null) {
                    it[Users.showOnline] = nextShowOnline
                    it[Users.onlineVisibility] = nextOnlineVis
                }
                if (showStatus != null) it[Users.showStatus] = showStatus
                if (searchable != null) it[Users.searchable] = searchable
                if (normalizedVisibility != null) it[Users.defaultPostVisibility] = normalizedVisibility
            }
            val privacy = UserPrivacyResponse(
                showOnline = nextShowOnline,
                showStatus = showStatus ?: previous[Users.showStatus],
                searchable = searchable ?: previous[Users.searchable],
                defaultPostVisibility = normalizedVisibility
                    ?: normalizeVisibility(previous[Users.defaultPostVisibility]),
                onlineVisibility = nextOnlineVis
            )
            val previousBroadcastVisible = previousShowOnline && previousOnlineVis != "nobody"
            val nextBroadcastVisible = nextShowOnline && nextOnlineVis != "nobody"
            PrivacyUpdateResult(
                privacy = privacy,
                onlineRevoked = previousBroadcastVisible && !nextBroadcastVisible,
                statusRevoked = previous[Users.showStatus] && !privacy.showStatus
            )
        }
    }

    private fun normalizeVisibility(value: String): String {
        return if (value in ALLOWED_POST_VISIBILITIES) value else "PUBLIC"
    }

    private fun normalizeOnlineVisibility(value: String?, showOnlineFallback: Boolean = true): String {
        val raw = value?.trim()?.lowercase().orEmpty()
        return when (raw) {
            "everyone", "contacts", "nobody" -> raw
            else -> if (showOnlineFallback) "everyone" else "nobody"
        }
    }

    private companion object {
        val ALLOWED_POST_VISIBILITIES = setOf("PUBLIC", "CONTACTS", "PRIVATE")
    }
}
