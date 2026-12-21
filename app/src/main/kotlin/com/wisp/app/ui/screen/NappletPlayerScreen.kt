package com.wisp.app.ui.screen

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val NAPPLET_SHELL_HOST = "shell.napplet.invalid"
private const val NAPPLET_SHELL_URL = "https://$NAPPLET_SHELL_HOST/host.html"

private class NappletJsBridge(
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
    val tags: List<List<String>>
)

/**
 * Dual-sandbox NIP-5D in-app Napplet host (Amethyst-style N1 architecture):
 * - Serves a synthetic offline host shell on `https://shell.napplet.invalid/host.html`
 *   which mounts the SHA-256-verified bundle inside `<iframe sandbox="allow-scripts" srcdoc="...">`.
 * - Denies 100% of external network requests in `shouldInterceptRequest` (HTTP 403 empty)
 *   + disables cookies, WebStorage, file/content access, and WebRTC/camera/mic permissions.
 * - Routes saves through per-account + per-dTag native SharedPreferences and optional event
 *   signing through an explicit confirmation dialog backed by `activeSigner` (Amber/NIP-46/Local).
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

    fun sendToFrame(jsonStr: String) {
        val b64 = Base64.encodeToString(jsonStr.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        mainHandler.post {
            webViewRef?.evaluateJavascript("window.__fwDeliver && window.__fwDeliver('$b64');", null)
        }
    }

    pendingSignPrompt?.let { req ->
        AlertDialog(
            onDismissRequest = {
                pendingSignPrompt = null
                val err = JSONObject().apply {
                    put("type", "keys.signEvent.error")
                    if (req.reqId != null) put("id", req.reqId)
                    put("error", "User cancelled signing")
                }
                sendToFrame(err.toString())
            },
            title = { Text("Allow ${game.title} to sign?") },
            text = {
                Text(
                    "Kind ${req.kind}\n${req.content.take(180)}\n\nYour private key never leaves Fire Wisp / your signer."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val active = signer
                    pendingSignPrompt = null
                    if (active == null) {
                        val err = JSONObject().apply {
                            put("type", "keys.signEvent.error")
                            if (req.reqId != null) put("id", req.reqId)
                            put("error", "No active signer")
                        }
                        sendToFrame(err.toString())
                    } else {
                        scope.launch {
                            runCatching {
                                active.signEvent(kind = req.kind, content = req.content, tags = req.tags)
                            }.onSuccess { signed ->
                                val ok = JSONObject().apply {
                                    put("type", "keys.signEvent.result")
                                    if (req.reqId != null) put("id", req.reqId)
                                    put("event", JSONObject(signed.toJson()))
                                }
                                sendToFrame(ok.toString())
                            }.onFailure { err ->
                                val fail = JSONObject().apply {
                                    put("type", "keys.signEvent.error")
                                    if (req.reqId != null) put("id", req.reqId)
                                    put("error", err.message ?: "Signing failed")
                                }
                                sendToFrame(fail.toString())
                            }
                        }
                    }
                }) {
                    Text("Sign")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingSignPrompt = null
                    val err = JSONObject().apply {
                        put("type", "keys.signEvent.error")
                        if (req.reqId != null) put("id", req.reqId)
                        put("error", "User declined")
                    }
                    sendToFrame(err.toString())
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
                    val storage = remember(accountPubkeyHex, bundle.dTag) {
                        NappletStorageStore.open(context, accountPubkeyHex, bundle.dTag)
                    }
                    val dispatcher = remember(storage, isDarkTheme, accountPubkeyHex, accountDisplayName, signer) {
                        NappletProtocolDispatcher(
                            storage = storage,
                            isDarkTheme = { isDarkTheme },
                            pubkeyHexProvider = { accountPubkeyHex },
                            displayNameProvider = { accountDisplayName },
                            relayUrlsProvider = { relayPool.getReadRelayUrls() },
                            promptPolicy = NappletPromptPolicy.FULLSCREEN,
                            onSignEventRequested = { reqId, eventObj ->
                                val kind = eventObj.optInt("kind", 1)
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
                                    pendingSignPrompt = PendingSignPrompt(reqId, kind, content, tags)
                                }
                            }
                        )
                    }
                    val initialStorageJson = remember(storage, bundle.sha256Hex) {
                        storage.allEntriesJson()
                    }
                    val shellHtml = remember(bundle.sha256Hex, bundle.html, isDarkTheme, accountPubkeyHex, accountDisplayName, initialStorageJson) {
                        buildOfflineNappletShellHtml(
                            nappletHtml = bundle.html,
                            isDarkTheme = isDarkTheme,
                            initialStorageJson = initialStorageJson,
                            pubkeyHex = accountPubkeyHex,
                            displayName = accountDisplayName
                        )
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                setBackgroundColor(android.graphics.Color.parseColor("#0E0E11"))
                                CookieManager.getInstance().setAcceptCookie(false)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = false
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    mediaPlaybackRequiresUserGesture = false
                                    setGeolocationEnabled(false)
                                }
                                addJavascriptInterface(
                                    NappletJsBridge { rawJson ->
                                        val reply = dispatcher.handleEnvelope(rawJson)
                                        if (reply != null) sendToFrame(reply)
                                    },
                                    "NappletHost"
                                )
                                webChromeClient = object : WebChromeClient() {
                                    override fun onPermissionRequest(request: PermissionRequest?) {
                                        request?.deny()
                                    }

                                    override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                                        if (msg != null && msg.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                                            android.util.Log.e("NappletPlayer", "JS error (${game.id}): ${msg.message()} @${msg.lineNumber()}")
                                            mainHandler.post { consoleError = msg.message() }
                                        }
                                        return true
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean = true // block all top-level navigation out of sandbox

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse {
                                        val uri = request?.url
                                        if (uri != null && uri.scheme == "https" && uri.host == NAPPLET_SHELL_HOST && uri.path == "/host.html") {
                                            return WebResourceResponse(
                                                "text/html",
                                                "utf-8",
                                                200,
                                                "OK",
                                                mapOf(
                                                    "Content-Security-Policy" to "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-src 'self' about: data: blob:; child-src 'self' about: data: blob:;"
                                                ),
                                                ByteArrayInputStream(shellHtml.toByteArray(Charsets.UTF_8))
                                            )
                                        }
                                        // Fail-closed: zero direct network access from napplet sandbox (Tor-safe).
                                        return WebResourceResponse(
                                            "text/plain",
                                            "utf-8",
                                            403,
                                            "Blocked by Fire Wisp Napplet Sandbox",
                                            emptyMap(),
                                            ByteArrayInputStream(ByteArray(0))
                                        )
                                    }
                                }
                                loadUrl(NAPPLET_SHELL_URL)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    consoleError?.let { jsErr ->
                        androidx.compose.material3.Surface(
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

/**
 * Trusted offline host wrapper: mounts the untrusted napplet HTML inside an opaque-origin
 * `<iframe sandbox="allow-scripts" srcdoc="...">` (no `allow-same-origin`, no `allow-popups`,
 * no `@JavascriptInterface` visibility inside the iframe) and bridges JSON envelopes via postMessage.
 */
internal fun buildOfflineNappletShellHtml(
    nappletHtml: String,
    isDarkTheme: Boolean = true,
    initialStorageJson: String = "{}",
    pubkeyHex: String? = null,
    displayName: String? = null
): String {
    val mode = if (isDarkTheme) "dark" else "light"
    val storageB64 = Base64.encodeToString(initialStorageJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    val pubkeyJson = JSONObject.quote(pubkeyHex ?: "")
    val nameJson = JSONObject.quote(displayName ?: "")
    val cspMeta = """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'wasm-unsafe-eval'; style-src 'unsafe-inline'; img-src data: blob:; media-src data: blob:; font-src data:; connect-src 'none';">"""
    // Inject the NIP-5D window.napplet capability shim BEFORE the bundle's <script type="module"> runs,
    // bridging storage, theme, keys (keyboard shortcuts), identity, and shell cleanly over postMessage.
    val nappletShim = """<script>(function(){
  function decodeUtf8(b64){
    var bin=atob(b64),arr=new Uint8Array(bin.length);
    for(var i=0;i<bin.length;i++)arr[i]=bin.charCodeAt(i);
    return new TextDecoder('utf-8').decode(arr);
  }
  var mem={};
  try{mem=JSON.parse(decodeUtf8('$storageB64'))||{};}catch(_){mem={};}
  var themeMode='$mode';
  var themeListeners=[];
  var keyHandlers={};
  function postHost(type,payload){
    try{window.parent.postMessage({type:type,payload:payload||{}},'*');}catch(_){}
  }
  function makeStorage(prefix){
    return {
      getItem:function(k){
        var full=prefix+String(k);
        return Promise.resolve(Object.prototype.hasOwnProperty.call(mem,full)?mem[full]:null);
      },
      setItem:function(k,v){
        var full=prefix+String(k),val=String(v);
        mem[full]=val;
        postHost('storage.set',{key:full,value:val});
        return Promise.resolve();
      },
      removeItem:function(k){
        var full=prefix+String(k);
        delete mem[full];
        postHost('storage.remove',{key:full});
        return Promise.resolve();
      },
      keys:function(){
        var out=[];
        for(var k in mem){
          if(Object.prototype.hasOwnProperty.call(mem,k)&&k.indexOf(prefix)===0){
            out.push(k.slice(prefix.length));
          }
        }
        return Promise.resolve(out);
      }
    };
  }
  var rootStorage=makeStorage('');
  rootStorage.instance=makeStorage('inst:');
  var themeApi={
    get:function(){return Promise.resolve({mode:themeMode,colorScheme:themeMode,tokens:{},values:{}});},
    onChanged:function(cb){
      if(typeof cb==='function')themeListeners.push(cb);
      return {close:function(){themeListeners=themeListeners.filter(function(fn){return fn!==cb;});}};
    }
  };
  var keysApi={
    registerAction:function(action){
      var id=(action&&action.id)?String(action.id):'action';
      return Promise.resolve({id:id});
    },
    unregisterAction:function(id){
      delete keyHandlers[String(id)];
      return Promise.resolve();
    },
    onAction:function(id,cb){
      var k=String(id);
      if(!keyHandlers[k])keyHandlers[k]=[];
      if(typeof cb==='function')keyHandlers[k].push(cb);
      return {close:function(){if(keyHandlers[k])keyHandlers[k]=keyHandlers[k].filter(function(fn){return fn!==cb;});}};
    }
  };
  var identityApi={
    getPublicKey:function(){var pk=$pubkeyJson;return Promise.resolve(pk||null);},
    getProfile:function(){var pk=$pubkeyJson;return Promise.resolve({pubkey:pk||null,name:$nameJson});},
    getRelays:function(){return Promise.resolve([]);}
  };
  var shellApi={
    ready:function(){postHost('shell.ready',{});return Promise.resolve();}
  };
  var gamepadApi={
    onState:function(){return {close:function(){}};}
  };
  window.addEventListener('message',function(ev){
    var d=ev&&ev.data;
    if(!d||typeof d!=='object')return;
    if(d.type==='theme.changed'&&d.mode){
      themeMode=d.mode;
      themeListeners.forEach(function(fn){try{fn({mode:themeMode,colorScheme:themeMode,tokens:{},values:{}});}catch(_){}});
    }
  });
  Object.defineProperty(window,'napplet',{
    value:{storage:rootStorage,theme:themeApi,keys:keysApi,identity:identityApi,shell:shellApi,gamepad:gamepadApi},
    writable:false,configurable:false
  });
  postHost('napplet.hello',{});
})();</script>"""
    val headInject = "$cspMeta$nappletShim"
    val hardenedBundle = if (nappletHtml.contains("<head>", ignoreCase = true)) {
        nappletHtml.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>$headInject")
    } else {
        "$headInject$nappletHtml"
    }
    val b64Bundle = Base64.encodeToString(hardenedBundle.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    return """<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>html,body,iframe{margin:0;padding:0;width:100%;height:100%;border:0;overflow:hidden;background:#0E0E11;}</style>
</head>
<body>
<iframe id="nap" sandbox="allow-scripts" allow="gamepad"></iframe>
<script>
(function(){
  var frame = document.getElementById('nap');
  function decodeUtf8(b64){
    var bin = atob(b64);
    var bytes = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return new TextDecoder('utf-8').decode(bytes);
  }
  window.__fwDeliver = function(b64){
    try {
      var msg = JSON.parse(decodeUtf8(b64));
      if (frame && frame.contentWindow) frame.contentWindow.postMessage(msg, '*');
    } catch (_) {}
  };
  window.addEventListener('message', function(ev){
    if (!frame || ev.source !== frame.contentWindow) return;
    try {
      var str = typeof ev.data === 'string' ? ev.data : JSON.stringify(ev.data);
      if (window.NappletHost && window.NappletHost.post) window.NappletHost.post(str);
    } catch (_) {}
  });
  frame.srcdoc = decodeUtf8('$b64Bundle');
})();
</script>
</body>
</html>"""
}
