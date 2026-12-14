package com.maodouchat.feature.matrix.domain

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Pure representation of the notification's room deep link. The app turns this
 * into a `MatrixActivity` Intent with both `data` and the `EXTRA_ROOM_ID`; the
 * unit test exercises the encode/decode round trip without Android classes.
 */
object MatrixNotificationRoute {

    const val SCHEME = "maodouchat"
    const val PREFIX = "$SCHEME://matrix/room?roomId="

    fun deepLink(roomId: String): String = PREFIX + encode(roomId)

    fun roomIdFromDeepLink(link: String): String? {
        if (!link.startsWith(PREFIX)) return null
        return decode(link.removePrefix(PREFIX)).takeIf { it.isNotBlank() }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun decode(value: String): String =
        URLDecoder.decode(value, "UTF-8")
}
