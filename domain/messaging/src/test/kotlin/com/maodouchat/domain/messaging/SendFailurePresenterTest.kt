package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals

class SendFailurePresenterTest {

    @Test
    fun `local crypto not ready maps to crypto kind`() {
        assertEquals(
            SendFailureKind.CRYPTO_NOT_READY,
            SendFailurePresenter.classify(LocalCryptoNotReadyException()),
        )
    }

    @Test
    fun `wrapped crypto not ready is found through the cause chain`() {
        val wrapped = IllegalStateException("outer", LocalCryptoNotReadyException("bootstrapping"))
        assertEquals(SendFailureKind.CRYPTO_NOT_READY, SendFailurePresenter.classify(wrapped))
    }

    @Test
    fun `crypto wins over a network cause underneath`() {
        val mixed = IllegalStateException(
            "outer",
            LocalCryptoNotReadyException().apply {
                initCause(IOException("underlying socket"))
            },
        )
        assertEquals(SendFailureKind.CRYPTO_NOT_READY, SendFailurePresenter.classify(mixed))
    }

    @Test
    fun `api timeout and network kinds map to network`() {
        assertEquals(
            SendFailureKind.NETWORK,
            SendFailurePresenter.classify(ApiException(kind = ApiFailureKind.TIMEOUT)),
        )
        assertEquals(
            SendFailureKind.NETWORK,
            SendFailurePresenter.classify(ApiException(kind = ApiFailureKind.NETWORK)),
        )
    }

    @Test
    fun `transport exceptions map to network`() {
        listOf(
            SocketTimeoutException("timeout"),
            UnknownHostException("host"),
            ConnectException("refused"),
            NoRouteToHostException("unreachable"),
            IOException("io"),
        ).forEach { error ->
            assertEquals(SendFailureKind.NETWORK, SendFailurePresenter.classify(error), error.toString())
        }
    }

    @Test
    fun `http failures are not network and fall back to unknown`() {
        assertEquals(
            SendFailureKind.UNKNOWN,
            SendFailurePresenter.classify(ApiException(kind = ApiFailureKind.HTTP, statusCode = 500)),
        )
    }

    @Test
    fun `unknown exceptions map to unknown regardless of message`() {
        // message 里带 reason 也不能被当成分类依据。
        assertEquals(
            SendFailureKind.UNKNOWN,
            SendFailurePresenter.classify(RuntimeException("signal_local_crypto_not_ready")),
        )
        assertEquals(
            SendFailureKind.UNKNOWN,
            SendFailurePresenter.classify(RuntimeException()),
        )
    }
}
