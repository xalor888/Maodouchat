package com.maodouchat.watermark

import android.annotation.SuppressLint
import android.content.SharedPreferences

/**
 * 同步提交并返回 commit() 是否成功。
 *
 * KTX 的 edit(commit = true) 不暴露 commit() 的布尔结果，而水印密钥存储必须以落盘结果为准
 * （失败时拒绝返回未持久化的密钥，见 WatermarkKeyStoreTest / WatermarkSigningKeyStoreTest）。
 * 集中在这一个入口豁免 UseKtx，比在十来个调用点逐个抑制干净。
 */
@SuppressLint("UseKtx")
internal fun SharedPreferences.commitEdit(action: SharedPreferences.Editor.() -> Unit): Boolean {
    val editor = edit()
    action(editor)
    return editor.commit()
}
