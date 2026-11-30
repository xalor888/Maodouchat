package com.maodouchat.util

import android.Manifest
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifLibraryPermissionTest {
    @Test
    fun `api 33 and above asks for read media images`() {
        // 回归：manifest 之前根本没声明 READ_MEDIA_IMAGES，
        // requestPermissions 直接回 DENIED，本机 GIF 列表恒空。
        val permissions = GifLibrary.requiredReadPermissions(Build.VERSION_CODES.TIRAMISU)
        assertTrue(
            "API 33+ 必须申请 READ_MEDIA_IMAGES",
            permissions.contains(Manifest.permission.READ_MEDIA_IMAGES),
        )
    }

    @Test
    fun `api 34 and above also asks for the selected photos permission`() {
        val permissions = GifLibrary.requiredReadPermissions(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assertTrue(
            "API 34+ 必须同时申请 READ_MEDIA_VISUAL_USER_SELECTED（用户在弹窗里选「仅允许部分照片」）",
            permissions.contains(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
        )
    }

    @Test
    fun `older devices ask for legacy external storage`() {
        assertEquals(
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            GifLibrary.requiredReadPermissions(Build.VERSION_CODES.S).toList(),
        )
    }
}
