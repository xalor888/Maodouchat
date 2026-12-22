package com.maodouchat.plugin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PluginSignatureTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private lateinit var trustStore: PluginSignatureTrustStore
    private lateinit var registry: PluginRegistryStore

    @Before
    fun setUp() {
        trustStore = PluginSignatureTrustStore(prefsName = "test_plugin_sig_trust")
        registry = PluginRegistryStore(
            prefsName = "test_plugin_sig_registry",
            logger = {},
            trustStore = trustStore,
        )
        registry.clear(context)
    }

    @After
    fun tearDown() {
        registry.clear(context)
    }

    private fun generateEcKeyPair(curve: String = "secp256r1"): KeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec(curve))
        return gen.generateKeyPair()
    }

    private fun signManifest(manifest: PluginManifest, keyPair: KeyPair): PluginManifest {
        val payload = PluginManifestCodec.encode(manifest.copy(signature = null)).toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(payload)
        val sigBytes = signer.sign()
        val pubB64 = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val sigB64 = Base64.getEncoder().encodeToString(sigBytes)
        return manifest.copy(
            signature = PluginSignature(
                algo = PluginSignatureVerifier.ALGO_ECDSA_P256_SHA256,
                publicKey = pubB64,
                sig = sigB64,
            ),
        )
    }

    private fun sampleManifest(
        id: String = "com.example.signed-plugin",
        name: String = "Signed Plugin",
        version: String = "1.0.0",
    ): PluginManifest = PluginManifest(
        id = id,
        name = name,
        version = version,
        author = "Tester",
        description = "Manifest used for signature tests",
        kind = PluginKind.DECLARATIVE_UI,
        ui = PluginUiSpec(
            messageDecorations = listOf(
                MessageDecorationRule(
                    id = "tag",
                    match = DecorationMatch(type = "TEXT", textContains = "sig"),
                    badge = DecorationBadge(text = "OK", color = 0xFF00AA55.toInt()),
                ),
            ),
        ),
    )

    @Test
    fun `manifest without signature decodes as unsigned and installs when unpinned`() {
        val raw = """
            {
              "format": "maodou-plugin/1",
              "id": "com.example.unsigned",
              "name": "Unsigned Plugin",
              "version": "1.0.0",
              "kind": "DECLARATIVE_UI"
            }
        """.trimIndent()

        val decoded = PluginManifestCodec.decode(raw)
        assertTrue(decoded is PluginDecodeResult.Ok)
        val manifest = (decoded as PluginDecodeResult.Ok).manifest
        assertNull(manifest.signature)
        assertEquals(SignatureVerdict.Unsigned, PluginSignatureVerifier.verify(manifest))

        val installRes = registry.install(context, manifest)
        assertTrue(installRes is PluginInstallResult.Installed)
        assertEquals(
            SignatureVerdict.Unsigned,
            (installRes as PluginInstallResult.Installed).signatureVerdict,
        )
        assertNull(trustStore.pinnedKey(context, manifest.id))
    }

    @Test
    fun `valid ECDSA P-256 signature verifies and pins public key on first install`() {
        val keyPair = generateEcKeyPair()
        val signed = signManifest(sampleManifest(), keyPair)

        assertEquals(SignatureVerdict.Verified, PluginSignatureVerifier.verify(signed))

        val installRes = registry.install(context, signed)
        assertTrue(installRes is PluginInstallResult.Installed)
        assertEquals(
            SignatureVerdict.Verified,
            (installRes as PluginInstallResult.Installed).signatureVerdict,
        )
        assertEquals(signed.signature!!.publicKey, trustStore.pinnedKey(context, signed.id))
    }

    @Test
    fun `tampering manifest name invalidates signature and rejects install`() {
        val keyPair = generateEcKeyPair()
        val signed = signManifest(sampleManifest(name = "Original Name"), keyPair)
        val tampered = signed.copy(name = "Tampered Name")

        val verdict = PluginSignatureVerifier.verify(tampered)
        assertTrue(verdict is SignatureVerdict.Invalid)
        assertEquals(
            PluginSignatureVerifier.ERROR_MISMATCH,
            (verdict as SignatureVerdict.Invalid).reason,
        )

        val installRes = registry.install(context, tampered)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = tampered.id,
                reason = PluginSignatureVerifier.ERROR_MISMATCH,
            ),
            installRes,
        )
        assertNull(trustStore.pinnedKey(context, tampered.id))
        assertTrue(registry.installedPlugins().isEmpty())
    }

    @Test
    fun `different key for pinned plugin id returns KEY_MISMATCH and rejects install`() {
        val keyA = generateEcKeyPair()
        val keyB = generateEcKeyPair()
        val signedA = signManifest(sampleManifest(version = "1.0.0"), keyA)
        val signedB = signManifest(sampleManifest(version = "1.1.0"), keyB)

        val firstInstall = registry.install(context, signedA)
        assertTrue(firstInstall is PluginInstallResult.Installed)
        val pinnedA = trustStore.pinnedKey(context, signedA.id)
        assertNotNull(pinnedA)

        // While still installed, another key must fail with KEY_MISMATCH (not DuplicateId).
        val conflictWhileInstalled = registry.install(context, signedB)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = signedB.id,
                reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
            ),
            conflictWhileInstalled,
        )

        // Uninstall must NOT remove the TOFU pin.
        assertTrue(registry.uninstall(context, signedA.id))
        assertEquals(pinnedA, trustStore.pinnedKey(context, signedA.id))

        val verifyWithPin = PluginSignatureVerifier.verifyWithPin(signedB, pinnedA)
        assertEquals(
            SignatureVerdict.Invalid(PluginSignatureVerifier.ERROR_KEY_MISMATCH),
            verifyWithPin,
        )

        val conflictAfterUninstall = registry.install(context, signedB)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = signedB.id,
                reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
            ),
            conflictAfterUninstall,
        )
        assertEquals(pinnedA, trustStore.pinnedKey(context, signedA.id))
        assertTrue(registry.installedPlugins().isEmpty())
    }

    @Test
    fun `unsigned manifest for pinned plugin id is rejected with PLUGIN_SIGNATURE_REQUIRED`() {
        val keyA = generateEcKeyPair()
        val signedA = signManifest(sampleManifest(version = "1.0.0"), keyA)
        val unsignedUpdate = sampleManifest(version = "2.0.0")

        assertTrue(registry.install(context, signedA) is PluginInstallResult.Installed)

        // Reject downgrade while installed.
        val downgradeInstalled = registry.install(context, unsignedUpdate)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = unsignedUpdate.id,
                reason = PluginSignatureVerifier.ERROR_SIGNATURE_REQUIRED,
            ),
            downgradeInstalled,
        )

        // Reject downgrade even after uninstall.
        assertTrue(registry.uninstall(context, signedA.id))
        val downgradeAfterUninstall = registry.install(context, unsignedUpdate)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = unsignedUpdate.id,
                reason = PluginSignatureVerifier.ERROR_SIGNATURE_REQUIRED,
            ),
            downgradeAfterUninstall,
        )
        assertTrue(registry.installedPlugins().isEmpty())
    }

    @Test
    fun `invalid algo, bad base64, non-P256 key, and bad sig length fail decode with InvalidSignature`() {
        val keyPair = generateEcKeyPair()
        val validPub = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val validSig = signManifest(sampleManifest(), keyPair).signature!!.sig
        val p384Pub = Base64.getEncoder().encodeToString(generateEcKeyPair("secp384r1").public.encoded)
        val badKeyBytes = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5))
        val tooShortSig = Base64.getEncoder().encodeToString(ByteArray(4) { 1 })
        val tooLongSig = Base64.getEncoder().encodeToString(ByteArray(81) { 1 })

        fun rawWithSig(sigJson: String): String = """
            {
              "format": "maodou-plugin/1",
              "id": "com.example.bad-sig",
              "name": "Bad Sig",
              "version": "1.0.0",
              "kind": "DECLARATIVE_UI",
              "signature": $sigJson
            }
        """.trimIndent()

        val cases = listOf(
            """"not-an-object"""",
            """{"algo":"ed25519","publicKey":"$validPub","sig":"$validSig"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"!!!not-base64!!!","sig":"$validSig"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"$validPub","sig":"***bad***"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"$badKeyBytes","sig":"$validSig"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"$p384Pub","sig":"$validSig"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"$validPub","sig":"$tooShortSig"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"$validPub","sig":"$tooLongSig"}""",
            """{"algo":"ecdsa-p256-sha256","publicKey":"$validPub"}""",
        )

        for (sigJson in cases) {
            val result = PluginManifestCodec.decode(rawWithSig(sigJson))
            assertTrue("Expected failure for $sigJson", result is PluginDecodeResult.Failure)
            val failure = result as PluginDecodeResult.Failure
            assertTrue(
                "Expected InvalidSignature for $sigJson, got ${failure.error}",
                failure.error is PluginError.InvalidSignature,
            )
            assertEquals("PLUGIN_INVALID_SIGNATURE", failure.reason)
        }
    }

    @Test
    fun `encode and decode round trip preserves signature base64 verbatim`() {
        val keyPair = generateEcKeyPair()
        val signed = signManifest(sampleManifest(), keyPair)

        val encoded = PluginManifestCodec.encode(signed)
        val decoded = PluginManifestCodec.decode(encoded)
        assertTrue(decoded is PluginDecodeResult.Ok)
        val roundTripped = (decoded as PluginDecodeResult.Ok).manifest

        val expectedSig = requireNotNull(signed.signature)
        val actualSig = requireNotNull(roundTripped.signature)
        assertEquals(expectedSig, actualSig)
        assertEquals(expectedSig.algo, actualSig.algo)
        assertEquals(expectedSig.publicKey, actualSig.publicKey)
        assertEquals(expectedSig.sig, actualSig.sig)
        assertEquals(SignatureVerdict.Verified, PluginSignatureVerifier.verify(roundTripped))
    }

    @Test
    fun `explicit repin API allows installing plugin signed with new key`() {
        val keyA = generateEcKeyPair()
        val keyB = generateEcKeyPair()
        val signedA = signManifest(sampleManifest(version = "1.0.0"), keyA)
        val signedB = signManifest(sampleManifest(version = "2.0.0"), keyB)
        val pubB = requireNotNull(signedB.signature).publicKey

        assertTrue(registry.install(context, signedA) is PluginInstallResult.Installed)
        assertTrue(registry.uninstall(context, signedA.id))

        assertFalse(trustStore.pin(context, signedB.id, pubB))
        registry.repin(context, signedB.id, pubB)

        val reinstalled = registry.install(context, signedB)
        assertTrue(reinstalled is PluginInstallResult.Installed)
        assertEquals(
            SignatureVerdict.Verified,
            (reinstalled as PluginInstallResult.Installed).signatureVerdict,
        )
        assertEquals(pubB, trustStore.pinnedKey(context, signedB.id))
    }

    @Test
    fun `verify never throws for directly constructed invalid signature fields`() {
        val brokenManifest = sampleManifest().copy(
            signature = PluginSignature(
                algo = "ecdsa-p256-sha256",
                publicKey = "not-valid-b64%%%",
                sig = "not-valid-b64%%%",
            ),
        )
        val verdict = PluginSignatureVerifier.verify(brokenManifest)
        assertTrue(verdict is SignatureVerdict.Invalid)
        assertEquals(
            PluginSignatureVerifier.ERROR_INVALID_KEY,
            (verdict as SignatureVerdict.Invalid).reason,
        )

        val badAlgo = sampleManifest().copy(
            signature = PluginSignature(
                algo = "rsa-pss",
                publicKey = "AAAA",
                sig = "AAAA",
            ),
        )
        assertEquals(
            SignatureVerdict.Invalid(PluginSignatureVerifier.ERROR_UNSUPPORTED_ALGO),
            PluginSignatureVerifier.verify(badAlgo),
        )
    }

    @Test
    fun `trust store persists pinned keys across registry reload and clears cleanly`() {
        val keyPair = generateEcKeyPair()
        val signed = signManifest(sampleManifest(), keyPair)

        assertTrue(registry.install(context, signed) is PluginInstallResult.Installed)

        val reloadedTrust = PluginSignatureTrustStore(prefsName = "test_plugin_sig_trust")
        val reloadedRegistry = PluginRegistryStore(
            prefsName = "test_plugin_sig_registry",
            logger = {},
            trustStore = reloadedTrust,
        )
        assertEquals(1, reloadedRegistry.load(context))
        assertEquals(signed.signature!!.publicKey, reloadedTrust.pinnedKey(context, signed.id))

        reloadedTrust.clear(context)
        assertNull(reloadedTrust.pinnedKey(context, signed.id))
    }

    @Test
    fun `keyFingerprint matches SHA-256 prefix of SPKI DER, is stable, and differentiates keys`() {
        val keyA = generateEcKeyPair()
        val keyB = generateEcKeyPair()
        val pubA = Base64.getEncoder().encodeToString(keyA.public.encoded)
        val pubB = Base64.getEncoder().encodeToString(keyB.public.encoded)

        val expectedA = java.security.MessageDigest.getInstance("SHA-256")
            .digest(keyA.public.encoded)
            .take(8)
            .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

        val fpA1 = PluginSignatureVerifier.keyFingerprint(pubA)
        val fpA2 = PluginSignatureVerifier.keyFingerprint(pubA)
        val fpB = PluginSignatureVerifier.keyFingerprint(pubB)

        assertNotNull(fpA1)
        assertEquals(16, fpA1!!.length)
        assertEquals(expectedA, fpA1)
        assertEquals(fpA1, fpA2)
        assertNotNull(fpB)
        assertTrue(fpA1 != fpB)
    }

    @Test
    fun `keyFingerprint returns null for empty, whitespace, or invalid base64`() {
        val validPub = Base64.getEncoder().encodeToString(generateEcKeyPair().public.encoded)
        assertNull(PluginSignatureVerifier.keyFingerprint(""))
        assertNull(PluginSignatureVerifier.keyFingerprint("   "))
        assertNull(PluginSignatureVerifier.keyFingerprint("!!!not-base64!!!"))
        assertNull(PluginSignatureVerifier.keyFingerprint("not-valid-b64%%%"))
        assertNull(PluginSignatureVerifier.keyFingerprint("$validPub\n"))
        assertNull(PluginSignatureVerifier.keyFingerprint(" $validPub"))
    }

    @Test
    fun `repin then install updates pinned key and rejects old key afterwards`() {
        val keyA = generateEcKeyPair()
        val keyB = generateEcKeyPair()
        val signedA = signManifest(sampleManifest(version = "1.0.0"), keyA)
        val signedB = signManifest(sampleManifest(version = "2.0.0"), keyB)
        val pubA = requireNotNull(signedA.signature).publicKey
        val pubB = requireNotNull(signedB.signature).publicKey

        // 1) First signed install with keyA succeeds and pins keyA.
        val firstInstall = registry.install(context, signedA)
        assertTrue(firstInstall is PluginInstallResult.Installed)
        assertEquals(pubA, registry.pinnedKey(context, signedA.id))

        // 2) Uninstall and attempt install with keyB -> KEY_MISMATCH.
        assertTrue(registry.uninstall(context, signedA.id))
        val rejectedB = registry.install(context, signedB)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = signedB.id,
                reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
            ),
            rejectedB,
        )
        assertEquals(pubA, registry.pinnedKey(context, signedA.id))

        // 3) Explicit repin to keyB then reinstall same manifest -> succeeds and updates pin to keyB.
        registry.repin(context, signedB.id, pubB)
        val reinstalledB = registry.install(context, signedB)
        assertTrue(reinstalledB is PluginInstallResult.Installed)
        assertEquals(
            SignatureVerdict.Verified,
            (reinstalledB as PluginInstallResult.Installed).signatureVerdict,
        )
        assertEquals(pubB, registry.pinnedKey(context, signedB.id))

        // 4) Uninstall and try installing old keyA manifest again -> KEY_MISMATCH.
        assertTrue(registry.uninstall(context, signedB.id))
        val rejectedOldA = registry.install(context, signedA)
        assertEquals(
            PluginInstallResult.SignatureRejected(
                id = signedA.id,
                reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
            ),
            rejectedOldA,
        )
        assertEquals(pubB, registry.pinnedKey(context, signedA.id))
    }
}
