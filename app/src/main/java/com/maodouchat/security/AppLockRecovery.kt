package com.maodouchat.security

import android.content.Context
import com.maodouchat.session.CurrentSession

/**
 * "Forgot PIN" recovery for the app lock: sign out and erase all local account
 * data. Reuses the existing local purge path, but with the encrypted database
 * destroyed (`ACCOUNT_SWITCH` semantics) because the user cannot prove app-lock
 * ownership; keeping SQLCipher history would leave protected content at rest.
 *
 * The app lock is disabled first: otherwise the next login for the same account
 * would immediately hit the same lock screen and the outlet would not recover.
 */
object AppLockRecovery {
    suspend fun signOutAndEraseLocalData(context: Context): Boolean =
        signOutAndEraseLocalData(
            context = context,
            purge = { destroyDatabase, ownerUserId ->
                SecureSessionAccess.manager.purgeLocalSession(
                    destroyEncryptedDatabase = destroyDatabase,
                    expectedOwnerUserId = ownerUserId,
                )
            },
            disableAppLock = { AppLockManager.setEnabled(it, false) },
        )

    internal suspend fun signOutAndEraseLocalData(
        context: Context,
        purge: suspend (destroyDatabase: Boolean, ownerUserId: String?) -> Boolean,
        disableAppLock: (Context) -> Boolean,
    ): Boolean {
        val ownerUserId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() }
        // Purge first: if it fails (owner changed / session termination refused),
        // the encrypted store is still on disk and the lock must stay enabled.
        if (!purge(true, ownerUserId)) return false
        disableAppLock(context)
        return true
    }
}
