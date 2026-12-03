package com.wisp.app.ui.screen

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import com.wisp.app.ui.component.AppNostrConnectDialog
import com.wisp.app.ui.component.BunkerLoginDialog
import com.wisp.app.ui.component.Nip46AuthUrlDialog
import com.wisp.app.ui.component.QrScanner
import com.wisp.app.ui.component.SignerPickerDialog
import com.wisp.app.ui.component.TorCornerButton
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.wisp.app.R
import com.wisp.app.auth.NostrCredentialSaver
import com.wisp.app.nostr.ExternalSignerProtocol
import com.wisp.app.nostr.InstalledSignerApp
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip46AuthBridge
import com.wisp.app.nostr.RemoteSignerBridge
import com.wisp.app.nostr.toHex
import com.wisp.app.viewmodel.AuthViewModel
import com.wisp.app.viewmodel.LiveMetrics
import com.wisp.app.viewmodel.SplashViewModel
import kotlinx.coroutines.launch

private val AVATAR_SIZE = 44.dp
private val AVATAR_GAP = 4.dp

@Composable
fun SplashScreen(
    viewModel: SplashViewModel,
    authViewModel: AuthViewModel,
    onAccountCreated: () -> Unit,
    onLoggedIn: () -> Unit,
    onCancel: (() -> Unit)? = null,
    // Adding an account opens sign-in straight away rather than making the
    // user tap through the intro, which is first-run framing. Dismissing the
    // sheet falls back to this screen, where the Cancel pill lives.
    startOnSignIn: Boolean = false,
    onToggleTor: (Boolean) -> Unit = {}
) {
    val profilePictures by viewModel.profilePictures.collectAsState()
    val liveMetrics by viewModel.liveMetrics.collectAsState()
    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant

    var showNostrSheet by remember { mutableStateOf(startOnSignIn) }
    var showQrScanner by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(backgroundColor)) {
        val cols = ((maxWidth + AVATAR_GAP) / (AVATAR_SIZE + AVATAR_GAP)).toInt().coerceAtLeast(1)
        val screenHeightPx = constraints.maxHeight.toFloat()

        val pics = profilePictures.ifEmpty {
            val placeholderRows = ((maxHeight + AVATAR_GAP) / (AVATAR_SIZE + AVATAR_GAP)).toInt() + 1
            List(placeholderRows * cols) { "" }
        }

        val rows = (pics.size + cols - 1) / cols

        Column(modifier = Modifier.align(Alignment.TopCenter)) {
            for (row in 0 until rows) {
                Row {
                    for (col in 0 until cols) {
                        val idx = row * cols + col
                        if (idx >= pics.size) break
                        val url = pics[idx]
                        Box(
                            modifier = Modifier
                                .size(AVATAR_SIZE)
                                .clip(CircleShape)
                                .background(surfaceVariant)
                        ) {
                            if (url.isNotEmpty()) {
                                AsyncImage(
                                    model = url,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                        }
                        if (col < cols - 1) Spacer(Modifier.width(AVATAR_GAP))
                    }
                }
                if (row < rows - 1) Spacer(Modifier.height(AVATAR_GAP))
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, backgroundColor),
                        startY = 0.25f * screenHeightPx,
                        endY = 0.72f * screenHeightPx
                    )
                )
        )

        if (onCancel != null) {
            // Pinned to the top-start corner so it's always reachable.
            // Previously this sat at BottomCenter with bottom padding, where
            // the logo/wordmark/action buttons column painted over it.
            Text(
                text = "Cancel",
                style = MaterialTheme.typography.labelLarge,
                color = androidx.compose.ui.graphics.Color.Black,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 16.dp)
                    .clip(CircleShape)
                    .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.92f))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp, start = 32.dp, end = 32.dp)
        ) {
            val wispTransition = rememberInfiniteTransition(label = "wisp")
            val bob by wispTransition.animateFloat(
                initialValue = 0f,
                targetValue = -8f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1200, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "bob"
            )
            val sway by wispTransition.animateFloat(
                initialValue = -3f,
                targetValue = 3f,
                animationSpec = infiniteRepeatable(
                    animation = tween(2400, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "sway"
            )
            Icon(
                painter = painterResource(R.drawable.ic_wisp_logo),
                contentDescription = stringResource(R.string.cd_wisp_logo),
                tint = Color.Unspecified,
                modifier = Modifier
                    .size(96.dp)
                    .graphicsLayer {
                        translationY = bob * density
                        rotationZ = sway
                    }
                    .drawBehind {
                        drawCircle(
                            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                                colors = listOf(
                                    Color.Black,
                                    Color.Black.copy(alpha = 0.6f),
                                    Color.Transparent
                                ),
                                radius = size.minDimension * 0.65f
                            ),
                            radius = size.minDimension * 0.65f
                        )
                    }
            )
            Text(
                text = "fire wisp",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 48.sp,
                    fontWeight = FontWeight.W500
                ),
                color = Color.White
            )
            liveMetrics?.let { OnlineCard(it) }

            Spacer(Modifier.height(32.dp))

            Button(
                onClick = { showNostrSheet = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1A0E2E),
                    contentColor = Color(0xFFE9DDFF)
                ),
                border = BorderStroke(1.dp, Color(0xFF8E30EB))
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_nostr_ostrich),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.splash_continue_with_nostr),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp
                    )
                )
            }
        }

        TorCornerButton(
            onToggle = onToggleTor,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(8.dp)
        )
    }

    if (showNostrSheet) {
        NostrLoginSheet(
            authViewModel = authViewModel,
            onDismiss = { showNostrSheet = false },
            onAccountCreated = {
                showNostrSheet = false
                onAccountCreated()
            },
            onLoggedIn = {
                showNostrSheet = false
                onLoggedIn()
            },
            onScanQr = {
                showNostrSheet = false
                showQrScanner = true
            }
        )
    }

    if (showQrScanner) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showQrScanner = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = true,
                dismissOnClickOutside = false
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black)
            ) {
                QrScanner(
                    onResult = { raw ->
                        showQrScanner = false
                        authViewModel.updateNsecInput(raw.trim())
                        if (authViewModel.logIn()) onLoggedIn() else showNostrSheet = true
                    },
                    modifier = Modifier.fillMaxSize(),
                    promptText = "Scan nsec, npub, bunker://, recovery phrase, or ncryptsec QR"
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NostrLoginSheet(
    authViewModel: AuthViewModel,
    onDismiss: () -> Unit,
    onAccountCreated: () -> Unit,
    onLoggedIn: () -> Unit,
    onScanQr: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nsecInput by authViewModel.nsecInput.collectAsState()
    val error by authViewModel.error.collectAsState()
    val pendingNcryptsec by authViewModel.pendingNcryptsec.collectAsState()
    val pendingBunkerUri by authViewModel.pendingBunkerUri.collectAsState()
    val bunkerStatus by authViewModel.bunkerStatus.collectAsState()
    val pendingNip46AuthUrl by Nip46AuthBridge.pendingAuthUrl.collectAsState()
    var passphrase by remember { mutableStateOf("") }
    var isUnlocking by remember { mutableStateOf(false) }
    var nsecVisible by remember { mutableStateOf(false) }
    var isCreating by remember { mutableStateOf(false) }
    val availableSigners = remember { RemoteSignerBridge.listAvailableSigners(context) }
    val signerAvailable = availableSigners.isNotEmpty()
    var showSignerPicker by remember { mutableStateOf(false) }
    var pendingSelectedSignerPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingNip46App by remember { mutableStateOf<InstalledSignerApp?>(null) }
    var showBunkerDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pendingBunkerUri) {
        val uri = pendingBunkerUri ?: return@LaunchedEffect
        val ok = authViewModel.connectWithBunkerUri(uri)
        if (ok) onLoggedIn()
    }

    var signerLoginComplete by remember { mutableStateOf(false) }
    if (signerLoginComplete) {
        LaunchedEffect(Unit) {
            signerLoginComplete = false
            onLoggedIn()
        }
    }

    val signerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val selectedPkg = pendingSelectedSignerPackage
        pendingSelectedSignerPackage = null
        val data = activityResult.data
        if (activityResult.resultCode != Activity.RESULT_OK) {
            val signerErr = data?.getStringExtra("error")?.trim()?.takeIf { it.isNotEmpty() }
            if (signerErr != null) {
                authViewModel.setError(signerErr)
            }
            return@rememberLauncherForActivityResult
        }
        val rawResult = RemoteSignerBridge.extractLoginResult(data) ?: run {
            authViewModel.setError("Signer returned no public key")
            return@rememberLauncherForActivityResult
        }
        val pkg = RemoteSignerBridge.resolveSignedPackage(
            returnedPackage = data?.getStringExtra("package"),
            selectedPackage = selectedPkg,
            context = context
        )
        val pubkeyHex = if (rawResult.startsWith("npub1")) {
            try { Nip19.npubDecode(rawResult).toHex() } catch (_: Exception) {
                authViewModel.setError("Signer returned invalid public key format")
                return@rememberLauncherForActivityResult
            }
        } else if (rawResult.length == 64 && rawResult.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            rawResult.lowercase()
        } else {
            authViewModel.setError("Signer returned invalid public key format")
            return@rememberLauncherForActivityResult
        }
        val signedEventJson = data?.getStringExtra("event")?.trim()
        if (!signedEventJson.isNullOrEmpty()) {
            val ev = runCatching { com.wisp.app.nostr.NostrEvent.fromJson(signedEventJson) }.getOrNull()
            if (ev == null || !ev.pubkey.equals(pubkeyHex, ignoreCase = true) || !ev.verifySignature()) {
                authViewModel.setError("Signer returned invalid event signature")
                return@rememberLauncherForActivityResult
            }
        }
        authViewModel.loginWithSigner(pubkeyHex, pkg)
        signerLoginComplete = true
    }

    fun launchInstalledSigner(signerApp: InstalledSignerApp) {
        when (signerApp.protocol) {
            ExternalSignerProtocol.NIP55 -> {
                pendingSelectedSignerPackage = signerApp.packageName
                signerLauncher.launch(
                    RemoteSignerBridge.buildGetPublicKeyIntent(packageName = signerApp.packageName)
                )
            }
            ExternalSignerProtocol.NIP46 -> {
                pendingNip46App = signerApp
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isCreating) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_nostr_ostrich),
                contentDescription = stringResource(R.string.cd_nostr_logo),
                tint = Color.Unspecified,
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.nostr_sheet_title),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.W600
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.nostr_sheet_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(20.dp))

            if (pendingNcryptsec != null) {
                Text(
                    text = "This is an encrypted key backup. Enter its passphrase to unlock it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Backup passphrase") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { passphrase = ""; authViewModel.clearPendingNcryptsec() },
                        enabled = !isUnlocking,
                        modifier = Modifier.weight(1f)
                    ) { Text("Back") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (isUnlocking) return@Button
                            isUnlocking = true
                            scope.launch {
                                val ok = authViewModel.completeNcryptsecLogin(passphrase)
                                isUnlocking = false
                                if (ok) {
                                    passphrase = ""
                                    onLoggedIn()
                                }
                            }
                        },
                        enabled = passphrase.isNotBlank() && !isUnlocking,
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        if (isUnlocking) {
                            CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                        } else Text("Unlock")
                    }
                }
            } else OutlinedTextField(
                value = nsecInput,
                onValueChange = { authViewModel.updateNsecInput(it) },
                label = { Text("nsec, npub, bunker://, phrase, or ncryptsec") },
                singleLine = false,
                maxLines = 3,
                visualTransformation = if (nsecVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    Row {
                        IconButton(onClick = { nsecVisible = !nsecVisible }) {
                            Icon(
                                imageVector = if (nsecVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (nsecVisible) stringResource(R.string.auth_hide_key) else stringResource(R.string.auth_show_key)
                            )
                        }
                        IconButton(onClick = onScanQr) {
                            Icon(
                                imageVector = Icons.Outlined.QrCodeScanner,
                                contentDescription = "Scan QR code"
                            )
                        }
                    }
                },
                enabled = !isCreating,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            if (pendingNcryptsec == null) {
                Button(
                    onClick = {
                        if (authViewModel.logIn()) onLoggedIn()
                    },
                    enabled = nsecInput.isNotBlank() && !isCreating && bunkerStatus == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    if (bunkerStatus != null && !showBunkerDialog && pendingNip46App == null) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(bunkerStatus ?: stringResource(R.string.auth_bunker_connecting))
                    } else {
                        Text(stringResource(R.string.auth_log_in))
                    }
                }
            }

            if (signerAvailable) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        if (availableSigners.size == 1) {
                            launchInstalledSigner(availableSigners[0])
                        } else {
                            showSignerPicker = true
                        }
                    },
                    enabled = !isCreating && bunkerStatus == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    val label = if (availableSigners.size == 1) {
                        stringResource(R.string.auth_login_with_specific_signer, availableSigners[0].label)
                    } else {
                        stringResource(R.string.auth_login_with_signer)
                    }
                    Text(label)
                }
            }

            if (pendingNcryptsec == null) {
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = { showBunkerDialog = true },
                    enabled = !isCreating && bunkerStatus == null
                ) {
                    Text(
                        text = stringResource(R.string.auth_show_pairing_qr),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                TextButton(
                    onClick = {
                        val activity = context as? ComponentActivity ?: return@TextButton
                        scope.launch {
                            val saved = NostrCredentialSaver.loadSavedNsec(activity)
                            if (!saved.isNullOrBlank()) {
                                authViewModel.updateNsecInput(saved)
                            }
                        }
                    },
                    enabled = !isCreating && bunkerStatus == null
                ) {
                    Text(
                        text = "Load key from password manager",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (showSignerPicker) {
                SignerPickerDialog(
                    signers = availableSigners,
                    onSelect = { signerApp ->
                        showSignerPicker = false
                        launchInstalledSigner(signerApp)
                    },
                    onDismiss = { showSignerPicker = false }
                )
            }

            pendingNip46App?.let { targetApp ->
                AppNostrConnectDialog(
                    signerApp = targetApp,
                    viewModel = authViewModel,
                    onConnected = {
                        pendingNip46App = null
                        onLoggedIn()
                    },
                    onDismiss = {
                        pendingNip46App = null
                        authViewModel.clearPendingBunkerUri()
                    }
                )
            }

            if (showBunkerDialog) {
                BunkerLoginDialog(
                    viewModel = authViewModel,
                    onConnected = {
                        showBunkerDialog = false
                        onLoggedIn()
                    },
                    onDismiss = {
                        showBunkerDialog = false
                        authViewModel.clearPendingBunkerUri()
                    }
                )
            }

            pendingNip46AuthUrl?.let { authUrl ->
                Nip46AuthUrlDialog(authUrl = authUrl)
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Spacer(Modifier.height(20.dp))

            OutlinedButton(
                onClick = {
                    if (isCreating) return@OutlinedButton
                    scope.launch {
                        isCreating = true
                        try {
                            if (authViewModel.signUp()) {
                                onAccountCreated()
                            }
                        } finally {
                            isCreating = false
                        }
                    }
                },
                enabled = !isCreating,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp)
            ) {
                Text(
                    if (isCreating) stringResource(R.string.nostr_sheet_creating)
                    else stringResource(R.string.nostr_sheet_create)
                )
            }

            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun OnlineCard(metrics: LiveMetrics) {
    Spacer(Modifier.height(16.dp))
    Card(shape = RoundedCornerShape(24.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF4CAF50))
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.splash_people_online, metrics.online),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
