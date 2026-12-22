package com.maodouchat.ui.screen.settings

import com.maodouchat.plugin.PluginKind
import com.maodouchat.plugin.PluginManifest
import com.maodouchat.plugin.PluginSignature
import com.maodouchat.plugin.PluginSignatureVerifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class ThemePluginsSectionTest {

    private fun validPublicKeyBase64(): String {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        return Base64.getEncoder().encodeToString(gen.generateKeyPair().public.encoded)
    }

    private fun sampleManifest(pubKey: String): PluginManifest = PluginManifest(
        id = "com.example.theme",
        name = "Sample Theme",
        version = "1.0.0",
        kind = PluginKind.THEME,
        signature = PluginSignature(
            algo = PluginSignatureVerifier.ALGO_ECDSA_P256_SHA256,
            publicKey = pubKey,
            sig = "MEQCIA==",
        ),
    )

    @Test
    fun `canOfferRepin returns true only for KEY_MISMATCH with full valid context`() {
        val pubKey = validPublicKeyBase64()
        val manifest = sampleManifest(pubKey)

        val actionable = PluginFeedback.SignatureRejected(
            reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
            pluginId = manifest.id,
            incomingPublicKey = pubKey,
            manifest = manifest,
        )
        assertTrue(canOfferRepin(actionable))
    }

    @Test
    fun `canOfferRepin returns false when reason or context is insufficient`() {
        val pubKey = validPublicKeyBase64()
        val manifest = sampleManifest(pubKey)

        assertFalse(canOfferRepin(null))
        assertFalse(canOfferRepin(PluginFeedback.Installed("Sample")))
        assertFalse(canOfferRepin(PluginFeedback.RepinnedAndInstalled("Sample", "0123456789abcdef")))
        assertFalse(canOfferRepin(PluginFeedback.ReadFailed))
        assertFalse(canOfferRepin(PluginFeedback.DuplicateId(manifest.id)))

        assertFalse(
            canOfferRepin(
                PluginFeedback.SignatureRejected(
                    reason = PluginSignatureVerifier.ERROR_MISMATCH,
                    pluginId = manifest.id,
                    incomingPublicKey = pubKey,
                    manifest = manifest,
                ),
            ),
        )
        assertFalse(
            canOfferRepin(
                PluginFeedback.SignatureRejected(
                    reason = PluginSignatureVerifier.ERROR_SIGNATURE_REQUIRED,
                    pluginId = manifest.id,
                    incomingPublicKey = pubKey,
                    manifest = manifest,
                ),
            ),
        )
        assertFalse(
            canOfferRepin(
                PluginFeedback.SignatureRejected(
                    reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
                    pluginId = null,
                    incomingPublicKey = pubKey,
                    manifest = manifest,
                ),
            ),
        )
        assertFalse(
            canOfferRepin(
                PluginFeedback.SignatureRejected(
                    reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
                    pluginId = manifest.id,
                    incomingPublicKey = "not-valid-b64%%%",
                    manifest = manifest,
                ),
            ),
        )
        assertFalse(
            canOfferRepin(
                PluginFeedback.SignatureRejected(
                    reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
                    pluginId = manifest.id,
                    incomingPublicKey = pubKey,
                    manifest = null,
                ),
            ),
        )
    }
}
