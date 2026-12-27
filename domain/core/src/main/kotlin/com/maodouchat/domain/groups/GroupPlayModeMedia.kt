package com.maodouchat.domain.groups


// 媒体类（照片/视频/语音玩法）：编解码实现（从 GroupPlayModePolicy 逐字搬出，零行为改动）。
internal object GroupPlayModeMedia {

    fun formatPhotoRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PHOTO_RACE_PREFIX, mode, hostLabel, "photo race")

    fun parsePhotoRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PHOTO_RACE_PREFIX, content)

    fun formatClipDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CLIP_DASH_PREFIX, mode, hostLabel, "clip dash")

    fun parseClipDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CLIP_DASH_PREFIX, content)

    fun formatFrameHunt(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FRAME_HUNT_PREFIX, mode, hostLabel, "frame hunt")

    fun parseFrameHunt(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FRAME_HUNT_PREFIX, content)

    fun formatVoiceRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.VOICE_RACE_PREFIX, mode, hostLabel, "voice race")

    fun parseVoiceRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.VOICE_RACE_PREFIX, content)

    fun formatPixelQuest(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PIXEL_QUEST_PREFIX, mode, hostLabel, "pixel quest")

    fun parsePixelQuest(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PIXEL_QUEST_PREFIX, content)

    fun formatAssistCircle(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.ASSIST_CIRCLE_PREFIX, mode, hostLabel, "assist circle")

    fun formatGifRelay(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.GIF_RELAY_PREFIX, mode, hostLabel, "gif relay")

    fun parseGifRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.GIF_RELAY_PREFIX, content)

    fun formatVoiceRing(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.VOICE_RING_PREFIX, mode, hostLabel, "voice ring")

    fun parseVoiceRing(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.VOICE_RING_PREFIX, content)

    fun formatVideoStage(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.VIDEO_STAGE_PREFIX, mode, hostLabel, "video stage")

    fun parseVideoStage(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.VIDEO_STAGE_PREFIX, content)

    fun formatRingDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.RING_DASH_PREFIX, mode, hostLabel, "ring dash")

    fun parseRingDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.RING_DASH_PREFIX, content)

    fun formatRingChoir(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.RING_CHOIR_PREFIX, mode, hostLabel, "ring choir")

    fun parseRingChoir(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.RING_CHOIR_PREFIX, content)

    fun formatSoundWave(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SOUND_WAVE_PREFIX, mode, hostLabel, "sound wave")

    fun parseSoundWave(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SOUND_WAVE_PREFIX, content)

    fun formatSnapGuard(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SNAP_GUARD_PREFIX, mode, hostLabel, "snap guard")

    fun parseSnapGuard(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SNAP_GUARD_PREFIX, content)
}
