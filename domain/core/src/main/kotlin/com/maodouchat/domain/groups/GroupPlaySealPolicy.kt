package com.maodouchat.domain.groups

/**
 * 群玩法的「隐私开关」一族（G88 从 `GroupPlayPolicy.kt` 拆出）。
 *
 * 这一族共 13 组 `formatXxx` / `parseXxx`，模式完全一致：
 * 负载是 `PREFIX + esc(mode) + "|" + hostLabel + " 开关名"`，
 * 解析时反向取 mode。历史上它们和骰子、投票、猜词等混在一个 2298 行的对象里，
 * 按职责拆出后，`GroupPlayPolicy` 只保留同名委托方法（调用方零改动）。
 *
 * 命名对应关系（legacy 消息渲染需要，不能改）：
 * LinkLock / PreviewMute / UrlFence / NotifMask / ListBlur / TraySeal / ReactLock /
 * StarSeal / MetaFence / TypingSeal / ReadSeal / PresenceSeal / LastSeenSeal。
 */
object GroupPlaySealPolicy {

    const val LINK_LOCK_PREFIX = "LINKLOCK:"
    const val PREVIEW_MUTE_PREFIX = "PREVIEWMUTE:"
    const val URL_FENCE_PREFIX = "URLFENCE:"
    const val NOTIF_MASK_PREFIX = "NOTIFMASK:"
    const val LIST_BLUR_PREFIX = "LISTBLUR:"
    const val TRAY_SEAL_PREFIX = "TRAYSEAL:"
    const val REACT_LOCK_PREFIX = "REACTLOCK:"
    const val STAR_SEAL_PREFIX = "STARSEAL:"
    const val META_FENCE_PREFIX = "METAFENCE:"
    const val TYPING_SEAL_PREFIX = "TYPINGSEAL:"
    const val READ_SEAL_PREFIX = "READSEAL:"
    const val PRESENCE_SEAL_PREFIX = "PRESENCESEAL:"
    const val LASTSEEN_SEAL_PREFIX = "LASTSEENSEAL:"

    fun formatLinkLock(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(LINK_LOCK_PREFIX, mode, hostLabel, "link lock")
    fun parseLinkLock(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(LINK_LOCK_PREFIX, content)
    fun formatPreviewMute(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(PREVIEW_MUTE_PREFIX, mode, hostLabel, "preview mute")
    fun parsePreviewMute(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(PREVIEW_MUTE_PREFIX, content)
    fun formatUrlFence(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(URL_FENCE_PREFIX, mode, hostLabel, "url fence")
    fun parseUrlFence(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(URL_FENCE_PREFIX, content)
    fun formatNotifMask(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(NOTIF_MASK_PREFIX, mode, hostLabel, "notif mask")
    fun parseNotifMask(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(NOTIF_MASK_PREFIX, content)
    fun formatListBlur(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(LIST_BLUR_PREFIX, mode, hostLabel, "list blur")
    fun parseListBlur(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(LIST_BLUR_PREFIX, content)
    fun formatTraySeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(TRAY_SEAL_PREFIX, mode, hostLabel, "tray seal")
    fun parseTraySeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(TRAY_SEAL_PREFIX, content)
    fun formatReactLock(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(REACT_LOCK_PREFIX, mode, hostLabel, "react lock")
    fun parseReactLock(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(REACT_LOCK_PREFIX, content)
    fun formatStarSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(STAR_SEAL_PREFIX, mode, hostLabel, "star seal")
    fun parseStarSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(STAR_SEAL_PREFIX, content)
    fun formatMetaFence(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(META_FENCE_PREFIX, mode, hostLabel, "meta fence")
    fun parseMetaFence(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(META_FENCE_PREFIX, content)
    fun formatTypingSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(TYPING_SEAL_PREFIX, mode, hostLabel, "typing seal")
    fun parseTypingSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(TYPING_SEAL_PREFIX, content)
    fun formatReadSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(READ_SEAL_PREFIX, mode, hostLabel, "read seal")
    fun parseReadSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(READ_SEAL_PREFIX, content)
    fun formatPresenceSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(PRESENCE_SEAL_PREFIX, mode, hostLabel, "presence seal")
    fun parsePresenceSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(PRESENCE_SEAL_PREFIX, content)
    fun formatLastSeenSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(LASTSEEN_SEAL_PREFIX, mode, hostLabel, "last seen seal")
    fun parseLastSeenSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(LASTSEEN_SEAL_PREFIX, content)
}
