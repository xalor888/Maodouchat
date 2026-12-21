package com.maodouchat.server.config

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OidcConfigTest {
    private val trackedProps = listOf(
        "OIDC_ENABLED",
        "OIDC_ISSUER",
        "OIDC_CLIENT_ID",
        "OIDC_CLIENT_SECRET",
        "OIDC_REDIRECT_URI",
        "OIDC_SCOPES",
        "OIDC_ALLOW_REGISTRATION",
        "OIDC_AUTO_LINK_VERIFIED_EMAIL",
        "JWT_SECRET",
        "STORAGE_DIR",
    )

    private val originalValues = trackedProps.associateWith { System.getProperty(it) }
    private var tempStorageDir: java.io.File? = null

    @AfterTest
    fun restoreSystemProperties() {
        originalValues.forEach { (key, value) ->
            if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        }
        tempStorageDir?.deleteRecursively()
        tempStorageDir = null
    }

    private fun prepareBaseServerConfig() {
        System.setProperty("JWT_SECRET", "0123456789abcdef0123456789abcdef")
        val dir = Files.createTempDirectory("oidc-config-test").toFile()
        tempStorageDir = dir
        System.setProperty("STORAGE_DIR", dir.absolutePath)
    }

    @Test
    fun `defaults are disabled and safe`() {
        trackedProps.forEach(System::clearProperty)

        assertFalse(ServerConfig.oidcEnabled)
        assertEquals("", ServerConfig.oidcIssuer)
        assertEquals("", ServerConfig.oidcClientId)
        assertEquals("", ServerConfig.oidcClientSecret)
        assertEquals("", ServerConfig.oidcRedirectUri)
        assertEquals("openid email profile", ServerConfig.oidcScopes)
        assertFalse(ServerConfig.oidcAllowRegistration)
        assertFalse(ServerConfig.oidcAutoLinkVerifiedEmail)
        assertFalse(ServerConfig.oidcConfigured())
    }

    @Test
    fun `normalizes issuer trailing slash and preserves redirect uri trailing slash`() {
        System.setProperty("OIDC_ENABLED", "true")
        System.setProperty("OIDC_ISSUER", "  HTTPS://auth.example.com/application/o/maodouchat/// ")
        System.setProperty("OIDC_CLIENT_ID", "  client-123 ")
        System.setProperty("OIDC_CLIENT_SECRET", "  secret-xyz ")
        System.setProperty("OIDC_REDIRECT_URI", "  HTTPS://chat.example.com/api/auth/oidc/callback/ ")
        System.setProperty("OIDC_SCOPES", "  ")
        System.setProperty("OIDC_ALLOW_REGISTRATION", "true")
        System.setProperty("OIDC_AUTO_LINK_VERIFIED_EMAIL", "true")

        assertTrue(ServerConfig.oidcEnabled)
        assertEquals("https://auth.example.com/application/o/maodouchat", ServerConfig.oidcIssuer)
        assertEquals("client-123", ServerConfig.oidcClientId)
        assertEquals("secret-xyz", ServerConfig.oidcClientSecret)
        assertEquals("https://chat.example.com/api/auth/oidc/callback/", ServerConfig.oidcRedirectUri)
        assertEquals("openid email profile", ServerConfig.oidcScopes)
        assertTrue(ServerConfig.oidcAllowRegistration)
        assertTrue(ServerConfig.oidcAutoLinkVerifiedEmail)
        assertTrue(ServerConfig.oidcConfigured())
    }

    @Test
    fun `disabled skips validation even with invalid oidc fields`() {
        validateOidcConfig(
            enabled = false,
            issuer = "http://insecure.invalid",
            clientId = "",
            clientSecret = "",
            redirectUri = "not-a-uri",
            baseUrl = "https://chat.example.com",
            isProduction = true,
        )

        prepareBaseServerConfig()
        System.setProperty("OIDC_ENABLED", "false")
        System.setProperty("OIDC_ISSUER", "http://bad")
        System.setProperty("OIDC_CLIENT_ID", "")
        System.setProperty("OIDC_CLIENT_SECRET", "")
        System.setProperty("OIDC_REDIRECT_URI", "bad")
        ServerConfig.validate()
    }

    @Test
    fun `validate succeeds for valid production https config`() {
        validateOidcConfig(
            enabled = true,
            issuer = "https://auth.example.com/realms/main/",
            clientId = "maodouchat",
            clientSecret = "super-secret-value",
            redirectUri = "https://chat.example.com/api/auth/oidc/callback",
            baseUrl = "https://chat.example.com/",
            isProduction = true,
        )
    }

    @Test
    fun `validate allows loopback http redirect only in non-production`() {
        validateOidcConfig(
            enabled = true,
            issuer = "https://auth.example.com",
            clientId = "maodouchat",
            clientSecret = "super-secret-value",
            redirectUri = "http://localhost:8080/api/auth/oidc/callback",
            baseUrl = "http://localhost:8080",
            isProduction = false,
        )

        assertFailsWith<IllegalArgumentException> {
            validateOidcConfig(
                enabled = true,
                issuer = "https://auth.example.com",
                clientId = "maodouchat",
                clientSecret = "super-secret-value",
                redirectUri = "http://localhost:8080/api/auth/oidc/callback",
                baseUrl = "http://localhost:8080",
                isProduction = true,
            )
        }
    }

    @Test
    fun `validate rejects non-loopback http redirect in non-production`() {
        assertFailsWith<IllegalArgumentException> {
            validateOidcConfig(
                enabled = true,
                issuer = "https://auth.example.com",
                clientId = "maodouchat",
                clientSecret = "super-secret-value",
                redirectUri = "http://chat.example.com/api/auth/oidc/callback",
                baseUrl = "http://chat.example.com",
                isProduction = false,
            )
        }
    }

    @Test
    fun `validate rejects missing or invalid issuer`() {
        val badIssuers = listOf(
            "",
            "   ",
            "http://auth.example.com",
            "https:///missing-host",
            "https://user:pass@auth.example.com",
            "https://auth.example.com?foo=bar",
            "https://auth.example.com#frag",
            "not a uri",
        )
        for (badIssuer in badIssuers) {
            assertFailsWith<IllegalArgumentException>("Expected failure for issuer='$badIssuer'") {
                validateOidcConfig(
                    enabled = true,
                    issuer = badIssuer,
                    clientId = "maodouchat",
                    clientSecret = "secret",
                    redirectUri = "https://chat.example.com/api/auth/oidc/callback",
                    baseUrl = "https://chat.example.com",
                    isProduction = true,
                )
            }
        }
    }

    @Test
    fun `validate rejects blank client id or secret`() {
        assertFailsWith<IllegalArgumentException> {
            validateOidcConfig(
                enabled = true,
                issuer = "https://auth.example.com",
                clientId = " ",
                clientSecret = "secret",
                redirectUri = "https://chat.example.com/api/auth/oidc/callback",
                baseUrl = "https://chat.example.com",
                isProduction = true,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            validateOidcConfig(
                enabled = true,
                issuer = "https://auth.example.com",
                clientId = "maodouchat",
                clientSecret = "",
                redirectUri = "https://chat.example.com/api/auth/oidc/callback",
                baseUrl = "https://chat.example.com",
                isProduction = true,
            )
        }
    }

    @Test
    fun `validate rejects redirect uri mismatches and extra components`() {
        val badRedirects = listOf(
            "",
            "https://other.example.com/api/auth/oidc/callback",
            "https://chat.example.com/api/auth/oidc/other",
            "https://chat.example.com/api/auth/oidc/callback/",
            "https://chat.example.com/api/auth/oidc/callback?next=/",
            "https://chat.example.com/api/auth/oidc/callback#hash",
            "https://user@chat.example.com/api/auth/oidc/callback",
            "https://chat.example.com/api/auth/oidc/callback/extra",
        )
        for (badRedirect in badRedirects) {
            assertFailsWith<IllegalArgumentException>("Expected failure for redirectUri='$badRedirect'") {
                validateOidcConfig(
                    enabled = true,
                    issuer = "https://auth.example.com",
                    clientId = "maodouchat",
                    clientSecret = "secret",
                    redirectUri = badRedirect,
                    baseUrl = "https://chat.example.com",
                    isProduction = true,
                )
            }
        }
    }

    @Test
    fun `ServerConfig validate runs oidc checks in non-production when enabled`() {
        prepareBaseServerConfig()
        System.setProperty("OIDC_ENABLED", "true")
        System.setProperty("OIDC_ISSUER", "http://insecure.example.com")
        System.setProperty("OIDC_CLIENT_ID", "maodouchat")
        System.setProperty("OIDC_CLIENT_SECRET", "secret")
        System.setProperty("OIDC_REDIRECT_URI", "${ServerConfig.baseUrl}${ServerConfig.OIDC_CALLBACK_PATH}")

        assertFailsWith<IllegalArgumentException> {
            ServerConfig.validate()
        }
    }

    @Test
    fun `ServerConfig validate accepts valid oidc config matching ServerConfig baseUrl`() {
        prepareBaseServerConfig()
        System.setProperty("OIDC_ENABLED", "true")
        System.setProperty("OIDC_ISSUER", "https://auth.example.com/application/o/maodouchat/")
        System.setProperty("OIDC_CLIENT_ID", "maodouchat")
        System.setProperty("OIDC_CLIENT_SECRET", "secret")
        System.setProperty("OIDC_REDIRECT_URI", "${ServerConfig.baseUrl}${ServerConfig.OIDC_CALLBACK_PATH}")

        if (ServerConfig.baseUrl.startsWith("http://localhost") ||
            ServerConfig.baseUrl.startsWith("http://127.0.0.1") ||
            ServerConfig.baseUrl.startsWith("https://")
        ) {
            ServerConfig.validate()
        }
    }
}
