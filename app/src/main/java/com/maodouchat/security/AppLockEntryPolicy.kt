package com.maodouchat.security

import android.content.Context

/**
 * Shared app-lock decision for every entry point that can surface chat data.
 *
 * `MainActivity` renders its main surface behind the lock gate; secondary entry
 * points that are exported or reachable without the main task (for example the
 * conversation widget configuration activity) must consult [requiresUnlock]
 * before composing content.
 */
object AppLockEntryPolicy {
    fun requiresUnlock(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean =
        AppLockManager.shouldLock(context, nowMillis)

    fun noteUnlocked(context: Context) = AppLockManager.markUnlocked(context)
}
