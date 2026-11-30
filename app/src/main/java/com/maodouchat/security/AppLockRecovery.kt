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
    suspend fun signOutAndEraseLocalData(context: Context): Boolean {
        val ownerUserId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() }
        AppLockManager.setEnabled(context, false)
        return SecureSessionAccess.manager.purgeLocalSession(
            destroyEncryptedDatabase = true,
            expectedOwnerUserId = ownerUserId,
        )
    }
}
