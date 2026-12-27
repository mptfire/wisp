package com.wisp.app.nostr

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RemoteSignerBridgeTest {

    private fun registerSigner(
        packageName: String,
        label: String,
        scheme: String = "nostrsigner",
        activityName: String = ".MainActivity"
    ) {
        val app = RuntimeEnvironment.getApplication() as Application
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                this.name = packageName + activityName
                this.applicationInfo = ApplicationInfo().apply {
                    this.packageName = packageName
                    this.nonLocalizedLabel = label
                }
            }
            nonLocalizedLabel = label
        }
        shadowPm.addResolveInfoForIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("$scheme:")), info)
    }

    @Test
    fun listsMultipleDistinctSignersSortedByLabelIncludingNip46() {
        val app = RuntimeEnvironment.getApplication() as Application
        registerSigner("org.example.nip55signer", "DeltaSigner", scheme = "nostrsigner")
        registerSigner("com.greenart7c3.nostrsigner", "Amber", scheme = "nostrsigner")
        registerSigner("com.greenart7c3.nostrsigner", "Amber", scheme = "nostrconnect")
        registerSigner("com.greenart7c3.nostrsigner", "Amber", scheme = "nostrsigner", activityName = ".SecondaryActivity")
        registerSigner("io.cambium.signer", "Cambium", scheme = "nostrsigner")
        registerSigner("com.vitorpamplona.amethyst", "BunkerApp", scheme = "nostrconnect")

        val signers = RemoteSignerBridge.listAvailableSigners(app)
        assertEquals(
            listOf(
                InstalledSignerApp("com.greenart7c3.nostrsigner", "Amber", ExternalSignerProtocol.NIP55),
                InstalledSignerApp("com.vitorpamplona.amethyst", "BunkerApp", ExternalSignerProtocol.NIP46),
                InstalledSignerApp("io.cambium.signer", "Cambium", ExternalSignerProtocol.NIP55),
                InstalledSignerApp("org.example.nip55signer", "DeltaSigner", ExternalSignerProtocol.NIP55)
            ),
            signers
        )
    }

    @Test
    fun buildNostrConnectIntentTargetsExplicitPackage() {
        val uri = "nostrconnect://${"a".repeat(64)}?relay=wss%3A%2F%2Frelay.nsec.app&secret=abc"
        val intent = RemoteSignerBridge.buildNostrConnectIntent(uri, packageName = "com.vitorpamplona.amethyst")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.dataString)
        assertEquals("com.vitorpamplona.amethyst", intent.`package`)
    }

    @Test
    fun buildGetPublicKeyIntentTargetsExplicitPackageWhenProvided() {
        val targeted = RemoteSignerBridge.buildGetPublicKeyIntent(packageName = "org.example.nip55signer")
        assertEquals("org.example.nip55signer", targeted.`package`)
        assertEquals("get_public_key", targeted.getStringExtra("type"))

        val generic = RemoteSignerBridge.buildGetPublicKeyIntent()
        assertNull(generic.`package`)
        assertEquals(0, targeted.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
        assertEquals(0, targeted.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP)
        assertEquals(0, generic.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
        assertEquals(0, generic.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    @Test
    fun extractLoginResultPrefersResultThenSignatureFallback() {
        val fromResult = Intent().putExtra("result", " npub1abc ").putExtra("signature", "sigfallback")
        assertEquals("npub1abc", RemoteSignerBridge.extractLoginResult(fromResult))

        val fromSig = Intent().putExtra("result", "   ").putExtra("signature", " ${"f".repeat(64)} ")
        assertEquals("f".repeat(64), RemoteSignerBridge.extractLoginResult(fromSig))

        val empty = Intent().putExtra("result", "").putExtra("signature", " ")
        assertNull(RemoteSignerBridge.extractLoginResult(empty))
        assertNull(RemoteSignerBridge.extractLoginResult(null))
    }

    @Test
    fun isValidOptionalLoginEventAcceptsNonEventExtrasAndValidatesSignedEvents() {
        val kp = Keys.generate()
        val pubHex = kp.pubkey.toHex()

        // Amber / NIP-55 get_public_key may omit event or pass non-event strings/metadata
        assertTrue(RemoteSignerBridge.isValidOptionalLoginEvent(null, pubHex))
        assertTrue(RemoteSignerBridge.isValidOptionalLoginEvent("", pubHex))
        assertTrue(RemoteSignerBridge.isValidOptionalLoginEvent("null", pubHex))
        assertTrue(RemoteSignerBridge.isValidOptionalLoginEvent("npub1anything", pubHex))
        assertTrue(RemoteSignerBridge.isValidOptionalLoginEvent("""[{"type":"sign_event"}]""", pubHex))

        // Genuinely signed event matching pubkeyHex passes
        val valid = NostrEvent.create(kp.privkey, kp.pubkey, kind = 22242, content = "login", tags = emptyList())
        assertTrue(RemoteSignerBridge.isValidOptionalLoginEvent(valid.toJson(), pubHex))

        // Tampered signature or mismatched pubkey on a parseable NostrEvent fails
        val tampered = valid.copy(sig = valid.sig.reversed())
        assertFalse(RemoteSignerBridge.isValidOptionalLoginEvent(tampered.toJson(), pubHex))
        val otherPub = Keys.generate().pubkey.toHex()
        assertFalse(RemoteSignerBridge.isValidOptionalLoginEvent(valid.toJson(), otherPub))
    }

    @Test
    fun resolveSignedPackagePinsSelectedAndRejectsUnregisteredReturned() {
        val app = RuntimeEnvironment.getApplication() as Application
        registerSigner("com.greenart7c3.nostrsigner", "Amber")
        registerSigner("org.example.nip55signer", "DeltaSigner")

        // Selected signer cannot be overridden by an unexpected returned package extra
        assertEquals(
            "org.example.nip55signer",
            RemoteSignerBridge.resolveSignedPackage("io.cambium.signer", "org.example.nip55signer", app)
        )
        // When no package was pre-selected, registered returned signer is accepted
        assertEquals(
            "org.example.nip55signer",
            RemoteSignerBridge.resolveSignedPackage("org.example.nip55signer", null, app)
        )
        // When no package was pre-selected, unregistered returned signer is rejected -> default
        assertEquals(
            "com.greenart7c3.nostrsigner",
            RemoteSignerBridge.resolveSignedPackage("io.malicious.spoof", null, app)
        )
        // Missing/blank extra falls back to the exact signer the user selected
        assertEquals(
            "org.example.nip55signer",
            RemoteSignerBridge.resolveSignedPackage("", "org.example.nip55signer", app)
        )
        assertEquals(
            "org.example.nip55signer",
            RemoteSignerBridge.resolveSignedPackage(null, "org.example.nip55signer", app)
        )
        // If neither returned nor selected, falls back to system default
        assertEquals(
            "com.greenart7c3.nostrsigner",
            RemoteSignerBridge.resolveSignedPackage(null, null, app)
        )
    }
}
