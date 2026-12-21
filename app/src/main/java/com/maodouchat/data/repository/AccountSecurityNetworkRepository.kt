package com.maodouchat.data.repository

import com.maodouchat.network.ApiService
import com.maodouchat.core.model.CurrentUserPublicResponse
import com.maodouchat.core.model.DeleteAccountResponse
import com.maodouchat.core.model.DeviceInfoDto
import com.maodouchat.core.model.PresenceExceptionsDto
import com.maodouchat.core.model.SetUsernameResponse
import com.maodouchat.core.model.UserDto
import com.maodouchat.core.model.UserPrivacyDto

/**
 * 账号与设备安全相关的远端调用（G328c）。
 *
 * 覆盖「设置 → 账号与安全」那一屏真正需要的东西：资料与头像、用户名、设备清单与设备确认、
 * 全端下线、注销账号、拉黑名单。
 *
 * 为什么不塞进 `settings/repository/VersionedSettingsRepository`：那个仓库管的是
 * 可版本化的偏好（隐私开关、客户端偏好，带冲突合并与乐观并发），而这里的操作是
 * 一次性命令（改名字、删设备、注销），没有版本语义。混在一起会让「哪些操作需要版本号」
 * 变成需要读实现的隐知识。
 *
 * 刻意很薄（不缓存、不重试），构造器接受 lambda 因而自身可测。
 */
internal class AccountSecurityNetworkRepository(
    private val updateProfileApi: suspend (String, String?, String?) -> Result<UserDto> =
        { token, name, status -> ApiService.updateProfile(token, name, status) },
    private val uploadAvatarApi: suspend (String, String) -> Result<String> =
        { token, base64 -> ApiService.uploadAvatar(token, base64) },
    private val removeAvatarApi: suspend (String) -> Result<Unit> = { token -> ApiService.removeAvatar(token) },
    private val setUsernameApi: suspend (String, String) -> Result<SetUsernameResponse> =
        { token, username -> ApiService.setUsername(token, username) },
    private val clearUsernameApi: suspend (String) -> Result<Unit> = { token -> ApiService.clearUsername(token) },
    private val getDevicesApi: suspend (String, String, Int?) -> Result<List<DeviceInfoDto>> =
        { token, userId, currentDeviceId -> ApiService.getDevices(token, userId, currentDeviceId) },
    private val renameDeviceApi: suspend (String, Int, String) -> Result<Unit> =
        { token, deviceId, name -> ApiService.renameMyDevice(token, deviceId, name) },
    private val removeDeviceApi: suspend (String, Int) -> Result<Unit> =
        { token, deviceId -> ApiService.removeMyDevice(token, deviceId) },
    private val confirmDeviceApi: suspend (String, Int, Int, String) -> Result<Unit> =
        { token, deviceId, approverDeviceId, signature ->
            ApiService.confirmMyDevice(token, deviceId, approverDeviceId, signature)
        },
    private val logoutAllApi: suspend (String) -> Result<Unit> = { token -> ApiService.logoutAll(token) },
    private val deleteAccountApi: suspend (String, String) -> Result<DeleteAccountResponse> =
        { token, password -> ApiService.deleteAccount(token, password) },
    private val currentUserPublicApi: suspend (String) -> Result<CurrentUserPublicResponse> =
        { token -> ApiService.getCurrentUserPublic(token) },
    private val blockedDetailsApi: suspend (String) -> Result<List<UserDto>> =
        { token -> ApiService.getBlockedUserDetails(token) },
    private val unblockApi: suspend (String, String) -> Result<Unit> =
        { token, userId -> ApiService.unblockUser(token, userId) },
    private val privacyApi: suspend (String) -> Result<UserPrivacyDto> =
        { token -> ApiService.getPrivacy(token) },
    private val updatePrivacyApi: suspend (String, String?) -> Result<UserPrivacyDto> =
        { token, defaultPostVisibility -> ApiService.updatePrivacy(token, defaultPostVisibility = defaultPostVisibility) },
    private val presenceExceptionsApi: suspend (String) -> Result<PresenceExceptionsDto> =
        { token -> ApiService.getPresenceExceptions(token) },
    private val updatePresenceExceptionsApi: suspend (String, List<String>, List<String>) -> Result<PresenceExceptionsDto> =
        { token, allow, deny -> ApiService.updatePresenceExceptions(token, allow, deny) },
    private val changePasswordApi: suspend (String, String, String) -> Result<Unit> =
        { token, oldPassword, newPassword -> ApiService.changePassword(token, oldPassword, newPassword) },
) {
    suspend fun updateProfile(
        token: String? = null,
        name: String? = null,
        status: String? = null,
    ): Result<UserDto> = updateProfileApi(token ?: currentAccessToken(), name, status)

    suspend fun uploadAvatar(token: String? = null, base64Data: String): Result<String> =
        uploadAvatarApi(token ?: currentAccessToken(), base64Data)

    suspend fun removeAvatar(token: String? = null): Result<Unit> =
        removeAvatarApi(token ?: currentAccessToken())

    suspend fun setUsername(token: String? = null, username: String): Result<SetUsernameResponse> =
        setUsernameApi(token ?: currentAccessToken(), username)

    suspend fun clearUsername(token: String? = null): Result<Unit> =
        clearUsernameApi(token ?: currentAccessToken())

    suspend fun devices(
        token: String? = null,
        userId: String,
        currentDeviceId: Int? = null,
    ): Result<List<DeviceInfoDto>> = getDevicesApi(token ?: currentAccessToken(), userId, currentDeviceId)

    suspend fun renameDevice(
        token: String? = null,
        deviceId: Int,
        deviceName: String,
    ): Result<Unit> = renameDeviceApi(token ?: currentAccessToken(), deviceId, deviceName)

    suspend fun removeDevice(token: String? = null, deviceId: Int): Result<Unit> =
        removeDeviceApi(token ?: currentAccessToken(), deviceId)

    suspend fun confirmDevice(
        token: String? = null,
        deviceId: Int,
        approverDeviceId: Int,
        signature: String,
    ): Result<Unit> = confirmDeviceApi(token ?: currentAccessToken(), deviceId, approverDeviceId, signature)

    suspend fun logoutAll(token: String? = null): Result<Unit> = logoutAllApi(token ?: currentAccessToken())

    suspend fun deleteAccount(token: String? = null, password: String): Result<DeleteAccountResponse> =
        deleteAccountApi(token ?: currentAccessToken(), password)

    suspend fun currentUserPublic(token: String? = null): Result<CurrentUserPublicResponse> =
        currentUserPublicApi(token ?: currentAccessToken())

    suspend fun blockedUserDetails(token: String? = null): Result<List<UserDto>> =
        blockedDetailsApi(token ?: currentAccessToken())

    suspend fun unblock(token: String? = null, userId: String): Result<Unit> =
        unblockApi(token ?: currentAccessToken(), userId)

    /**
     * 改密码。归在本类而不是「设置页仓库」：服务端通常要求旧密码 + 会失效其他会话，
     * 与 `deleteAccount`/`logoutAll` 是同一族「账号级凭据操作」。
     */
    suspend fun changePassword(
        token: String? = null,
        oldPassword: String,
        newPassword: String,
    ): Result<Unit> = changePasswordApi(token ?: currentAccessToken(), oldPassword, newPassword)

    /**
     * 隐私设置（谁能看到在线状态、能不能被搜到、动态默认可见性）。
     *
     * `updatePrivacy` 在 `ApiService` 上有 5 个可空字段，这里只暴露改得动的那个：
     * 目前只有「动态默认可见性」在客户端有入口，其余由服务端/其他端维护。
     * 把 5 个都透传会让调用方以为能改别的，其实是给了一个改不动的旋钮。
     */
    suspend fun privacy(token: String? = null): Result<UserPrivacyDto> =
        privacyApi(token ?: currentAccessToken())

    suspend fun updateDefaultPostVisibility(
        token: String,
        defaultPostVisibility: String?,
    ): Result<UserPrivacyDto> = updatePrivacyApi(token, defaultPostVisibility)

    /**
     * 在线状态例外名单（ALLOW/DENY，DENY 优先，单侧上限 200；规范化/去重/过滤自身由服务端负责）。
     */
    suspend fun presenceExceptions(token: String? = null): Result<PresenceExceptionsDto> =
        presenceExceptionsApi(token ?: currentAccessToken())

    suspend fun replacePresenceExceptions(
        token: String? = null,
        allow: List<String> = emptyList(),
        deny: List<String> = emptyList(),
    ): Result<PresenceExceptionsDto> =
        updatePresenceExceptionsApi(token ?: currentAccessToken(), allow, deny)
}
