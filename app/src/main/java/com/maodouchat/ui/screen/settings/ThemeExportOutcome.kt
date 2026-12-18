package com.maodouchat.ui.screen.settings

/**
 * `.attheme` SAF 导出结果。
 *
 * 写入是用户可见的持久化动作：只有目标流确实写完才允许提示“已导出”；
 * 选中文件后写入抛错必须落到失败提示，不能把失败伪装成成功。
 */
internal enum class ThemeExportOutcome {
    SUCCESS,
    FAILURE,
}

internal fun writeAtThemeExport(
    text: String,
    openOutputStream: () -> java.io.OutputStream?,
): ThemeExportOutcome = try {
    val stream = openOutputStream()
    if (stream == null) {
        ThemeExportOutcome.FAILURE
    } else {
        stream.use { it.write(text.toByteArray()) }
        ThemeExportOutcome.SUCCESS
    }
} catch (error: Exception) {
    ThemeExportOutcome.FAILURE
}

