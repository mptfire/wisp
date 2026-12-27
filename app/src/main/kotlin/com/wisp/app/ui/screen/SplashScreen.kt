package com.wisp.app.ui.screen

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wisp.app.R
import com.wisp.app.auth.NostrCredentialSaver
import com.wisp.app.nostr.ExternalSignerProtocol
import com.wisp.app.nostr.InstalledSignerApp
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip46AuthBridge
import com.wisp.app.nostr.RemoteSignerBridge
import com.wisp.app.nostr.toHex
import com.wisp.app.ui.component.AppNostrConnectDialog
import com.wisp.app.ui.component.BunkerLoginDialog
import com.wisp.app.ui.component.LiveBlockHeightClock
import com.wisp.app.ui.component.Nip46AuthUrlDialog
import com.wisp.app.ui.component.QrScanner
import com.wisp.app.ui.component.SignerPickerDialog
import com.wisp.app.ui.component.TorCornerButton
import com.wisp.app.viewmodel.AuthViewModel
import kotlinx.coroutines.launch

@Composable
fun SplashScreen(
    authViewModel: AuthViewModel,
    onAccountCreated: () -> Unit,
    onLoggedIn: () -> Unit,
    onCancel: (() -> Unit)? = null,
    startOnSignIn: Boolean = false,
    onToggleTor: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var availableSigners by remember {
        mutableStateOf(RemoteSignerBridge.listAvailableSigners(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                availableSigners = RemoteSignerBridge.listAvailableSigners(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showNostrSheet by remember { mutableStateOf(startOnSignIn) }
    var showQrScanner by remember { mutableStateOf(false) }
    var showSignerPicker by remember { mutableStateOf(false) }
    var pendingSelectedSignerPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingNip46App by remember { mutableStateOf<InstalledSignerApp?>(null) }
    var isCreatingAccount by remember { mutableStateOf(false) }

    val error by authViewModel.error.collectAsState()
    val pendingNip46AuthUrl by Nip46AuthBridge.pendingAuthUrl.collectAsState()

    var signerLoginComplete by remember { mutableStateOf(false) }
    LaunchedEffect(signerLoginComplete) {
        if (signerLoginComplete) {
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
            try {
                Nip19.npubDecode(rawResult).toHex()
            } catch (_: Exception) {
                authViewModel.setError("Signer returned invalid public key format")
                return@rememberLauncherForActivityResult
            }
        } else if (rawResult.length == 64 && rawResult.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            rawResult.lowercase()
        } else {
            authViewModel.setError("Signer returned invalid public key format")
            return@rememberLauncherForActivityResult
        }
        if (!RemoteSignerBridge.isValidOptionalLoginEvent(data?.getStringExtra("event"), pubkeyHex)) {
            authViewModel.setError("Signer returned invalid event signature")
            return@rememberLauncherForActivityResult
        }
        authViewModel.loginWithSigner(pubkeyHex, pkg)
        signerLoginComplete = true
    }

    val launchInstalledSigner: (InstalledSignerApp) -> Unit = { signerApp ->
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0A0A0D),
                        Color(0xFF14151C),
                        Color(0xFF0A0A0D)
                    )
                )
            )
    ) {
        if (onCancel != null) {
            Text(
                text = "Cancel",
                style = MaterialTheme.typography.labelLarge,
                color = Color.Black,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 16.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.92f))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }

        LiveBlockHeightClock(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 14.dp)
        )

        TorCornerButton(
            onToggle = onToggleTor,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(8.dp)
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 40.dp, start = 28.dp, end = 28.dp)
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
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0x33FF9800),
                                    Color.Black.copy(alpha = 0.4f),
                                    Color.Transparent
                                ),
                                radius = size.minDimension * 0.75f
                            ),
                            radius = size.minDimension * 0.75f
                        )
                    }
            )
            Text(
                text = "fire wisp",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.W500
                ),
                color = Color.White
            )

            Spacer(Modifier.height(28.dp))

            val (featuredSigners, otherSigners) = remember(availableSigners) {
                partitionSplashSigners(availableSigners)
            }
            featuredSigners.forEach { signerApp ->
                val appIconBitmap = remember(signerApp.packageName) {
                    runCatching {
                        context.packageManager.getApplicationIcon(signerApp.packageName)
                            .toBitmap(width = 72, height = 72)
                            .asImageBitmap()
                    }.getOrNull()
                }
                Button(
                    onClick = { launchInstalledSigner(signerApp) },
                    enabled = !isCreatingAccount,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1A1B24),
                        contentColor = Color(0xFFF4F1EA)
                    ),
                    border = BorderStroke(1.dp, Color(0xFF2E3140))
                ) {
                    if (appIconBitmap != null) {
                        Image(
                            bitmap = appIconBitmap,
                            contentDescription = null,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(RoundedCornerShape(5.dp))
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Key,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.auth_login_with_specific_signer, signerApp.label),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp
                        )
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
            if (otherSigners.isNotEmpty()) {
                TextButton(
                    onClick = { showSignerPicker = true },
                    enabled = !isCreatingAccount
                ) {
                    Text(
                        text = "Other signer apps (${otherSigners.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFB8B5AD)
                    )
                }
                Spacer(Modifier.height(6.dp))
            }

            Button(
                onClick = { showNostrSheet = true },
                enabled = !isCreatingAccount,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1A1B24),
                    contentColor = Color(0xFFF4F1EA)
                ),
                border = BorderStroke(1.dp, Color(0xFF2E3140))
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_nostr_ostrich),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Sign in with Key / Bunker",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp
                    )
                )
            }

            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    if (isCreatingAccount) return@OutlinedButton
                    scope.launch {
                        isCreatingAccount = true
                        try {
                            if (authViewModel.signUp()) {
                                onAccountCreated()
                            }
                        } finally {
                            isCreatingAccount = false
                        }
                    }
                },
                enabled = !isCreatingAccount,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, Color(0xFF3A3D4D)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = Color(0xFFE0DDD5)
                )
            ) {
                if (isCreatingAccount) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFFFF9800)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.nostr_sheet_creating))
                } else {
                    Text(
                        text = stringResource(R.string.splash_create_account),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp
                        )
                    )
                }
            }

            if (!showNostrSheet) {
                error?.let { msg ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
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

    pendingNip46AuthUrl?.let { authUrl ->
        Nip46AuthUrlDialog(authUrl = authUrl)
    }

    if (showNostrSheet) {
        NostrLoginSheet(
            authViewModel = authViewModel,
            availableSigners = availableSigners,
            onLaunchSigner = launchInstalledSigner,
            onShowSignerPicker = { showSignerPicker = true },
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
                    .background(Color.Black)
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
    availableSigners: List<InstalledSignerApp>,
    onLaunchSigner: (InstalledSignerApp) -> Unit,
    onShowSignerPicker: () -> Unit,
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
    var passphrase by remember { mutableStateOf("") }
    var isUnlocking by remember { mutableStateOf(false) }
    var nsecVisible by remember { mutableStateOf(false) }
    var isCreating by remember { mutableStateOf(false) }
    var showBunkerDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pendingBunkerUri) {
        val uri = pendingBunkerUri ?: return@LaunchedEffect
        val ok = authViewModel.connectWithBunkerUri(uri)
        if (ok) onLoggedIn()
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isCreating) onDismiss() },
        sheetState = sheetState,
        properties = androidx.compose.material3.ModalBottomSheetProperties(
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn
        )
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
                    androidx.compose.foundation.layout.Row {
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
                    if (bunkerStatus != null && !showBunkerDialog) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(bunkerStatus ?: stringResource(R.string.auth_bunker_connecting))
                    } else {
                        Text(stringResource(R.string.auth_log_in))
                    }
                }
            }

            if (availableSigners.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        if (availableSigners.size == 1) {
                            onLaunchSigner(availableSigners[0])
                        } else {
                            onShowSignerPicker()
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

internal fun partitionSplashSigners(
    availableSigners: List<InstalledSignerApp>
): Pair<List<InstalledSignerApp>, List<InstalledSignerApp>> {
    if (availableSigners.isEmpty()) return emptyList<InstalledSignerApp>() to emptyList()
    val isAmber = { app: InstalledSignerApp ->
        app.packageName == "com.greenart7c3.nostrsigner" ||
            app.label.contains("amber", ignoreCase = true)
    }
    val isNip46Primary = { app: InstalledSignerApp ->
        app.packageName == "com.vitorpamplona.amethyst" ||
            app.protocol == ExternalSignerProtocol.NIP46
    }
    val priorityFeatured = buildList {
        availableSigners.firstOrNull(isAmber)?.let { add(it) }
        availableSigners.firstOrNull { isNip46Primary(it) && it !in this }?.let { add(it) }
    }
    val featured = priorityFeatured.ifEmpty { availableSigners.take(2) }
    val featuredPackages = featured.mapTo(HashSet()) { it.packageName }
    val others = availableSigners.filter { it.packageName !in featuredPackages }
    return featured to others
}
