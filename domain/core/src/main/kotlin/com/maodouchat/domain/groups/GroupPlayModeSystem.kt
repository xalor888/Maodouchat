package com.maodouchat.domain.groups


// 系统效率类（提醒/冲刺/效率玩法）：编解码实现（从 GroupPlayModePolicy 逐字搬出，零行为改动）。
internal object GroupPlayModeSystem {

    fun formatSummaryCircle(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SUMMARY_CIRCLE_PREFIX, mode, hostLabel, "summary circle")

    fun parseSummaryCircle(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SUMMARY_CIRCLE_PREFIX, content)

    fun formatRewriteRelay(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.REWRITE_RELAY_PREFIX, mode, hostLabel, "rewrite relay")

    fun parseRewriteRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.REWRITE_RELAY_PREFIX, content)

    fun formatPromptSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PROMPT_SPRINT_PREFIX, mode, hostLabel, "prompt sprint")

    fun parsePromptSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PROMPT_SPRINT_PREFIX, content)

    fun formatSuggestCircle(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SUGGEST_CIRCLE_PREFIX, mode, hostLabel, "suggest circle")

    fun parseSuggestCircle(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SUGGEST_CIRCLE_PREFIX, content)

    fun formatReplySprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.REPLY_SPRINT_PREFIX, mode, hostLabel, "reply sprint")

    fun parseReplySprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.REPLY_SPRINT_PREFIX, content)

    fun parseAssistCircle(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.ASSIST_CIRCLE_PREFIX, content)

    fun formatDecisionDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.DECISION_DASH_PREFIX, mode, hostLabel, "decision dash")

    fun parseDecisionDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.DECISION_DASH_PREFIX, content)

    fun formatDocHunt(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.DOC_HUNT_PREFIX, mode, hostLabel, "doc hunt")

    fun parseDocHunt(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.DOC_HUNT_PREFIX, content)

    fun formatMeaningRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MEANING_RACE_PREFIX, mode, hostLabel, "meaning race")

    fun parseMeaningRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MEANING_RACE_PREFIX, content)

    fun formatInsightSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.INSIGHT_SPRINT_PREFIX, mode, hostLabel, "insight sprint")

    fun parseInsightSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.INSIGHT_SPRINT_PREFIX, content)

    fun formatMarkHunt(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MARK_HUNT_PREFIX, mode, hostLabel, "mark hunt")

    fun parseMarkHunt(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MARK_HUNT_PREFIX, content)

    fun formatWallPick(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.WALL_PICK_PREFIX, mode, hostLabel, "wall pick")

    fun parseWallPick(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.WALL_PICK_PREFIX, content)

    fun formatFontRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FONT_RACE_PREFIX, mode, hostLabel, "font race")

    fun parseFontRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FONT_RACE_PREFIX, content)

    fun formatThemeSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.THEME_SPRINT_PREFIX, mode, hostLabel, "theme sprint")

    fun parseThemeSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.THEME_SPRINT_PREFIX, content)

    fun formatUnreadRush(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.UNREAD_RUSH_PREFIX, mode, hostLabel, "unread rush")

    fun parseUnreadRush(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.UNREAD_RUSH_PREFIX, content)

    fun formatAlertSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.ALERT_SPRINT_PREFIX, mode, hostLabel, "alert sprint")

    fun parseAlertSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.ALERT_SPRINT_PREFIX, content)

    fun formatBeepDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.BEEP_DASH_PREFIX, mode, hostLabel, "beep dash")

    fun parseBeepDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.BEEP_DASH_PREFIX, content)

    fun formatPushRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PUSH_RACE_PREFIX, mode, hostLabel, "push race")

    fun parsePushRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PUSH_RACE_PREFIX, content)

    fun formatRemindCircle(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.REMIND_CIRCLE_PREFIX, mode, hostLabel, "remind circle")

    fun parseRemindCircle(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.REMIND_CIRCLE_PREFIX, content)

    fun formatWakeSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.WAKE_SPRINT_PREFIX, mode, hostLabel, "wake sprint")

    fun parseWakeSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.WAKE_SPRINT_PREFIX, content)

    fun formatFallbackDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FALLBACK_DASH_PREFIX, mode, hostLabel, "fallback dash")

    fun parseFallbackDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FALLBACK_DASH_PREFIX, content)

    fun formatClickBeat(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CLICK_BEAT_PREFIX, mode, hostLabel, "click beat")

    fun parseClickBeat(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CLICK_BEAT_PREFIX, content)

    fun formatBuzzRelay(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.BUZZ_RELAY_PREFIX, mode, hostLabel, "buzz relay")

    fun parseBuzzRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.BUZZ_RELAY_PREFIX, content)

    fun formatFeelSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FEEL_SPRINT_PREFIX, mode, hostLabel, "feel sprint")

    fun parseFeelSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FEEL_SPRINT_PREFIX, content)

    fun formatSlideRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SLIDE_RACE_PREFIX, mode, hostLabel, "slide race")

    fun parseSlideRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SLIDE_RACE_PREFIX, content)

    fun formatSpringDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SPRING_DASH_PREFIX, mode, hostLabel, "spring dash")

    fun parseSpringDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SPRING_DASH_PREFIX, content)

    fun formatShieldSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SHIELD_SPRINT_PREFIX, mode, hostLabel, "shield sprint")

    fun parseShieldSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SHIELD_SPRINT_PREFIX, content)

    fun formatPqxdhDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PQXDH_DASH_PREFIX, mode, hostLabel, "pqxdh dash")

    fun parsePqxdhDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PQXDH_DASH_PREFIX, content)

    fun formatMarkSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MARK_SPRINT_PREFIX, mode, hostLabel, "mark sprint")

    fun parseMarkSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MARK_SPRINT_PREFIX, content)

    fun formatStampRelay(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.STAMP_RELAY_PREFIX, mode, hostLabel, "stamp relay")

    fun parseStampRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.STAMP_RELAY_PREFIX, content)

    // 隐私开关一族（G88 拆至 GroupPlaySealPolicy，此处仅保留同名委托，调用方零改动）
}
