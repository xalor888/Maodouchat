package com.maodouchat.ui.screen.contacts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.maodouchat.navigation.ContactsCreateIntent

/**
 * 消费 [ContactsCreateIntent] 的一次性意图，把「切到联系人 Tab」补完为「顺带打开建群/建频道」。
 * 单独成文件是为了不撑大已冻结行数上限的 ContactsListScreen.kt。
 */
@Composable
internal fun ContactsCreateIntentEffect(onNewGroup: () -> Unit, onNewChannel: () -> Unit) {
    LaunchedEffect(ContactsCreateIntent.pending) {
        when (ContactsCreateIntent.consume()) {
            ContactsCreateIntent.Kind.NEW_GROUP -> onNewGroup()
            ContactsCreateIntent.Kind.NEW_CHANNEL -> onNewChannel()
            null -> Unit
        }
    }
}
