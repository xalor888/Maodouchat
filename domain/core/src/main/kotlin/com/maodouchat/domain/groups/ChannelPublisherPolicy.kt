package com.maodouchat.domain.groups

enum class ChannelPublisherRole {
    OWNER,
    ADMIN,
    SUBSCRIBER,
}

enum class ChannelPublishCapability {
    SERVER_ENFORCED_OWNER,
    PENDING_SERVER_ADMISSION,
    READ_ONLY,
}

enum class ChannelComposerNoticeKind {
    NONE,
    ADMIN_READ_ONLY_PENDING_SERVER,
    SUBSCRIBER_READ_ONLY,
}

data class ChannelPublisherSettings(
    val signMessages: Boolean = false,
    val includeCustomTitle: Boolean = true,
) {
    val isDefault: Boolean
        get() = !signMessages && includeCustomTitle
}

data class ChannelPublisherEntry(
    val member: GroupMemberUi,
    val role: ChannelPublisherRole,
    val capability: ChannelPublishCapability,
)

data class ChannelPublisherRoster(
    val owner: ChannelPublisherEntry?,
    val admins: List<ChannelPublisherEntry>,
    val subscribers: List<GroupMemberUi>,
) {
    val adminCount: Int get() = admins.size
    val subscriberCount: Int get() = subscribers.size
    val configuredPublisherCount: Int get() = (if (owner != null) 1 else 0) + admins.size
    val activeServerPublisherCount: Int get() = if (owner != null) 1 else 0
}

/**
 * Pure policy for channel multi-publisher management and post author signatures.
 *
 * Server admission (`MessageAdmissionPolicy`) currently permits only `OWNER` to send
 * `CHANNEL` data messages; `ADMIN` promotion/demotion uses the existing role API for
 * channel management while the composer stays honestly read-only for non-owner admins.
 */
object ChannelPublisherPolicy {

    const val MAX_SIGNATURE_LENGTH: Int = 64
    const val ROLE_ADMIN: String = "ADMIN"
    const val ROLE_MEMBER: String = "MEMBER"

    private val WHITESPACE_REGEX = Regex("\\s+")

    fun roleOf(rawRole: String?): ChannelPublisherRole = when (rawRole?.trim()?.uppercase()) {
        "OWNER" -> ChannelPublisherRole.OWNER
        ROLE_ADMIN -> ChannelPublisherRole.ADMIN
        else -> ChannelPublisherRole.SUBSCRIBER
    }

    fun capabilityOf(role: ChannelPublisherRole): ChannelPublishCapability = when (role) {
        ChannelPublisherRole.OWNER -> ChannelPublishCapability.SERVER_ENFORCED_OWNER
        ChannelPublisherRole.ADMIN -> ChannelPublishCapability.PENDING_SERVER_ADMISSION
        ChannelPublisherRole.SUBSCRIBER -> ChannelPublishCapability.READ_ONLY
    }

    fun canPublishOnCurrentServer(rawRole: String?): Boolean =
        roleOf(rawRole) == ChannelPublisherRole.OWNER

    fun composerNoticeKind(isChannel: Boolean, myRole: String?): ChannelComposerNoticeKind {
        if (!isChannel) return ChannelComposerNoticeKind.NONE
        return when (roleOf(myRole)) {
            ChannelPublisherRole.OWNER -> ChannelComposerNoticeKind.NONE
            ChannelPublisherRole.ADMIN -> ChannelComposerNoticeKind.ADMIN_READ_ONLY_PENDING_SERVER
            ChannelPublisherRole.SUBSCRIBER -> ChannelComposerNoticeKind.SUBSCRIBER_READ_ONLY
        }
    }

    fun canToggleSignMessages(rawRole: String?): Boolean =
        roleOf(rawRole) != ChannelPublisherRole.SUBSCRIBER

    fun canManagePublishers(rawRole: String?): Boolean =
        roleOf(rawRole) == ChannelPublisherRole.OWNER

    fun buildRoster(
        members: List<GroupMemberUi>,
        query: String = "",
    ): ChannelPublisherRoster {
        val deduped = LinkedHashMap<String, GroupMemberUi>()
        for (member in members) {
            val userId = member.userId.trim()
            if (userId.isEmpty()) continue
            val existing = deduped[userId]
            if (existing == null || rolePriority(roleOf(member.role)) > rolePriority(roleOf(existing.role))) {
                deduped[userId] = member
            }
        }

        val normalizedQuery = query.trim().lowercase()
        var ownerEntry: ChannelPublisherEntry? = null
        val adminEntries = mutableListOf<ChannelPublisherEntry>()
        val subscriberMembers = mutableListOf<GroupMemberUi>()

        for (member in deduped.values) {
            val role = roleOf(member.role)
            when (role) {
                ChannelPublisherRole.OWNER -> {
                    ownerEntry = ChannelPublisherEntry(
                        member = member,
                        role = role,
                        capability = capabilityOf(role),
                    )
                }
                ChannelPublisherRole.ADMIN -> {
                    if (matchesQuery(member, normalizedQuery)) {
                        adminEntries += ChannelPublisherEntry(
                            member = member,
                            role = role,
                            capability = capabilityOf(role),
                        )
                    }
                }
                ChannelPublisherRole.SUBSCRIBER -> {
                    if (matchesQuery(member, normalizedQuery)) {
                        subscriberMembers += member
                    }
                }
            }
        }

        val sortedAdmins = adminEntries.sortedWith(
            compareBy<ChannelPublisherEntry> { it.member.displayName.lowercase() }
                .thenBy { it.member.userId },
        )
        val sortedSubscribers = subscriberMembers.sortedWith(
            compareBy<GroupMemberUi> { it.displayName.lowercase() }
                .thenBy { it.userId },
        )
        return ChannelPublisherRoster(
            owner = ownerEntry,
            admins = sortedAdmins,
            subscribers = sortedSubscribers,
        )
    }

    fun shouldShowPostSignature(
        isChannel: Boolean,
        signMessages: Boolean,
        authorName: String?,
    ): Boolean = isChannel && signMessages && !authorName.isNullOrBlank()

    fun formatPostSignature(
        authorName: String?,
        authorTitle: String?,
        includeCustomTitle: Boolean,
    ): String? {
        val cleanName = collapseWhitespace(authorName)
        if (cleanName.isEmpty()) return null
        val cleanTitle = collapseWhitespace(authorTitle)
        val combined = if (
            includeCustomTitle &&
            cleanTitle.isNotEmpty() &&
            !cleanTitle.equals(cleanName, ignoreCase = true)
        ) {
            "$cleanName · $cleanTitle"
        } else {
            cleanName
        }
        return clipByCodePoints(combined, MAX_SIGNATURE_LENGTH)
    }

    private fun rolePriority(role: ChannelPublisherRole): Int = when (role) {
        ChannelPublisherRole.OWNER -> 3
        ChannelPublisherRole.ADMIN -> 2
        ChannelPublisherRole.SUBSCRIBER -> 1
    }

    private fun matchesQuery(member: GroupMemberUi, normalizedQuery: String): Boolean {
        if (normalizedQuery.isEmpty()) return true
        return member.displayName.lowercase().contains(normalizedQuery) ||
            member.name.lowercase().contains(normalizedQuery) ||
            member.userId.lowercase().contains(normalizedQuery) ||
            member.title.orEmpty().lowercase().contains(normalizedQuery)
    }

    private fun collapseWhitespace(raw: String?): String =
        raw?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()

    private fun clipByCodePoints(text: String, maxCodePoints: Int): String {
        val total = text.codePointCount(0, text.length)
        if (total <= maxCodePoints) return text
        val endIndex = text.offsetByCodePoints(0, maxCodePoints)
        return text.substring(0, endIndex) + "…"
    }
}
