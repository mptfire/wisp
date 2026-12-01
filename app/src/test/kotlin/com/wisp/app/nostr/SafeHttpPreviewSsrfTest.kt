package com.wisp.app.nostr

import android.app.Application
import com.wisp.app.repo.InterfacePreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SafeHttpPreviewSsrfTest {

    @Test
    fun validatePreviewUrlBlocksIpLiteralsPrivateHostsAndNonStandardPorts() {
        assertNotNull(SafeHttp.validatePreviewUrl("https://www.youtube.com/watch?v=20t-IZZztOk", torActive = false))
        assertNotNull(SafeHttp.validatePreviewUrl("http://example.com/article", torActive = true))

        // Raw IPs & private/local hosts must be rejected regardless of Tor state
        for (tor in listOf(false, true)) {
            assertNull(SafeHttp.validatePreviewUrl("http://127.0.0.1/admin", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://10.0.0.1/", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://192.168.1.1/", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://172.16.0.1/", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("http://169.254.169.254/latest/meta-data", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://100.64.0.1/", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("http://[::1]/", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("http://[::ffff:127.0.0.1]/", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://localhost/foo", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://printer.local/foo", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://example.com:8443/foo", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("file:///etc/passwd", torActive = tor))
            assertNull(SafeHttp.validatePreviewUrl("https://user:pass@example.com/", torActive = tor))
        }
    }

    @Test
    fun isPublicUnicastRejectsIpv4MappedLoopbackAndPrivateBytes() {
        val v4MappedLoopback = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1)
        )
        val v4MappedRfc1918 = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 10, 0, 0, 5)
        )
        assertFalse(SafeHttp.isPublicUnicast(v4MappedLoopback))
        assertFalse(SafeHttp.isPublicUnicast(v4MappedRfc1918))
    }

    @Test
    fun ssrfGuardingDnsRejectsPrivateAndReboundIpsWhenTorOff() {
        val dns = SafeHttp.ssrfGuardingDns {
            listOf(InetAddress.getByAddress("rebind.example", byteArrayOf(127, 0, 0, 1)))
        }
        assertThrows(UnknownHostException::class.java) {
            dns.lookup("rebind.example")
        }

        val cgnatDns = SafeHttp.ssrfGuardingDns {
            listOf(InetAddress.getByAddress("rebind.example", byteArrayOf(100, 64, 0, 1)))
        }
        assertThrows(UnknownHostException::class.java) {
            cgnatDns.lookup("rebind.example")
        }
    }

    @Test
    fun executeGuardedPreviewGetSkipsLocalDnsUnderTorAndBlocksRedirectsToLoopback() {
        var dnsInvoked = false
        var calls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "http://127.0.0.1/secret")
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val resp = SafeHttp.executeGuardedPreviewGet(
            baseClient = client,
            rawUrl = "https://example.com/start",
            torActive = true,
            dnsDelegate = {
                dnsInvoked = true
                emptyList()
            }
        )
        assertNull(resp)
        assertEquals(1, calls)
        assertFalse("Local DNS must NEVER run when Tor is active", dnsInvoked)
    }

    @Test
    fun executeGuardedHeadSkipsLocalDnsUnderTorAndBlocksRedirectsToLoopback() {
        var dnsInvoked = false
        var calls = 0
        var lastMethod: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls++
                lastMethod = chain.request().method
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "http://127.0.0.1/secret")
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val resp = SafeHttp.executeGuardedHead(
            url = "https://example.com/media",
            baseClient = client,
            torActive = true,
            dnsDelegate = {
                dnsInvoked = true
                emptyList()
            }
        )
        assertNull(resp)
        assertEquals(1, calls)
        assertEquals("HEAD", lastMethod)
        assertFalse("Local DNS must NEVER run when Tor is active", dnsInvoked)
    }

    @Test
    fun linkPreviewsDefaultOffInBothFeedAndDms() {
        val app = RuntimeEnvironment.getApplication() as Application
        val prefs = InterfacePreferences(app)
        assertFalse(prefs.isLinkPreviewsEnabled())
        assertFalse(prefs.isDmLinkPreviewsEnabled())
        assertTrue(true)
    }
}
