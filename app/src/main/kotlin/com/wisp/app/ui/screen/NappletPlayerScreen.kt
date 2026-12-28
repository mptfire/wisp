package com.wisp.app.ui.screen

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wisp.app.R
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.LoadedNapplet
import com.wisp.app.repo.NappletLoader
import com.wisp.app.repo.NappletPromptPolicy
import com.wisp.app.repo.NappletProtocolDispatcher
import com.wisp.app.repo.NappletStorageStore
import com.wisp.app.ui.theme.isLight
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.FileInputStream

internal const val NAPPLET_VIRTUAL_HOST_SUFFIX = ".napplet.localhost"
internal const val NAPPLET_CSP_HEADER =
    "default-src 'none'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; " +
        "img-src 'self' data: blob:; media-src 'self' data: blob:; font-src 'self' data:; connect-src 'none'; " +
        "frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'; worker-src 'none';"

/** Sensitive identity, messaging, relay, wallet, and auth kinds blocked from untrusted Napplets. */
internal val NAPPLET_BLOCKED_SIGN_KINDS = setOf(
    0, 3, 4, 5, 13, 14, 1059,
    10000, 10001, 10002, 10003, 10007, 10009, 10022, 10030, 10040, 10050, 10063,
    13194, 22242, 23194, 23195, 24242, 27235
)

internal class NappletJsBridge(
    private val onMessage: (String) -> Unit
) {
    @JavascriptInterface
    fun post(rawJson: String) {
        onMessage(rawJson)
    }
}

private data class PendingSignPrompt(
    val reqId: String?,
    val kind: Int,
    val content: String,
    val tags: List<List<String>>,
    val publishToOutbox: Boolean
)

/**
 * Virtual-origin NIP-5D in-app Napplet host:
 * - Serves the SHA-256-verified HTML bundle directly as the top-level document on an isolated
 *   per-bundle virtual origin `https://<sha256>.napplet.localhost/index.html` (no fragile nested
 *   `<iframe srcdoc>` whose `about:srcdoc` navigation gets blocked by Android WebView).
 * - Returns `null` in `shouldInterceptRequest` ONLY for inline `data:`, `blob:`, `about:` URIs,
 *   serves the verified bundle ONLY for the exact virtual host, and returns HTTP 403 for 100% of
 *   external hosts/URLs (zero clearnet leak, offline-first, Tor-safe).
 * - Captures `window.NappletHost` inside a synchronous `<head>` closure before module scripts run
 *   and immediately deletes `window.NappletHost` so game code only accesses the frozen `window.napplet`
 *   capability API (`storage`, `storage.instance`, `theme`, `keys`, `identity`, `outbox`, `shell`, `gamepad`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NappletPlayerScreen(
    game: NappletGame,
    relayPool: RelayPool,
    accountPubkeyHex: String?,
    accountDisplayName: String?,
    signer: NostrSigner?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDarkTheme = !MaterialTheme.colorScheme.isLight
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf<LoadedNapplet?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var consoleError by remember { mutableStateOf<String?>(null) }
    var pendingSignPrompt by remember { mutableStateOf<PendingSignPrompt?>(null) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    LaunchedEffect(game.naddr, reloadNonce) {
        loading = true
        errorMessage = null
        consoleError = null
        val res = NappletLoader.loadByNaddr(
            context = context,
            naddr = game.naddr,
            fallbackTitle = game.title,
            relayPool = relayPool
        )
        res.onSuccess { loaded = it }
            .onFailure { errorMessage = it.message ?: "Failed to load napplet" }
        loading = false
    }

    fun sendToPage(jsonStr: String) {
        val b64 = Base64.encodeToString(jsonStr.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        mainHandler.post {
            webViewRef?.evaluateJavascript("window.__fwDeliver && window.__fwDeliver('$b64');", null)
        }
    }

    pendingSignPrompt?.let { req ->
        val replyPrefix = if (req.publishToOutbox) "outbox.publish" else "keys.signEvent"
        AlertDialog(
            onDismissRequest = {
                pendingSignPrompt = null
                val err = JSONObject().apply {
                    put("type", "$replyPrefix.error")
                    if (req.reqId != null) put("id", req.reqId)
                    put("error", "User cancelled signing")
                }
                sendToPage(err.toString())
            },
            title = {
                Text(
                    if (req.publishToOutbox) "Allow ${game.title} to publish?"
                    else "Allow ${game.title} to sign?"
                )
            },
            text = {
                val formattedTags = if (req.tags.isEmpty()) {
                    "Tags: (none)"
                } else {
                    val preview = req.tags.take(8).joinToString("\n") { row ->
                        "• " + row.joinToString(", ") { it.take(48) }
                    }
                    val suffix = if (req.tags.size > 8) "\n… +${req.tags.size - 8} more tag(s)" else ""
                    "Tags (${req.tags.size}):\n$preview$suffix"
                }
                val contentPreview = if (req.content.length > 180) {
                    req.content.take(180) + "… (truncated, ${req.content.length} chars)"
                } else {
                    req.content
                }
                Text(
                    "Kind ${req.kind}\n$contentPreview\n\n$formattedTags\n\nYour private key never leaves Fire Wisp / your signer."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val active = signer
                    pendingSignPrompt = null
                    if (active == null) {
                        val err = JSONObject().apply {
                            put("type", "$replyPrefix.error")
                            if (req.reqId != null) put("id", req.reqId)
                            put("error", "No active signer")
                        }
                        sendToPage(err.toString())
                    } else {
                        scope.launch {
                            runCatching {
                                active.signEvent(kind = req.kind, content = req.content, tags = req.tags)
                            }.onSuccess { signed ->
                                if (req.publishToOutbox) {
                                    runCatching {
                                        relayPool.sendToAll(com.wisp.app.nostr.ClientMessage.event(signed))
                                    }
                                }
                                val ok = JSONObject().apply {
                                    put("type", "$replyPrefix.result")
                                    if (req.reqId != null) put("id", req.reqId)
                                    put("event", JSONObject(signed.toJson()))
                                    put("ok", true)
                                }
                                sendToPage(ok.toString())
                            }.onFailure { err ->
                                val fail = JSONObject().apply {
                                    put("type", "$replyPrefix.error")
                                    if (req.reqId != null) put("id", req.reqId)
                                    put("error", err.message ?: "Signing failed")
                                }
                                sendToPage(fail.toString())
                            }
                        }
                    }
                }) {
                    Text(if (req.publishToOutbox) "Publish" else "Sign")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingSignPrompt = null
                    val err = JSONObject().apply {
                        put("type", "$replyPrefix.error")
                        if (req.reqId != null) put("id", req.reqId)
                        put("error", "User declined")
                    }
                    sendToPage(err.toString())
                }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.onPause()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = loaded?.title ?: game.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        loaded?.let { l ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (l.fromOfflineCache) {
                                        "Offline · SHA-256 ${l.sha256Hex.take(8)}"
                                    } else {
                                        "Sandbox · SHA-256 ${l.sha256Hex.take(8)}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    IconButton(onClick = { reloadNonce++ }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload game")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .padding(bottom = 8.dp)
                .background(Color(0xFF0E0E11)),
            contentAlignment = Alignment.Center
        ) {
            when {
                loading -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Verifying & launching ${game.title}…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
                errorMessage != null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = errorMessage ?: "Failed to load game",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { reloadNonce++ }) {
                            Text("Retry")
                        }
                    }
                }
                loaded != null -> {
                    val bundle = loaded!!
                    val virtualHost = "${bundle.sha256Hex.take(32)}$NAPPLET_VIRTUAL_HOST_SUFFIX"
                    val virtualUrl = "https://$virtualHost/index.html"
                    val storage = remember(accountPubkeyHex, bundle.dTag) {
                        NappletStorageStore.open(context, accountPubkeyHex, bundle.dTag)
                    }
                    val readRelays = remember(relayPool) { relayPool.getReadRelayUrls() }
                    val dispatcher = remember(storage, isDarkTheme, accountPubkeyHex, accountDisplayName, signer) {
                        NappletProtocolDispatcher(
                            storage = storage,
                            isDarkTheme = { isDarkTheme },
                            pubkeyHexProvider = { accountPubkeyHex },
                            displayNameProvider = { accountDisplayName },
                            relayUrlsProvider = { relayPool.getReadRelayUrls() },
                            promptPolicy = NappletPromptPolicy.FULLSCREEN,
                            onSignEventRequested = { reqId, eventObj, publishToOutbox ->
                                val kind = eventObj.optInt("kind", 1)
                                val replyPrefix = if (publishToOutbox) "outbox.publish" else "keys.signEvent"
                                if (kind in NAPPLET_BLOCKED_SIGN_KINDS) {
                                    val denied = JSONObject().apply {
                                        put("type", "$replyPrefix.error")
                                        if (reqId != null) put("id", reqId)
                                        put("error", "Signing kind $kind is blocked in Napplet sandbox")
                                    }
                                    sendToPage(denied.toString())
                                    return@NappletProtocolDispatcher
                                }
                                val content = eventObj.optString("content", "")
                                val tagsArr = eventObj.optJSONArray("tags")
                                val tags = buildList {
                                    if (tagsArr != null) {
                                        for (i in 0 until tagsArr.length()) {
                                            val row = tagsArr.optJSONArray(i) ?: continue
                                            add(List(row.length()) { j -> row.optString(j) })
                                        }
                                    }
                                }
                                mainHandler.post {
                                    if (pendingSignPrompt != null) {
                                        val busy = JSONObject().apply {
                                            put("type", "$replyPrefix.error")
                                            if (reqId != null) put("id", reqId)
                                            put("error", "Signing prompt already active")
                                        }
                                        sendToPage(busy.toString())
                                    } else {
                                        pendingSignPrompt = PendingSignPrompt(
                                            reqId = reqId,
                                            kind = kind,
                                            content = content,
                                            tags = tags,
                                            publishToOutbox = publishToOutbox
                                        )
                                    }
                                }
                            }
                        )
                    }
                    val initialStorageJson = remember(storage, bundle.sha256Hex) {
                        storage.allEntriesJson()
                    }
                    val documentHtml = remember(
                        bundle.sha256Hex,
                        bundle.html,
                        isDarkTheme,
                        accountPubkeyHex,
                        accountDisplayName,
                        initialStorageJson,
                        readRelays
                    ) {
                        buildOfflineNappletDocumentHtml(
                            nappletHtml = bundle.html,
                            isDarkTheme = isDarkTheme,
                            initialStorageJson = initialStorageJson,
                            pubkeyHex = accountPubkeyHex,
                            displayName = accountDisplayName,
                            relays = readRelays
                        )
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        key(bundle.sha256Hex, reloadNonce) {
                            AndroidView(
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        webViewRef = this
                                        configureNappletWebView(this)
                                        addJavascriptInterface(
                                            NappletJsBridge { rawJson ->
                                                val reply = dispatcher.handleEnvelope(rawJson)
                                                if (reply != null) sendToPage(reply)
                                            },
                                            "NappletHost"
                                        )
                                        webChromeClient = object : WebChromeClient() {
                                            override fun onPermissionRequest(request: PermissionRequest?) {
                                                request?.deny()
                                            }

                                            override fun onGeolocationPermissionsShowPrompt(
                                                origin: String?,
                                                callback: GeolocationPermissions.Callback?
                                            ) {
                                                callback?.invoke(origin, false, false)
                                            }

                                            override fun onCreateWindow(
                                                view: WebView?,
                                                isDialog: Boolean,
                                                isUserGesture: Boolean,
                                                resultMsg: android.os.Message?
                                            ): Boolean = false

                                            override fun onJsAlert(
                                                view: WebView?,
                                                url: String?,
                                                message: String?,
                                                result: JsResult?
                                            ): Boolean {
                                                result?.cancel()
                                                return true
                                            }

                                            override fun onJsConfirm(
                                                view: WebView?,
                                                url: String?,
                                                message: String?,
                                                result: JsResult?
                                            ): Boolean {
                                                result?.cancel()
                                                return true
                                            }

                                            override fun onJsPrompt(
                                                view: WebView?,
                                                url: String?,
                                                message: String?,
                                                defaultValue: String?,
                                                result: JsPromptResult?
                                            ): Boolean {
                                                result?.cancel()
                                                return true
                                            }

                                            override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                                                if (msg != null && msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                    android.util.Log.e(
                                                        "NappletPlayer",
                                                        "JS error (${game.id}): ${msg.message()} @${msg.lineNumber()}"
                                                    )
                                                    mainHandler.post { consoleError = msg.message() }
                                                }
                                                return true
                                            }
                                        }
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val uri = request?.url ?: return true
                                                // Allow only our own synthetic virtual-origin document; block all outbound navigation.
                                                return !(uri.scheme == "https" && uri.host == virtualHost &&
                                                    (uri.path == "/" || uri.path == "/index.html"))
                                            }

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                val uri = request?.url ?: return blockedResponse()
                                                val scheme = uri.scheme?.lowercase().orEmpty()
                                                // Inline data/blob/about URIs carry zero external network traffic; let WebView handle natively.
                                                if (scheme == "data" || scheme == "blob" || scheme == "about") {
                                                    return null
                                                }
                                                if (scheme == "https" && uri.host == virtualHost) {
                                                    val rawPath = uri.path.orEmpty()
                                                    if (rawPath.isEmpty() || rawPath == "/" || rawPath == "/index.html") {
                                                        return WebResourceResponse(
                                                            "text/html",
                                                            "utf-8",
                                                            200,
                                                            "OK",
                                                            mapOf("Content-Security-Policy" to NAPPLET_CSP_HEADER),
                                                            ByteArrayInputStream(documentHtml.toByteArray(Charsets.UTF_8))
                                                        )
                                                    }
                                                    val relPath = NappletLoader.normalizeNappPath(rawPath)
                                                    val asset = relPath?.let { bundle.assetFiles[it] }
                                                    if (asset != null && asset.first.isFile) {
                                                        val mime = asset.second
                                                        val encoding = if (
                                                            mime.startsWith("text/") ||
                                                            mime == "application/json" ||
                                                            mime == "image/svg+xml"
                                                        ) "utf-8" else null
                                                        return runCatching {
                                                            WebResourceResponse(
                                                                mime,
                                                                encoding,
                                                                200,
                                                                "OK",
                                                                mapOf(
                                                                    "Cache-Control" to "no-store",
                                                                    "X-Content-Type-Options" to "nosniff"
                                                                ),
                                                                FileInputStream(asset.first)
                                                            )
                                                        }.getOrElse { blockedResponse() }
                                                    }
                                                }
                                                return blockedResponse()
                                            }
                                        }
                                        loadUrl(virtualUrl)
                                    }
                                },
                                onRelease = { wv ->
                                    runCatching {
                                        wv.onPause()
                                        wv.loadUrl("about:blank")
                                        wv.destroy()
                                    }
                                    if (webViewRef === wv) webViewRef = null
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        consoleError?.let { jsErr ->
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.94f),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "Runtime error: $jsErr",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun blockedResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked by Fire Wisp Napplet Sandbox",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0))
)

/**
 * Configures an Android WebView for full-pane NIP-5D napplet execution inside Compose AndroidView:
 * - Explicit MATCH_PARENT layoutParams prevents Compose AndroidView from measuring WebView as
 *   WRAP_CONTENT (which collapses `height: 100vh` napplets below their 240x240 minimum pane floor).
 * - `useWideViewPort` + `loadWithOverviewMode` ensures `<meta name="viewport">` resolves to the
 *   real logical device CSS pixels.
 * - Disables cookies, WebStorage, file/content access, geolocation, and mixed content.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun configureNappletWebView(webView: WebView) {
    webView.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )
    webView.setBackgroundColor(android.graphics.Color.parseColor("#0E0E11"))
    runCatching {
        CookieManager.getInstance().setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)
    }
    webView.settings.apply {
        javaScriptEnabled = true
        javaScriptCanOpenWindowsAutomatically = false
        useWideViewPort = true
        loadWithOverviewMode = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        domStorageEnabled = false
        @Suppress("DEPRECATION")
        databaseEnabled = false
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        mediaPlaybackRequiresUserGesture = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setGeolocationEnabled(false)
    }
}

/**
 * Hardens a SHA-256-verified NIP-5D HTML bundle for direct top-level execution on its virtual
 * origin (`https://<sha256>.napplet.localhost/index.html`):
 * - Injects strict CSP meta (`connect-src 'none'`, `frame-src 'none'`, `object-src 'none'`).
 * - Captures `window.NappletHost` inside a private IIFE closure and immediately removes it from
 *   `window` so untrusted game code can never invoke the raw `@JavascriptInterface`.
 * - Neutralizes direct network APIs (`fetch`, `XMLHttpRequest`, `WebSocket`, `EventSource`,
 *   `navigator.sendBeacon`) as defense-in-depth on top of CSP + `shouldInterceptRequest` HTTP 403.
 * - Exposes frozen `window.napplet` covering all NIP-5D domains used by Fire Wisp Arcade games:
 *   `storage` (+ `storage.instance`), `theme` (with full `colors`), `keys`, `identity`,
 *   `outbox`, `shell`, and `gamepad`.
 */
internal fun buildOfflineNappletDocumentHtml(
    nappletHtml: String,
    isDarkTheme: Boolean = true,
    initialStorageJson: String = "{}",
    pubkeyHex: String? = null,
    displayName: String? = null,
    relays: List<String> = emptyList()
): String {
    val mode = if (isDarkTheme) "dark" else "light"
    val bgColor = if (isDarkTheme) "#0E0E11" else "#FAF6F0"
    val surfaceColor = if (isDarkTheme) "#17171C" else "#FFFFFF"
    val primaryColor = if (isDarkTheme) "#F59E0B" else "#D97706"
    val textColor = if (isDarkTheme) "#F5F2EB" else "#1C1917"
    val mutedColor = if (isDarkTheme) "#A8A29E" else "#57534E"
    val borderColor = if (isDarkTheme) "#2E2B28" else "#E7E0D6"
    val storageB64 = Base64.encodeToString(initialStorageJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    val pubkeyJson = JSONObject.quote(pubkeyHex ?: "")
    val nameJson = JSONObject.quote(displayName ?: "")
    val relaysJson = JSONArray(relays).toString()

    val cspMeta = """<meta http-equiv="Content-Security-Policy" content="$NAPPLET_CSP_HEADER">"""
    val nappletShim = """<script>(function(){
  var nativeHost = window.NappletHost || null;
  try { delete window.NappletHost; } catch(_) {}
  try { Object.defineProperty(window, 'NappletHost', { value: undefined, writable: false, configurable: false }); } catch(_) {}

  var blockedNet = function(){ return Promise.reject(new Error('Direct network access blocked by Fire Wisp Napplet Sandbox')); };
  try { Object.defineProperty(window, 'fetch', { value: blockedNet, writable: false, configurable: false }); } catch(_) {}
  try {
    var BlockedCtor = function(){ throw new Error('Direct network access blocked by Fire Wisp Napplet Sandbox'); };
    Object.defineProperty(window, 'XMLHttpRequest', { value: BlockedCtor, writable: false, configurable: false });
    Object.defineProperty(window, 'WebSocket', { value: BlockedCtor, writable: false, configurable: false });
    Object.defineProperty(window, 'EventSource', { value: BlockedCtor, writable: false, configurable: false });
  } catch(_) {}
  try {
    if (navigator && navigator.sendBeacon) {
      navigator.sendBeacon = function(){ return false; };
    }
  } catch(_) {}

  function decodeUtf8(b64){
    var bin = atob(b64), arr = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
    return new TextDecoder('utf-8').decode(arr);
  }
  var mem = {};
  try { mem = JSON.parse(decodeUtf8('$storageB64')) || {}; } catch(_) { mem = {}; }
  var nextReqId = 1;
  var pending = {};
  function sendNative(type, payload, expectReply){
    var id = expectReply ? String(nextReqId++) : undefined;
    var envelope = { type: type, payload: payload || {} };
    if (id !== undefined) envelope.id = id;
    if (expectReply) {
      return new Promise(function(resolve, reject){
        pending[id] = { resolve: resolve, reject: reject };
        try {
          if (nativeHost && nativeHost.post) {
            nativeHost.post(JSON.stringify(envelope));
          } else {
            delete pending[id];
            reject(new Error('Offline preview: native host unavailable'));
          }
        } catch (err) {
          delete pending[id];
          reject(err);
        }
      });
    }
    try {
      if (nativeHost && nativeHost.post) nativeHost.post(JSON.stringify(envelope));
    } catch(_) {}
    return Promise.resolve();
  }

  var themeState = {
    mode: '$mode',
    colorScheme: '$mode',
    colors: {
      background: '$bgColor',
      surface: '$surfaceColor',
      primary: '$primaryColor',
      accent: '$primaryColor',
      text: '$textColor',
      muted: '$mutedColor',
      border: '$borderColor'
    },
    tokens: {
      background: '$bgColor',
      surface: '$surfaceColor',
      primary: '$primaryColor',
      text: '$textColor'
    },
    values: {}
  };
  var themeListeners = [];
  var identityListeners = [];
  var keyHandlers = {};

  window.__fwDeliver = function(b64){
    var msg;
    try { msg = JSON.parse(decodeUtf8(b64)); } catch(_) { return; }
    if (!msg || typeof msg !== 'object') return;
    if (msg.id != null && pending[String(msg.id)]) {
      var cb = pending[String(msg.id)];
      delete pending[String(msg.id)];
      if (typeof msg.type === 'string' && msg.type.indexOf('.error') !== -1) {
        cb.reject(new Error(msg.error || (msg.payload && msg.payload.error) || 'Request denied'));
      } else {
        cb.resolve(msg.event || msg.payload || msg);
      }
      return;
    }
    if (msg.type === 'theme.changed' && msg.mode) {
      themeState.mode = msg.mode;
      themeState.colorScheme = msg.mode;
      themeListeners.forEach(function(fn){ try { fn(themeState); } catch(_) {} });
    }
  };

  function makeStorage(prefix){
    return {
      getItem: function(k){
        var full = prefix + String(k);
        return Promise.resolve(Object.prototype.hasOwnProperty.call(mem, full) ? mem[full] : null);
      },
      setItem: function(k, v){
        var full = prefix + String(k), val = String(v);
        mem[full] = val;
        sendNative('storage.set', { key: full, value: val }, false);
        return Promise.resolve();
      },
      removeItem: function(k){
        var full = prefix + String(k);
        delete mem[full];
        sendNative('storage.remove', { key: full }, false);
        return Promise.resolve();
      },
      keys: function(){
        var out = [];
        for (var k in mem) {
          if (Object.prototype.hasOwnProperty.call(mem, k) && k.indexOf(prefix) === 0) {
            out.push(k.slice(prefix.length));
          }
        }
        return Promise.resolve(out);
      }
    };
  }
  var rootStorage = makeStorage('');
  rootStorage.instance = makeStorage('inst:');

  var themeApi = {
    get: function(){ return Promise.resolve(themeState); },
    onChanged: function(cb){
      if (typeof cb === 'function') themeListeners.push(cb);
      return { close: function(){ themeListeners = themeListeners.filter(function(fn){ return fn !== cb; }); } };
    }
  };

  var keysApi = {
    registerAction: function(action){
      var id = (action && action.id) ? String(action.id) : 'action';
      return Promise.resolve({ id: id });
    },
    unregisterAction: function(id){
      delete keyHandlers[String(id)];
      return Promise.resolve();
    },
    onAction: function(id, cb){
      var k = String(id);
      if (!keyHandlers[k]) keyHandlers[k] = [];
      if (typeof cb === 'function') keyHandlers[k].push(cb);
      return { close: function(){ if (keyHandlers[k]) keyHandlers[k] = keyHandlers[k].filter(function(fn){ return fn !== cb; }); } };
    },
    signEvent: function(ev){
      return sendNative('keys.signEvent', { event: ev }, true);
    }
  };

  var pubkeyVal = $pubkeyJson || null;
  var nameVal = $nameJson || '';
  var relaysVal = $relaysJson;
  var identityApi = {
    getPublicKey: function(){ return Promise.resolve(pubkeyVal); },
    getProfile: function(){ return Promise.resolve({ pubkey: pubkeyVal, name: nameVal, display_name: nameVal }); },
    getRelays: function(){ return Promise.resolve(relaysVal.slice()); },
    getFollows: function(){ return Promise.resolve([]); },
    getMutes: function(){ return Promise.resolve([]); },
    getBlocked: function(){ return Promise.resolve([]); },
    getBadges: function(){ return Promise.resolve([]); },
    getList: function(){ return Promise.resolve([]); },
    getZaps: function(){ return Promise.resolve([]); },
    onChanged: function(cb){
      if (typeof cb === 'function') identityListeners.push(cb);
      return { close: function(){ identityListeners = identityListeners.filter(function(fn){ return fn !== cb; }); } };
    }
  };

  var outboxApi = {
    publish: function(ev){ return sendNative('outbox.publish', { event: ev }, true); },
    query: function(){ return Promise.resolve([]); },
    getEvent: function(){ return Promise.resolve(null); },
    resolveRelays: function(){ return Promise.resolve(relaysVal.slice()); },
    subscribe: function(){ return { close: function(){} }; }
  };

  var shellApi = {
    ready: function(){ sendNative('shell.ready', {}, false); return Promise.resolve(); }
  };

  var gamepadApi = {
    onState: function(){ return { close: function(){} }; }
  };

  var api = Object.freeze({
    storage: rootStorage,
    theme: themeApi,
    keys: keysApi,
    identity: identityApi,
    outbox: outboxApi,
    shell: shellApi,
    gamepad: gamepadApi
  });
  Object.defineProperty(window, 'napplet', {
    value: api,
    writable: false,
    configurable: false
  });

  // Provide isolated per-account/per-game localStorage shim for multi-file kind:35130 NAPPs
  // so WebView domStorageEnabled can remain strictly false (zero cross-account storage leakage).
  try {
    var lsPrefix = 'ls:';
    var localStorageShim = {
      getItem: function(k){
        var full = lsPrefix + String(k);
        return Object.prototype.hasOwnProperty.call(mem, full) ? mem[full] : null;
      },
      setItem: function(k, v){
        var full = lsPrefix + String(k), val = String(v);
        mem[full] = val;
        sendNative('storage.set', { key: full, value: val }, false);
      },
      removeItem: function(k){
        var full = lsPrefix + String(k);
        delete mem[full];
        sendNative('storage.remove', { key: full }, false);
      },
      clear: function(){
        for (var k in mem) {
          if (Object.prototype.hasOwnProperty.call(mem, k) && k.indexOf(lsPrefix) === 0) {
            delete mem[k];
            sendNative('storage.remove', { key: k }, false);
          }
        }
      },
      key: function(index){
        var ks = [];
        for (var k in mem) {
          if (Object.prototype.hasOwnProperty.call(mem, k) && k.indexOf(lsPrefix) === 0) {
            ks.push(k.slice(lsPrefix.length));
          }
        }
        return index >= 0 && index < ks.length ? ks[index] : null;
      },
      get length(){
        var c = 0;
        for (var k in mem) {
          if (Object.prototype.hasOwnProperty.call(mem, k) && k.indexOf(lsPrefix) === 0) c++;
        }
        return c;
      }
    };
    Object.defineProperty(window, 'localStorage', {
      value: localStorageShim,
      writable: false,
      configurable: false
    });
  } catch(_) {}

  // Expose optional prompt-gated NIP-07 surface for NAPPs (still requires explicit signing AlertDialog).
  if (pubkeyVal) {
    try {
      Object.defineProperty(window, 'nostr', {
        value: Object.freeze({
          getPublicKey: identityApi.getPublicKey,
          signEvent: keysApi.signEvent
        }),
        writable: false,
        configurable: false
      });
    } catch(_) {}
  }

  sendNative('napplet.hello', {}, false);
})();</script>"""

    // Strip any bundle-embedded CSP meta so Fire Wisp's authoritative sandbox CSP header + meta
    // controls script/connect rules cleanly without conflicting with the synchronous head shim.
    val cleanedHtml = nappletHtml.replace(
        Regex("""<meta\b[^>]*http-equiv\s*=\s*["']Content-Security-Policy["'][^>]*>""", RegexOption.IGNORE_CASE),
        ""
    )
    val headInject = "$cspMeta$nappletShim"
    val headTagRegex = Regex("<head(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    val match = headTagRegex.find(cleanedHtml)
    return if (match != null) {
        cleanedHtml.substring(0, match.range.last + 1) + headInject + cleanedHtml.substring(match.range.last + 1)
    } else {
        "$headInject$cleanedHtml"
    }
}
