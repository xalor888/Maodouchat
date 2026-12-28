package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.maodouchat.core.model.GroupLifecycleService
import com.maodouchat.crypto.SessionCipherOccupancy
import com.maodouchat.data.repository.ChatNetworkRepository
import com.maodouchat.domain.conversation.ChatGroupCallController
import com.maodouchat.domain.conversation.ChatModerationController
import com.maodouchat.domain.groups.ChatBotGroupActionController
import com.maodouchat.domain.groups.GroupLifecycleCoordinator
import com.maodouchat.domain.messaging.ChatSessionCipherController
import com.maodouchat.domain.messaging.IdentityVerificationController
import com.maodouchat.group.GroupDetailAccess
import com.maodouchat.group.createAndroidGroupLifecycleService
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.util.SecretDeviceVerifyPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update

internal class ChatDetailGroupSecurityDeps(
    application: Application,
    host: ChatDetailViewModel,
    core: ChatDetailCoreDeps,
) {
    internal val groupLifecycleCoordinator = GroupLifecycleCoordinator(
        ownerUserId = { CurrentSession.ownerUserId() },
        token = { CurrentSession.snapshot().token.orEmpty() },
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        fetchChat = { liveToken, targetChatId ->
            ChatNetworkRepository().chats(liveToken).map { chats -> chats.firstOrNull { it.id == targetChatId } }
        },
        invalidateEpoch = core.groupMessagingCoordinator::invalidateSenderKey,
    )

    internal val groupLifecycleService: GroupLifecycleService by lazy {
        createAndroidGroupLifecycleService(
            coordinator = groupLifecycleCoordinator,
            membershipStore = GroupDetailAccess.groupMembershipStore,
        )
    }

    internal val moderationController = ChatModerationController(
        moderationGateway = ChatModerationNetworkGateway(),
        moderationEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.BLOCK_REPORT) },
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        token = { host.token },
        activeChatId = { host.activeChatId },
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        text = { message, args -> host.text(chatModerationMessageResId(message), *args) },
    )

    internal val botGroupActionController = ChatBotGroupActionController(
        scope = host.viewModelScope,
        groupLifecycleCoordinator = groupLifecycleCoordinator,
        botGroupActionGateway = BotGroupActionNetworkGateway(),
        ownerUserId = { host.currentUserId },
        token = { host.token },
        activeChatId = { host.activeChatId },
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        text = { message, args -> host.text(botGroupActionMessageResId(message), *args) },
        quantityText = { message, quantity, args -> host.quantityText(botGroupActionMessageResId(message), quantity, *args) },
        logWarning = { Log.w("ChatDetail", it) },
    )

    internal val identityVerificationController = IdentityVerificationController(
        scope = host.viewModelScope,
        resetDirectIdentityForGroup = core.groupSecurityStateController::resetDirectIdentityForGroup,
        uiState = host._uiState,
        text = { key -> host.text(identityVerificationTextResId(key)) },
        currentUserId = { host.currentUserId },
        sessionToken = { CurrentSession.snapshot().token },
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        safetyCodeEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.SAFETY_CODE) },
        deviceVerifyEnabled = { SecretDeviceVerifyPrefs.isEnabled(application) },
        markFingerprintVerified = { fp -> SecretDeviceVerifyPrefs.markFingerprintVerified(application, fp) },
        getRemoteDeviceSafetyStates = core.signalProtocol::getRemoteDeviceSafetyStates,
        markIdentityVerified = core.signalProtocol::markIdentityVerified,
        ioDispatcher = Dispatchers.IO,
    )

    internal val sessionCipherController = ChatSessionCipherController(
        initialChatId = host.chatId,
        getChatById = core.chatRepo::getChatById,
        acquireOccupancy = SessionCipherOccupancy::acquire,
        occupyOccupancy = { lease, chatId, peerId, updatePeer ->
            SessionCipherOccupancy.occupy(lease, chatId, peerId, updatePeer)
        },
        releaseOccupancy = { lease -> SessionCipherOccupancy.release(lease) },
        currentUserId = { host.currentUserId },
    )

    internal val groupCallController = ChatGroupCallController(
        uiState = host._uiState,
        currentUserId = { host.currentUserId },
        callsEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.CALLS) },
        videoCallEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.VIDEO_CALL) },
        voiceCallEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.VOICE_CALL) },
        text = { message -> host.text(chatGroupCallMessageResId(message)) },
    )
}
