package com.maodouchat.core.model


class ApiException(
    val kind: ApiFailureKind,
    val statusCode: Int? = null,
    val serverMessage: String? = null,
    val serverCode: String? = null,
    /**
     * `true` means the request may already have reached the server. Callers that can incur a
     * charge or another non-idempotent side effect must require an explicit user retry.
     */
    val requestMayHaveReachedServer: Boolean = true,
    /** Server-provided Retry-After / body retryAfterSeconds when present. */
    val retryAfterSeconds: Long? = null,
    /** Present on DEVICE_SESSION_SLOT_MISMATCH: the slot owned by the authenticated session. */
    val boundDeviceId: Int? = null,
    cause: Throwable? = null
) : Exception(serverMessage, cause)
