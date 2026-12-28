package com.wisp.app.nostr

import com.wisp.app.relay.HttpClientFactory
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Shared SSRF, redirect, and bounded-body guards for outbound HTTP requests
 * driven by untrusted Nostr metadata (LNURL / lud16 / callbacks, NIP-05,
 * NIP-11, DM encrypted media, media downloads).
 */
object SafeHttp {
    const val DEFAULT_MAX_JSON_BYTES = 262_144
    const val MAX_REDIRECTS = 5

    private val IPV4_LITERAL = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val DOMAIN_LABEL = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$""")

    /**
     * True iff [domain] is a valid public hostname resolving exclusively to
     * public unicast IP addresses (rejects localhost, *.localhost, *.local,
     * *.internal, loopback, RFC 1918, link-local / cloud metadata, CGNAT
     * 100.64.0.0/10, multicast, unspecified, and non-global / ULA IPv6).
     *
     * When Tor is active, skips local clearnet DNS resolution (which would leak
     * the queried hostname to the ISP and fail for .onion) and instead enforces
     * structural domain / IP-literal checks while letting SOCKS5 resolve over Tor.
     */
    fun isAllowedPublicHost(domain: String): Boolean {
        val host = domain.trim().lowercase().removeSuffix(".")
        if (host.isEmpty() || host.length > 253) return false
        if (host.any { it.isWhitespace() || it in setOf('@', '/', '\\', '?', '#') }) return false
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal")
        ) return false

        if (HttpClientFactory.isTorActive()) {
            // IPv6 bracketed or colon-containing IP literal: parse without DNS.
            val unbracketed = host.removePrefix("[").removeSuffix("]")
            if (':' in unbracketed || IPV4_LITERAL.matches(unbracketed)) {
                return try {
                    isPublicUnicast(InetAddress.getByName(unbracketed))
                } catch (_: Exception) {
                    false
                }
            }
            // Reject numeric-only shorthand IPs (e.g. 2130706433 or 0x7f000001).
            val labels = host.split('.')
            if (labels.size < 2) return false
            if (labels.all { it.all { ch -> ch.isDigit() } || it.startsWith("0x") }) return false
            return labels.all { DOMAIN_LABEL.matches(it) }
        }

        val addresses = try {
            InetAddress.getAllByName(host).toList()
        } catch (_: Exception) {
            return false
        }
        if (addresses.isEmpty()) return false
        return addresses.all { isPublicUnicast(it) }
    }

    internal fun isPublicUnicast(addr: InetAddress): Boolean {
        val a = addr.address
        return when (a.size) {
            4 -> {
                val b0 = a[0].toInt() and 0xFF
                val b1 = a[1].toInt() and 0xFF
                !(b0 == 0 ||
                    b0 == 10 ||
                    b0 == 127 ||
                    (b0 == 100 && b1 in 64..127) || // CGNAT RFC 6598
                    (b0 == 169 && b1 == 254) ||     // link-local / metadata
                    (b0 == 172 && b1 in 16..31) ||  // RFC 1918
                    (b0 == 192 && b1 == 168) ||     // RFC 1918
                    b0 >= 224)                      // multicast + reserved
            }
            16 -> {
                val isV4Mapped = (0..9).all { a[it].toInt() == 0 } &&
                    (a[10].toInt() and 0xFF) == 0xFF &&
                    (a[11].toInt() and 0xFF) == 0xFF
                if (isV4Mapped) {
                    return isPublicUnicast(InetAddress.getByAddress(a.copyOfRange(12, 16)))
                }
                val b0 = a[0].toInt() and 0xFF
                val isGlobalUnicast = (b0 and 0xE0) == 0x20
                val isUla = (b0 and 0xFE) == 0xFC
                isGlobalUnicast && !isUla
            }
            else -> false
        }
    }

    /**
     * Parse [raw] as an HTTPS URL with no embedded credentials whose host
     * passes [isAllowedPublicHost]. Returns the normalized URL string or null.
     */
    fun validateHttpsUrl(raw: String): String? {
        val parsed = raw.trim().toHttpUrlOrNull() ?: return null
        if (!parsed.scheme.equals("https", ignoreCase = true)) return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        if (!isAllowedPublicHost(parsed.host)) return null
        return parsed.toString()
    }

    /**
     * Validates untrusted preview / oEmbed URLs (`http` or `https` on standard ports only).
     * Always rejects raw IP literals, numeric IP shorthands, `localhost`, `.local`, `.internal`,
     * embedded credentials, and non-standard ports. Never invokes local DNS resolution so Tor
     * traffic cannot leak clearnet DNS queries.
     */
    fun validatePreviewUrl(raw: String, torActive: Boolean = HttpClientFactory.isTorActive()): String? {
        val parsed = raw.trim().toHttpUrlOrNull() ?: return null
        val scheme = parsed.scheme.lowercase()
        val expectedPort = when (scheme) {
            "https" -> 443
            "http" -> 80
            else -> return null
        }
        if (parsed.port != expectedPort) return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null

        val host = parsed.host.trim().lowercase().removeSuffix(".")
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { it.isWhitespace() || it in setOf('@', '/', '\\', '?', '#') }) return null
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal")
        ) return null

        val unbracketed = host.removePrefix("[").removeSuffix("]")
        // Reject raw IPv4, IPv6, and IPv4-mapped literals (plus numeric shorthand below).
        if (':' in unbracketed || IPV4_LITERAL.matches(unbracketed)) return null
        val labels = host.split('.')
        if (labels.size < 2) return null
        if (labels.all { it.all { ch -> ch.isDigit() } || it.startsWith("0x") }) return null
        if (!labels.all { DOMAIN_LABEL.matches(it) }) return null
        // Preserve unused param clarity for callers distinguishing Tor vs clearnet validation.
        if (torActive && host.endsWith(".onion")) return parsed.toString()
        return parsed.toString()
    }

    /**
     * OkHttp [Dns] implementation that blocks DNS rebinding and resolution into
     * loopback, RFC 1918, link-local, CGNAT, multicast, or IPv4-mapped private ranges.
     * ONLY attach when Tor is OFF; when Tor is ON, SOCKS5h resolves remotely.
     */
    internal fun ssrfGuardingDns(
        delegate: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    ): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = try {
                delegate(hostname)
            } catch (e: UnknownHostException) {
                throw e
            } catch (e: Exception) {
                throw UnknownHostException("DNS lookup failed for $hostname").apply { initCause(e) }
            }
            if (addresses.isEmpty() || addresses.any { !isPublicUnicast(it) }) {
                throw UnknownHostException("Blocked non-public IP resolution for $hostname")
            }
            return addresses
        }
    }

    /**
     * Executes a Tor-aware SSRF-hardened GET for link previews and oEmbed metadata:
     * - Tor OFF: attaches post-DNS [ssrfGuardingDns] + manual per-hop redirect validation.
     * - Tor ON: NEVER resolves DNS locally (no clearnet DNS leak); validates URL syntax
     *   and re-validates every 3xx `Location` hop while letting SOCKS5h resolve inside Tor.
     *
     * Caller owns and must close the returned [Response].
     */
    fun executeGuardedPreviewGet(
        baseClient: OkHttpClient,
        rawUrl: String,
        headers: Map<String, String> = emptyMap(),
        maxRedirects: Int = MAX_REDIRECTS,
        torActive: Boolean = HttpClientFactory.isTorActive(),
        dnsDelegate: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    ): Response? = executeGuardedPreviewRequest(
        method = "GET",
        baseClient = baseClient,
        rawUrl = rawUrl,
        headers = headers,
        maxRedirects = maxRedirects,
        torActive = torActive,
        dnsDelegate = dnsDelegate
    )

    /**
     * Executes a Tor-aware SSRF-hardened HEAD probe (used for resolving unknown media types).
     *
     * Caller owns and must close the returned [Response].
     */
    fun executeGuardedHead(
        url: String,
        baseClient: OkHttpClient,
        torActive: Boolean = HttpClientFactory.isTorActive(),
        maxRedirects: Int = MAX_REDIRECTS,
        dnsDelegate: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    ): Response? = executeGuardedPreviewRequest(
        method = "HEAD",
        baseClient = baseClient,
        rawUrl = url,
        headers = emptyMap(),
        maxRedirects = maxRedirects,
        torActive = torActive,
        dnsDelegate = dnsDelegate
    )

    private fun executeGuardedPreviewRequest(
        method: String,
        baseClient: OkHttpClient,
        rawUrl: String,
        headers: Map<String, String>,
        maxRedirects: Int,
        torActive: Boolean,
        dnsDelegate: (String) -> List<InetAddress>
    ): Response? {
        var currentUrl = validatePreviewUrl(rawUrl, torActive) ?: return null
        val builder = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
        if (!torActive) {
            builder.dns(ssrfGuardingDns(dnsDelegate))
        }
        val client = builder.build()

        for (hop in 0..maxRedirects) {
            val reqBuilder = Request.Builder().url(currentUrl)
            if (method == "HEAD") {
                reqBuilder.head()
            }
            for ((k, v) in headers) reqBuilder.header(k, v)
            val resp = client.newCall(reqBuilder.build()).execute()
            if (resp.code in listOf(301, 302, 303, 307, 308)) {
                val loc = resp.header("Location")
                resp.close()
                if (loc.isNullOrBlank() || hop == maxRedirects) return null
                val resolved = currentUrl.toHttpUrlOrNull()?.resolve(loc)?.toString() ?: return null
                currentUrl = validatePreviewUrl(resolved, torActive) ?: return null
                continue
            }
            return resp
        }
        return null
    }

    /**
     * Execute a GET against [rawUrl] with per-hop HTTPS + public-host
     * validation on redirects so a public server cannot redirect onto
     * loopback, RFC 1918, link-local, or cleartext HTTP.
     *
     * Caller owns and must close the returned [Response].
     */
    fun executeGuardedGet(
        baseClient: OkHttpClient,
        rawUrl: String,
        headers: Map<String, String> = emptyMap(),
        maxRedirects: Int = MAX_REDIRECTS
    ): Response? {
        var currentUrl = validateHttpsUrl(rawUrl) ?: return null
        val builder = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
        if (!com.wisp.app.relay.HttpClientFactory.isTorActive()) {
            builder.dns(ssrfGuardingDns())
        }
        val noRedirect = builder.build()

        for (hop in 0..maxRedirects) {
            val reqBuilder = Request.Builder().url(currentUrl)
            for ((k, v) in headers) reqBuilder.header(k, v)
            val resp = noRedirect.newCall(reqBuilder.build()).execute()
            if (resp.code in listOf(301, 302, 303, 307, 308)) {
                val loc = resp.header("Location")
                resp.close()
                if (loc.isNullOrBlank() || hop == maxRedirects) return null
                val resolved = currentUrl.toHttpUrlOrNull()?.resolve(loc)?.toString() ?: return null
                currentUrl = validateHttpsUrl(resolved) ?: return null
                continue
            }
            return resp
        }
        return null
    }

    /**
     * Stream at most [maxBytes] from [body], tolerating chunked / HTTP/2
     * responses where `contentLength() == -1L` while still refusing both
     * declared-oversized and streaming-oversized payloads without OOM.
     */
    fun readBytesCapped(body: ResponseBody?, maxBytes: Int): ByteArray? {
        if (body == null || maxBytes <= 0) return null
        val declared = body.contentLength()
        if (declared > maxBytes.toLong()) return null
        val out = ByteArrayOutputStream(if (declared > 0) declared.toInt().coerceAtMost(65_536) else 4096)
        val buf = ByteArray(8192)
        var total = 0
        body.byteStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    /**
     * Structural check for untrusted streaming media URLs (initial URL, redirect hops,
     * and HLS playlist/segment/key subrequests). Permits standard & custom public ports,
     * blocks `localhost`/`.local`/`.internal`, embedded credentials, numeric IP
     * shorthands, and non-public IP literals without triggering clearnet DNS resolution.
     */
    fun validateMediaUrl(raw: String, torActive: Boolean = HttpClientFactory.isTorActive()): String? {
        val parsed = raw.trim().toHttpUrlOrNull() ?: return null
        val scheme = parsed.scheme.lowercase()
        if (scheme != "https" && scheme != "http") return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null

        val host = parsed.host.trim().lowercase().removeSuffix(".")
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { it.isWhitespace() || it in setOf('@', '/', '\\', '?', '#') }) return null
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal")
        ) return null

        val unbracketed = host.removePrefix("[").removeSuffix("]")
        if (':' in unbracketed || IPV4_LITERAL.matches(unbracketed)) {
            val publicIp = try {
                isPublicUnicast(InetAddress.getByName(unbracketed))
            } catch (_: Exception) {
                false
            }
            return if (publicIp) parsed.toString() else null
        }

        val labels = host.split('.')
        if (labels.size < 2) return null
        if (labels.all { it.all { ch -> ch.isDigit() } || it.startsWith("0x") }) return null
        if (!labels.all { DOMAIN_LABEL.matches(it) }) return null
        if (host.endsWith(".onion") && !torActive) return null
        return parsed.toString()
    }

    /**
     * Wraps [baseClient] so every media request, redirect hop, and HLS subrequest
     * enforces [validateMediaUrl] (and [ssrfGuardingDns] when Tor is OFF). When Tor
     * is active, keeps remote SOCKS5h DNS resolution so clearnet DNS never leaks.
     */
    fun createGuardedMediaClient(
        baseClient: OkHttpClient,
        torActive: Boolean = HttpClientFactory.isTorActive(),
        maxRedirects: Int = MAX_REDIRECTS,
        dnsDelegate: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    ): OkHttpClient {
        val builder = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
        if (!torActive) {
            builder.dns(ssrfGuardingDns(dnsDelegate))
        }
        builder.addInterceptor { chain ->
            var currentReq = chain.request()
            var currentUrl = validateMediaUrl(currentReq.url.toString(), torActive)
                ?: throw IOException("Blocked non-public media URL: ${currentReq.url.host}")

            var resp = chain.proceed(currentReq)
            var hops = 0
            while (resp.code in listOf(301, 302, 303, 307, 308)) {
                val loc = resp.header("Location")
                val code = resp.code
                val prevHost = currentReq.url.host
                resp.close()
                if (loc.isNullOrBlank() || hops >= maxRedirects) {
                    throw IOException("Blocked or excessive media redirects")
                }
                val resolved = currentUrl.toHttpUrlOrNull()?.resolve(loc)?.toString()
                    ?: throw IOException("Invalid media redirect location")
                currentUrl = validateMediaUrl(resolved, torActive)
                    ?: throw IOException("Blocked media redirect destination")
                val nextUrl = currentUrl.toHttpUrlOrNull()
                    ?: throw IOException("Invalid resolved media URL")
                val nextBuilder = currentReq.newBuilder().url(nextUrl)
                if (!prevHost.equals(nextUrl.host, ignoreCase = true)) {
                    nextBuilder.removeHeader("Authorization")
                    nextBuilder.removeHeader("Cookie")
                }
                if (code == 303 && currentReq.method !in listOf("GET", "HEAD")) {
                    nextBuilder.method("GET", null)
                }
                currentReq = nextBuilder.build()
                hops++
                resp = chain.proceed(currentReq)
            }
            resp
        }
        return builder.build()
    }

    fun readUtf8Capped(body: ResponseBody?, maxBytes: Int): String? {
        val bytes = readBytesCapped(body, maxBytes) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }
}
