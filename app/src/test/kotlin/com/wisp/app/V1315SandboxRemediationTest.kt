package com.wisp.app

import android.app.Application
import android.content.Context
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.toHex
import java.security.MessageDigest
import com.wisp.app.repo.BuiltinEmotes
import com.wisp.app.repo.KIND_NAPPLET_NAMED_MANIFEST
import com.wisp.app.repo.NappletLoader
import com.wisp.app.repo.NappletPromptPolicy
import com.wisp.app.repo.NappletProtocolDispatcher
import com.wisp.app.repo.NappletStorageStore
import com.wisp.app.ui.component.extractYoutubeVideoId
import com.wisp.app.ui.screen.buildOfflineNappletShellHtml
import com.wisp.app.ui.util.MediaUploadHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1315SandboxRemediationTest {

    // ── T5: BuiltinEmotes registry ────────────────────────────────────────────

    @Test
    fun `BuiltinEmotes exposes 7 verified live Pepes and 34 Fire Wisp emotes with https webp URLs`() {
        assertEquals(7, BuiltinEmotes.ANIMATED_PEPE_EMOTES.size)
        assertEquals(34, BuiltinEmotes.FIREWISP_EMOTES.size)
        BuiltinEmotes.ANIMATED_PEPE_EMOTES.forEach { e ->
            assertTrue(e.url.startsWith("https://firewisp.de/emotes/standard/"))
            assertTrue(e.url.endsWith(".webp"))
            assertEquals(e.shortcode.lowercase(), e.shortcode)
        }
        BuiltinEmotes.FIREWISP_EMOTES.forEach { e ->
            assertTrue(e.url.startsWith("https://firewisp.de/emotes/webp/"))
            assertTrue(e.url.endsWith(".webp"))
        }
        assertEquals(41, BuiltinEmotes.ALL_BUILTIN_MAP.size)
    }

    // ── T6: YouTube video ID & embed host allowlist ───────────────────────────

    @Test
    fun `extractYoutubeVideoId handles watch shorts embed live and youtu-be`() {
        assertEquals("dQw4w9WgXcQ", extractYoutubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s"))
        assertEquals("dQw4w9WgXcQ", extractYoutubeVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYoutubeVideoId("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYoutubeVideoId("https://youtube.com/live/dQw4w9WgXcQ"))
        assertNull(extractYoutubeVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    // ── T8 (F-122/F-184): CrashHandler secret redaction ───────────────────────

    @Test
    fun `CrashHandler redacts bunker nostrconnect mnemonic and 64-hex secrets`() {
        val sample = """
            bunker://abcdef0123456789?relay=wss://r.example&secret=topsecret123
            nostrconnect://pub123?secret=xyz
            mnemonic=abandon ability able about above absent absorb abstract absurd abuse access accident
            barehex 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
        """.trimIndent()
        val redacted = CrashHandler.redactSecrets(sample)
        assertFalse(redacted.contains("topsecret123"))
        assertFalse(redacted.contains("nostrconnect://pub123"))
        assertFalse(redacted.contains("abandon ability"))
        assertFalse(redacted.contains("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
        assertTrue(redacted.contains("bunker://[REDACTED]"))
        assertTrue(redacted.contains("mnemonic=[REDACTED]"))
        assertTrue(redacted.contains("[HEX64_REDACTED]"))
    }

    // ── T8 (F-161): Pure-Kotlin GIF metadata sanitizer ────────────────────────

    @Test
    fun `stripGifMetadata removes comment and XMP extensions while preserving NETSCAPE2-0 and frame`() {
        val gif = ByteArrayOutputStream().apply {
            // GIF89a + 1x1 logical screen descriptor (no GCT)
            write("GIF89a".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(1, 0, 1, 0, 0, 0, 0))
            // NETSCAPE2.0 looping extension (MUST KEEP)
            write(byteArrayOf(0x21, 0xFF.toByte(), 11))
            write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(3, 1, 0, 0, 0))
            // Comment extension with GPS/camera info (MUST STRIP)
            write(byteArrayOf(0x21, 0xFE.toByte(), 10))
            write("GPS:SECRET".toByteArray(Charsets.US_ASCII))
            write(0)
            // XMP DataXMP extension (MUST STRIP)
            write(byteArrayOf(0x21, 0xFF.toByte(), 11))
            write("XMP DataXMP".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(4, 'X'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), '!'.code.toByte(), 0))
            // Minimal 1x1 Image Descriptor + LZW stream
            write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0))
            write(byteArrayOf(2, 2, 0x44, 0x01, 0))
            // Trailer
            write(0x3B)
        }.toByteArray()

        val cleaned = MediaUploadHelper.stripGifMetadata(gif)
        val ascii = String(cleaned, Charsets.ISO_8859_1)
        assertTrue(ascii.startsWith("GIF89a"))
        assertTrue(ascii.contains("NETSCAPE2.0"))
        assertFalse(ascii.contains("GPS:SECRET"))
        assertFalse(ascii.contains("XMP DataXMP"))
        assertEquals(0x3B.toByte(), cleaned.last())
    }

    // ── T10: Native N1 NIP-5D Napplet manifest, SHA-256, sandbox & NAP bridge ─

    @Test
    fun `NappletLoader parses kind 35129 manifest and verifies SHA-256 fail-closed`() {
        val htmlBytes = "<!doctype html><html><body>ok</body></html>".toByteArray(Charsets.UTF_8)
        val expectedHash = MessageDigest.getInstance("SHA-256").digest(htmlBytes).toHex()
        val ev = NostrEvent(
            id = "a".repeat(64),
            pubkey = "b".repeat(64),
            created_at = 1_700_000_000L,
            kind = KIND_NAPPLET_NAMED_MANIFEST,
            tags = listOf(
                listOf("d", "firewisp-minefield"),
                listOf("x", expectedHash),
                listOf("title", "Minefield"),
                listOf("server", "https://firewisp.blossom.rtard.de"),
                listOf("server", "http://127.0.0.1/evil") // must be filtered out
            ),
            content = "Minefield game",
            sig = "c".repeat(128)
        )
        val manifest = NappletLoader.parseManifest(ev)
        assertNotNull(manifest)
        assertEquals("firewisp-minefield", manifest!!.dTag)
        assertEquals(expectedHash, manifest.sha256Hex)
        assertEquals(listOf("https://firewisp.blossom.rtard.de"), manifest.blossomServers)

        assertTrue(NappletLoader.verifyBundleBytes(htmlBytes, expectedHash))
        assertFalse(NappletLoader.verifyBundleBytes("tampered".toByteArray(), expectedHash))
        assertFalse(NappletLoader.verifyBundleBytes(htmlBytes, "not-a-valid-sha256"))
    }

    @Test
    fun `NappletProtocolDispatcher isolates per-account storage and enforces PromptPolicy`() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val storeA = NappletStorageStore.open(ctx, "aaaa111122223333", "firewisp-minefield")
        val storeB = NappletStorageStore.open(ctx, "bbbb111122223333", "firewisp-minefield")

        val dispatcherA = NappletProtocolDispatcher(
            storage = storeA,
            isDarkTheme = { true },
            pubkeyHexProvider = { "aaaa111122223333" },
            displayNameProvider = { "Alice" },
            relayUrlsProvider = { listOf("wss://relay.firewisp.de") },
            promptPolicy = NappletPromptPolicy.INLINE_SUPPRESSED
        )
        val dispatcherB = NappletProtocolDispatcher(
            storage = storeB,
            isDarkTheme = { false },
            pubkeyHexProvider = { "bbbb111122223333" },
            displayNameProvider = { "Bob" },
            relayUrlsProvider = { emptyList() },
            promptPolicy = NappletPromptPolicy.FULLSCREEN
        )

        // Hello + theme
        val initA = JSONObject(dispatcherA.handleEnvelope("""{"id":1,"type":"napplet.hello"}""")!!)
        assertEquals("shell.init", initA.getString("type"))
        assertEquals("dark", initA.getJSONObject("theme").getString("mode"))

        // Storage isolation between accounts
        dispatcherA.handleEnvelope("""{"id":2,"type":"storage.set","payload":{"key":"best","value":"42"}}""")
        val getA = JSONObject(dispatcherA.handleEnvelope("""{"id":3,"type":"storage.get","payload":{"key":"best"}}""")!!)
        val getB = JSONObject(dispatcherB.handleEnvelope("""{"id":4,"type":"storage.get","payload":{"key":"best"}}""")!!)
        assertEquals("42", getA.getString("value"))
        assertTrue(getB.isNull("value"))

        // Amethyst-style inline prompt suppression auto-rejects signing
        val inlineSign = JSONObject(
            dispatcherA.handleEnvelope("""{"id":5,"type":"keys.signEvent","payload":{"event":{"kind":1,"content":"hi"}}}""")!!
        )
        assertEquals("keys.signEvent.error", inlineSign.getString("type"))
        assertTrue(inlineSign.getString("error").contains("full screen", ignoreCase = true))

        // Fullscreen mode invokes explicit confirmation callback instead of auto-signing
        var promptCaptured = false
        val fullDispatcher = NappletProtocolDispatcher(
            storage = storeA,
            isDarkTheme = { true },
            pubkeyHexProvider = { "aaaa111122223333" },
            displayNameProvider = { "Alice" },
            relayUrlsProvider = { emptyList() },
            promptPolicy = NappletPromptPolicy.FULLSCREEN,
            onSignEventRequested = { _, _ -> promptCaptured = true }
        )
        val pendingReply = fullDispatcher.handleEnvelope(
            """{"id":6,"type":"keys.signEvent","payload":{"event":{"kind":30000,"content":"score"}}}"""
        )
        assertNull(pendingReply)
        assertTrue(promptCaptured)

        // Clear account A storage leaves B intact
        NappletStorageStore.clearForAccount(ctx, "aaaa111122223333")
        assertNull(storeA.get("best"))
    }

    @Test
    fun `buildOfflineNappletShellHtml enforces opaque iframe sandbox and injects window-napplet shim`() {
        val shell = buildOfflineNappletShellHtml(
            nappletHtml = "<!doctype html><html><head></head><body>Hi</body></html>",
            isDarkTheme = true,
            initialStorageJson = """{"best":"99"}"""
        )
        assertTrue(shell.contains("""sandbox="allow-scripts""""))
        assertFalse(shell.contains("allow-same-origin"))
        assertFalse(shell.contains("allow-popups"))
        // Verify injected bundle payload contains window.napplet shim + connect-src none CSP
        val b64 = Regex("""decodeUtf8\('([^']+)'\)""").find(shell)?.groupValues?.get(1)
        assertNotNull(b64)
        val innerHtml = String(android.util.Base64.decode(b64!!, android.util.Base64.DEFAULT), Charsets.UTF_8)
        assertTrue(innerHtml.contains("connect-src 'none'"))
        assertTrue(innerHtml.contains("Object.defineProperty(window,'napplet'"))
        assertTrue(innerHtml.contains("rootStorage.instance"))
        assertTrue(innerHtml.contains("registerAction"))
    }
}
