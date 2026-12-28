package com.wisp.app

import android.app.Application
import android.webkit.WebSettings
import android.webkit.WebView
import com.wisp.app.ml.DeterministicSpamFilter
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.Nip57
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayConfig
import com.wisp.app.repo.KIND_NAPPLET_NAMED_MANIFEST
import com.wisp.app.repo.KIND_NAPP_MULTI_FILE_MANIFEST
import com.wisp.app.repo.NappletLoader
import com.wisp.app.repo.ZapSender
import com.wisp.app.ui.component.MediaSettings
import com.wisp.app.ui.screen.NAPPLET_CSP_HEADER
import com.wisp.app.ui.screen.buildOfflineNappletDocumentHtml
import com.wisp.app.ui.screen.configureNappletWebView
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1317PhaseAHardeningTest {

    // ── BOLT-11 helper for provider-chosen description hash tests ────────────

    private val charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    private fun polymod(values: List<Int>): Int {
        var chk = 1
        for (v in values) {
            val b = chk shr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) {
                if ((b shr i) and 1 == 1) chk = chk xor gen[i]
            }
        }
        return chk
    }

    private fun bytesTo5(bytes: ByteArray): IntArray {
        val out = mutableListOf<Int>()
        var acc = 0
        var bits = 0
        for (b in bytes) {
            acc = (acc shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out.add((acc shr bits) and 31)
            }
        }
        if (bits > 0) out.add((acc shl (5 - bits)) and 31)
        return out.toIntArray()
    }

    private fun buildInvoice(
        sats: Long,
        paymentHash: ByteArray = ByteArray(32) { (it + 1).toByte() },
        descriptionHash: ByteArray? = null,
        timestamp: Long = System.currentTimeMillis() / 1000
    ): String {
        val data = mutableListOf<Int>()
        for (i in 6 downTo 0) data.add(((timestamp shr (5 * i)) and 31L).toInt())
        val p5 = bytesTo5(paymentHash)
        data.add(1)
        data.add((p5.size shr 5) and 31)
        data.add(p5.size and 31)
        data.addAll(p5.toList())
        if (descriptionHash != null) {
            val h5 = bytesTo5(descriptionHash)
            data.add(23)
            data.add((h5.size shr 5) and 31)
            data.add(h5.size and 31)
            data.addAll(h5.toList())
        }
        repeat(104) { data.add(0) }
        val hrp = "lnbc${sats * 10}n"
        val values = hrp.map { it.code shr 5 } + listOf(0) + hrp.map { it.code and 31 } +
            data + listOf(0, 0, 0, 0, 0, 0)
        val mod = polymod(values) xor 1
        val checksum = IntArray(6) { (mod ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (data + checksum.toList()).map { charset[it] }.joinToString("")
    }

    @Test
    fun `Nip57 accepts provider-chosen description hash when requireDescriptionHash is false and enforces when true`() {
        val providerFixedHash = ByteArray(32) { 0x5A.toByte() }
        val inv = buildInvoice(sats = 21L, descriptionHash = providerFixedHash)
        val zapJson = """{"kind":9734,"content":"zap"}"""

        // Hosted lightning-address gateways returning a fixed provider tag-23 h pass when requireDescriptionHash = false
        assertTrue(
            Nip57.isInvoiceAcceptable(
                bolt11 = inv,
                amountMsats = 21_000L,
                sentZapRequestJson = zapJson,
                requireDescriptionHash = false
            )
        )
        // Strict mode still rejects mismatched tag-23 description hash
        assertFalse(
            Nip57.isInvoiceAcceptable(
                bolt11 = inv,
                amountMsats = 21_000L,
                sentZapRequestJson = zapJson,
                requireDescriptionHash = true
            )
        )
        // Amount mismatch is always rejected regardless of requireDescriptionHash
        assertFalse(
            Nip57.isInvoiceAcceptable(
                bolt11 = inv,
                amountMsats = 22_000L,
                sentZapRequestJson = zapJson,
                requireDescriptionHash = false
            )
        )
    }

    @Test
    fun `DeterministicSpamFilter catches generic crypto-drop phrases without flagging normal notes`() {
        val scam1 = NostrEvent(
            id = "a".repeat(64),
            pubkey = "b".repeat(64),
            created_at = 1_750_000_000L,
            kind = 1,
            tags = emptyList(),
            content = "Check wallet snapshot now — claim up to 2.5 ETH on promo.scam-example.invalid",
            sig = "0".repeat(128)
        )
        val scam2 = scam1.copy(
            id = "c".repeat(64),
            content = "You are eligible for the ETH drop today!"
        )
        val clean = scam1.copy(
            id = "d".repeat(64),
            content = "Just had great espresso and pushed a Nostr update."
        )

        assertTrue(DeterministicSpamFilter.evaluate(scam1).isSpam)
        assertTrue(DeterministicSpamFilter.evaluate(scam2).isSpam)
        assertFalse(DeterministicSpamFilter.evaluate(clean).isSpam)
    }

    @Test
    fun `Nip53 detects NSFW live activities and removes dead nos_lol relay`() {
        assertFalse(RelayConfig.DEFAULT_INDEXER_RELAYS.any { it.contains("nos.lol") })
        assertFalse(Nip53.LIVE_DISCOVERY_RELAYS.any { it.contains("nos.lol") })
        assertTrue(Nip53.LIVE_DISCOVERY_RELAYS.contains("wss://relay.ditto.pub"))

        val base = NostrEvent(
            id = "1".repeat(64),
            pubkey = "2".repeat(64),
            created_at = 1_750_000_000L,
            kind = Nip53.KIND_LIVE_ACTIVITY,
            tags = listOf(
                listOf("d", "stream-1"),
                listOf("title", "Late night coding"),
                listOf("status", "live"),
                listOf("streaming", "https://stream.example.com/live.m3u8")
            ),
            content = "",
            sig = "0".repeat(128)
        )
        assertFalse(Nip53.parseLiveActivity(base)!!.isNsfw)

        val cwStream = base.copy(tags = base.tags + listOf(listOf("content-warning", "nsfw")))
        assertTrue(Nip53.parseLiveActivity(cwStream)!!.isNsfw)

        val tagStream = base.copy(tags = base.tags + listOf(listOf("t", "18+")))
        assertTrue(Nip53.parseLiveActivity(tagStream)!!.isNsfw)

        val emojiStream = base.copy(
            tags = listOf(
                listOf("d", "stream-2"),
                listOf("title", "After hours 🔞"),
                listOf("status", "live")
            )
        )
        assertTrue(Nip53.parseLiveActivity(emojiStream)!!.isNsfw)
    }

    @Test
    fun `NappletLoader enforces author, dTag, signature, and author-scoped manifest cache filenames`() {
        val kpA = Keys.generate()
        val kpB = Keys.generate()
        val pubA = kpA.pubkey.toHex()
        val pubB = kpB.pubkey.toHex()

        val valid = NostrEvent.create(
            privkey = kpA.privkey,
            pubkey = kpA.pubkey,
            kind = KIND_NAPPLET_NAMED_MANIFEST,
            content = "",
            tags = listOf(
                listOf("d", "minefield"),
                listOf("x", "a".repeat(64)),
                listOf("server", "https://firewisp.blossom.rtard.de")
            )
        )
        assertTrue(NappletLoader.isValidManifestEvent(valid, pubA, "minefield"))
        // Wrong author rejected
        assertFalse(NappletLoader.isValidManifestEvent(valid, pubB, "minefield"))
        // Wrong dTag rejected
        assertFalse(NappletLoader.isValidManifestEvent(valid, pubA, "other-game"))
        // Tampered signature rejected
        val tampered = valid.copy(sig = valid.sig.reversed())
        assertFalse(NappletLoader.isValidManifestEvent(tampered, pubA, "minefield"))

        // Author-scoped cache file names prevent cross-author collision for identical dTag
        val fileA = NappletLoader.manifestCacheFileName(pubA, "minefield")
        val fileB = NappletLoader.manifestCacheFileName(pubB, "minefield")
        assertNotEquals(fileA, fileB)
    }

    @Test
    fun `NappletLoader parses kind 35130 multi-file NAPP manifests and rejects path traversal`() {
        val indexSha = "a".repeat(64)
        val jsSha = "b".repeat(64)
        val ev = NostrEvent(
            id = "1".repeat(64),
            pubkey = "2".repeat(64),
            created_at = 1_798_000_000L,
            kind = KIND_NAPP_MULTI_FILE_MANIFEST,
            tags = listOf(
                listOf("d", "operation-citadel-napp"),
                listOf("title", "Operation Citadel"),
                listOf("server", "https://blossom.mypathtofire.de"),
                listOf("path", "index.html", indexSha),
                listOf("path", "assets/app.js", jsSha),
                listOf("path", "../escape.js", "c".repeat(64))
            ),
            content = "",
            sig = "0".repeat(128)
        )
        val parsed = NappletLoader.parseManifest(ev)
        assertNotNull(parsed)
        assertEquals(KIND_NAPP_MULTI_FILE_MANIFEST, parsed!!.kind)
        assertEquals(indexSha, parsed.sha256Hex)
        assertEquals(2, parsed.assets.size)
        assertEquals("text/javascript", parsed.assets["assets/app.js"]?.mimeType)
        assertFalse(parsed.assets.containsKey("../escape.js"))

        // Embedded meta CSP stripped cleanly so Fire Wisp sandbox CSP + head shim always govern
        val wrapped = buildOfflineNappletDocumentHtml(
            nappletHtml = """<html><head><meta http-equiv="Content-Security-Policy" content="script-src 'self'"><script src="assets/app.js"></script></head><body></body></html>""",
            pubkeyHex = "abcd"
        )
        assertFalse(wrapped.contains("""content="script-src 'self'""""))
        assertTrue(wrapped.contains("script-src 'self' 'unsafe-inline'"))
        assertTrue(wrapped.contains("Object.defineProperty(window, 'localStorage'"))
        assertTrue(wrapped.contains("Object.defineProperty(window, 'nostr'"))
    }

    @Test
    fun `NappletPlayerScreen CSP and WebView settings enforce form-action, worker-src, no popups, and no cache`() {
        assertTrue(NAPPLET_CSP_HEADER.contains("form-action 'none'"))
        assertTrue(NAPPLET_CSP_HEADER.contains("worker-src 'none'"))

        val app = RuntimeEnvironment.getApplication()
        val wv = WebView(app)
        configureNappletWebView(wv)
        assertFalse(wv.settings.javaScriptCanOpenWindowsAutomatically)
        assertEquals(WebSettings.LOAD_NO_CACHE, wv.settings.cacheMode)
        assertFalse(wv.settings.domStorageEnabled)
        assertFalse(wv.settings.allowFileAccess)
        assertFalse(wv.settings.allowContentAccess)
    }

    @Test
    fun `MediaSettings effectiveFor enforces Data Saver metered overrides and PiP autoplay lock`() {
        val base = MediaSettings(
            autoLoadMedia = true,
            videoAutoPlay = true,
            linkPreviewsEnabled = true,
            dmLinkPreviewsEnabled = true
        )
        val dataSaverOn = base.effectiveFor(mobileDataSaving = true, pipActive = false)
        assertFalse(dataSaverOn.autoLoadMedia)
        assertFalse(dataSaverOn.videoAutoPlay)
        assertFalse(dataSaverOn.linkPreviewsEnabled)
        assertFalse(dataSaverOn.dmLinkPreviewsEnabled)
        assertTrue(dataSaverOn.mobileDataSaving)

        val pipOnly = base.effectiveFor(mobileDataSaving = false, pipActive = true)
        assertTrue(pipOnly.autoLoadMedia)
        assertFalse(pipOnly.videoAutoPlay)
        assertTrue(pipOnly.linkPreviewsEnabled)
        assertFalse(pipOnly.mobileDataSaving)
    }

    @Test
    fun `ZapSender emits Fire Wisp client tag for public zaps and strips it for anonymous or private zaps`() = runBlocking {
        val publicTags = ZapSender.buildZapExtraTags(
            extraTags = emptyList(),
            isAnonymous = false,
            isPrivate = false,
            clientTagEnabled = true,
            blockHeightTagEnabled = false
        )
        assertTrue(publicTags.contains(listOf("client", "Fire Wisp")))

        val anonTags = ZapSender.buildZapExtraTags(
            extraTags = emptyList(),
            isAnonymous = true,
            isPrivate = false,
            clientTagEnabled = true,
            blockHeightTagEnabled = false
        )
        assertTrue(anonTags.none { it.firstOrNull() == "client" })
    }

    @Test
    fun `HttpClientFactory clientGeneration increments on Tor Ready and Off transitions`() {
        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
        val gen0 = HttpClientFactory.clientGeneration.value
        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Pending)
        assertEquals(gen0, HttpClientFactory.clientGeneration.value)
        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Ready(9050))
        val gen1 = HttpClientFactory.clientGeneration.value
        assertEquals(gen0 + 1, gen1)
        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
        assertEquals(gen1 + 1, HttpClientFactory.clientGeneration.value)
        assertNotNull(HttpClientFactory.getImageClient())
    }
}
