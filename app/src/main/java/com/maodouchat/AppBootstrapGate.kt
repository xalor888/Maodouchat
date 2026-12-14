package com.maodouchat

import android.app.Application
import android.os.Build
import java.io.File

/**
 * P0-10：只有主进程可以执行 MaodouchatApp.onCreate() 的 bootstrap。
 *
 * `:pushdaemon` 等独立进程只承载轻量服务，禁止打开 SQLCipher、
 * 创建 SignalProtocol / MessagingV2Runtime 或建立第二条 WebSocket。
 * 进程名未知时保持旧行为（按主进程处理），避免误伤正常启动。
 */
fun shouldRunAppBootstrap(processName: String?, packageName: String): Boolean =
    processName.isNullOrBlank() || processName == packageName

/** API 28+ 用 Application.getProcessName()；26/27 回退 /proc/self/cmdline。 */
fun currentProcessName(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Application.getProcessName()
    } else {
        runCatching { File("/proc/self/cmdline").readText().trim('\u0000') }.getOrNull()
    }
