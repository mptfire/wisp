package com.wisp.app.ui.screen

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.wisp.app.R
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.repo.scruple.ScrupleRestoreState
import com.wisp.app.repo.scruple.ScrupleTxKind
import com.wisp.app.repo.scruple.formatFederationHost
import com.wisp.app.repo.scruple.formatGrains
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.ui.component.QrCodeDecoder
import com.wisp.app.ui.component.QrScanner
import com.wisp.app.ui.component.SecureWhileVisible
import com.wisp.app.ui.component.generateQrBitmap
import com.wisp.app.viewmodel.ScrupleTipManager
import com.wisp.app.viewmodel.ScrupleTipReceiver
import com.wisp.app.viewmodel.ScrupleWalletController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ScrupleAccent = Color(0xFF059669)
private val ScrupleWarnAmber = Color(0xFFB45309)
private val ScrupleErrRed = Color(0xFFDC2626)

@Composable
fun ScrupleWalletTabContent(
    scrupleRepo: ScrupleRepository,
    scrupleTipManager: ScrupleTipManager,
    scrupleTipReceiver: ScrupleTipReceiver? = null,
    eventRepo: EventRepository,
    relayPool: RelayPool,
    userPubkey: String?,
    signer: NostrSigner?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val controller = remember(scrupleRepo, relayPool, eventRepo, scrupleTipReceiver, userPubkey) {
        ScrupleWalletController(
            context.applicationContext,
            scrupleRepo,
            relayPool,
            eventRepo,
            scrupleTipReceiver
        ) { userPubkey }
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    val ui by controller.uiState.collectAsState()
    val walletExists by scrupleRepo.walletExists.collectAsState()
    val isConnected by scrupleRepo.isConnected.collectAsState()
    val snapshot by scrupleRepo.snapshot.collectAsState()
    val transactions by scrupleRepo.transactions.collectAsState()
    val outboxTokens by scrupleRepo.outboxTokens.collectAsState()
    val torActive by HttpClientFactory.isTorActiveFlow.collectAsState()

    var showDepositDialog by remember { mutableStateOf(false) }
    var showWithdrawDialog by remember { mutableStateOf(false) }
    var showSendDialog by remember { mutableStateOf(false) }
    var showReceiveDialog by remember { mutableStateOf(false) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showAddFedDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showTipDialog by remember { mutableStateOf(false) }
    var prefillWithdrawAddress by remember { mutableStateOf("") }
    var prefillTipRecipient by remember { mutableStateOf("") }
    var prefillReceiveToken by remember { mutableStateOf("") }

    LaunchedEffect(walletExists, userPubkey, signer) {
        controller.refreshUiPrefs()
        if (walletExists) {
            controller.openExistingIfPresent()
        } else {
            controller.probeRelayBackupAvailability(signer)
        }
    }

    fun copyToClipboard(label: String, text: String, sensitive: Boolean = false) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    val totalGrains = snapshot?.totalUnspent?.value ?: 0L
    val scrollState = rememberScrollState()

    LaunchedEffect(ui.activeQuote?.quoteId, ui.lastBearerToken) {
        if (ui.activeQuote != null || ui.lastBearerToken != null) {
            scrollState.animateScrollTo(0)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Fail-closed Tor notice
        if (torActive) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ScrupleWarnAmber.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Warning,
                        contentDescription = null,
                        tint = ScrupleWarnAmber,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Tor is active — Scruple eCash mint requests are paused to prevent clearnet IP leaks (SDK does not yet support SOCKS5).",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrupleWarnAmber
                    )
                }
            }
        }

        // Live progress indicator so the user always sees what refresh/sync is doing
        if (ui.busy && !ui.busyMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = ScrupleAccent
                    )
                    Text(
                        text = ui.busyMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Error / Status feedback banner
        val banner = ui.error ?: ui.statusMessage
        if (banner != null) {
            val isErr = ui.error != null
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isErr) ScrupleErrRed.copy(alpha = 0.14f) else ScrupleAccent.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isErr) ScrupleErrRed else ScrupleAccent,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { controller.clearBanner() }) {
                        Text("OK")
                    }
                }
            }
        }

        if (!walletExists) {
            // Opt-in onboarding card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_scruple_logo),
                            contentDescription = null,
                            tint = Color.Unspecified,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "Scruple eCash (SIP-0002)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Post-quantum federated eCash wallet (SQIsign Round-3 L1) with offline-claimable Nostr tips (kind:9322) and hardware-Keystore-encrypted local storage. Strictly opt-in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { controller.createWallet(signer) },
                        enabled = !ui.busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = ScrupleAccent, contentColor = Color.White)
                    ) {
                        if (ui.busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Create Scruple eCash Wallet", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { showRestoreDialog = true },
                        enabled = !ui.busy && !torActive,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Restore from 24-Word Phrase / Relay Backup")
                    }
                    if (ui.relayBackupProbeRunning) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Checking relays for an encrypted Scruple backup…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (ui.relayBackupFoundAtSec != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ScrupleAccent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, ScrupleAccent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Encrypted backup found on relays",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Saved ${formatScrupleRelativeTime(ui.relayBackupFoundAtSec!!)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(
                                    onClick = {
                                        showRestoreDialog = true
                                        if (signer != null) controller.searchRelayBackup(signer)
                                    },
                                    enabled = !ui.busy && !torActive && signer != null,
                                    colors = ButtonDefaults.buttonColors(containerColor = ScrupleAccent, contentColor = Color.White)
                                ) {
                                    Text("Restore")
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Balance hero card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_scruple_logo),
                                contentDescription = null,
                                tint = Color.Unspecified,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "Scruple eCash · Mainnet",
                                style = MaterialTheme.typography.labelMedium,
                                color = ScrupleAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        IconButton(
                            onClick = { controller.checkPendingDeposits() },
                            enabled = !ui.busy && !torActive,
                            modifier = Modifier.size(32.dp)
                        ) {
                            if (ui.busy) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh balance", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { controller.toggleUnit() }
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = ui.unit.formatAmount(totalGrains),
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${ui.unit.label(totalGrains)} (tap to switch unit)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ScrupleActionTile(
                            label = "Deposit",
                            icon = Icons.Default.ArrowDownward,
                            enabled = isConnected && !torActive && !ui.busy,
                            modifier = Modifier.weight(1f),
                            onClick = { showDepositDialog = true }
                        )
                        ScrupleActionTile(
                            label = "Withdraw",
                            icon = Icons.Default.ArrowUpward,
                            enabled = isConnected && !torActive && !ui.busy,
                            modifier = Modifier.weight(1f),
                            onClick = { showWithdrawDialog = true }
                        )
                        ScrupleActionTile(
                            label = "Send",
                            icon = Icons.Default.ArrowOutward,
                            enabled = isConnected && !torActive && !ui.busy,
                            modifier = Modifier.weight(1f),
                            onClick = { showSendDialog = true }
                        )
                        ScrupleActionTile(
                            label = "Receive",
                            icon = Icons.Default.CloudDownload,
                            enabled = isConnected && !torActive && !ui.busy,
                            modifier = Modifier.weight(1f),
                            onClick = { showReceiveDialog = true }
                        )
                    }
                }
            }

            // Active L1 deposit quote QR card
            ui.activeQuote?.let { quote ->
                val qrBmp = remember(quote.address) {
                    runCatching { generateQrBitmap(quote.address, size = 420) }.getOrNull()
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "L1 Deposit Address (${formatGrains(quote.amount.value)})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (qrBmp != null) {
                            Image(
                                bitmap = qrBmp.asImageBitmap(),
                                contentDescription = "Deposit QR",
                                modifier = Modifier.size(180.dp).clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Text(
                            text = quote.address,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        ui.quoteStatus?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = ScrupleAccent)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { copyToClipboard("Deposit address", quote.address) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy")
                            }
                            TextButton(onClick = { controller.dismissActiveQuote() }) {
                                Text("Close")
                            }
                        }
                    }
                }
            }

            // Created bearer token QR card (intentionally allows screenshots/sharing so users can hand off tokens)
            ui.lastBearerToken?.let { token ->
                var isReclaiming by remember(token) { mutableStateOf(false) }
                var tokenSaved by remember(token) { mutableStateOf(false) }
                var confirmDismissToken by remember(token) { mutableStateOf(false) }
                val qrBmp = remember(token) {
                    runCatching { generateQrBitmap(token, size = 420) }.getOrNull()
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Bearer eCash Token", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Grains are now held inside this bearer token. Copy, share, or screenshot it before closing, or tap Reclaim to put them back in your wallet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (qrBmp != null) {
                            Image(
                                bitmap = qrBmp.asImageBitmap(),
                                contentDescription = "Token QR",
                                modifier = Modifier.size(180.dp).clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Text(
                            text = token,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    copyToClipboard("Scruple token", token, sensitive = true)
                                    tokenSaved = true
                                },
                                enabled = !isReclaiming,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = ScrupleAccent, contentColor = Color.White)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, token)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share Scruple eCash Token"))
                                    tokenSaved = true
                                },
                                enabled = !isReclaiming,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share", maxLines = 1)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    isReclaiming = true
                                    controller.receiveBearerToken(
                                        rawText = token,
                                        onSuccess = {
                                            isReclaiming = false
                                            controller.clearBearerToken()
                                        },
                                        onError = {
                                            isReclaiming = false
                                        }
                                    )
                                },
                                enabled = !isReclaiming && !torActive && !ui.busy
                            ) {
                                if (isReclaiming) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = ScrupleAccent
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (isReclaiming) "Reclaiming…" else "Reclaim")
                            }
                            TextButton(
                                onClick = {
                                    if (tokenSaved) {
                                        controller.clearBearerToken()
                                    } else {
                                        confirmDismissToken = true
                                    }
                                },
                                enabled = !isReclaiming
                            ) { Text("Done") }
                        }
                    }
                }

                if (confirmDismissToken) {
                    AlertDialog(
                        onDismissRequest = { confirmDismissToken = false },
                        title = { Text("Close Bearer Token Card?") },
                        text = {
                            Text("This token stays saved in your encrypted Outbox below until claimed or reclaimed.")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmDismissToken = false
                                    controller.clearBearerToken()
                                }
                            ) { Text("Close Card") }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDismissToken = false }) { Text("Keep Open") }
                        }
                    )
                }
            }

            // Encrypted outbox of created bearer tokens (recoverable even after closing the QR card)
            if (outboxTokens.isNotEmpty()) {
                var pendingDismissOutbox by remember { mutableStateOf<com.wisp.app.repo.scruple.ScrupleOutboxToken?>(null) }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Created Bearer Tokens (${outboxTokens.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Saved locally in your encrypted outbox so you can share, re-copy, or reclaim unclaimed tokens.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        outboxTokens.take(10).forEachIndexed { idx, entry ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = formatGrains(entry.amountGrains),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = buildString {
                                            append(formatScrupleRelativeTime(entry.createdAtSec))
                                            if (entry.memo.isNotBlank()) append(" · ${entry.memo}")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = { controller.showOutboxToken(entry.token) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) { Text("QR / Copy") }
                                TextButton(
                                    onClick = { controller.receiveBearerToken(entry.token) },
                                    enabled = !ui.busy && !torActive && isConnected,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) { Text("Reclaim") }
                                IconButton(
                                    onClick = { pendingDismissOutbox = entry },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Remove from outbox",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                pendingDismissOutbox?.let { doomed ->
                    AlertDialog(
                        onDismissRequest = { pendingDismissOutbox = null },
                        title = { Text("Remove Token From Outbox?") },
                        text = {
                            Text("Remove this ${formatGrains(doomed.amountGrains)} bearer token from your local outbox? Only remove it if the recipient has already claimed it or you copied it elsewhere.")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    controller.dismissOutboxToken(doomed.id)
                                    pendingDismissOutbox = null
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = ScrupleErrRed)
                            ) { Text("Remove") }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingDismissOutbox = null }) { Text("Cancel") }
                        }
                    )
                }
            }

            if (ui.unclaimedTipCount > 0) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ScrupleAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, ScrupleAccent.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_scruple_symbol),
                            contentDescription = null,
                            tint = ScrupleAccent,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${ui.unclaimedTipCount} unclaimed Scruple tip${if (ui.unclaimedTipCount == 1) "" else "s"}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (torActive) {
                                    "${formatGrains(ui.unclaimedTipGrains)} waiting — pause Tor to claim"
                                } else {
                                    "${formatGrains(ui.unclaimedTipGrains)} ready to claim into your wallet"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!torActive) {
                            Button(
                                onClick = { controller.claimUnclaimedTips() },
                                enabled = !ui.busy && isConnected,
                                colors = ButtonDefaults.buttonColors(containerColor = ScrupleAccent, contentColor = Color.White)
                            ) {
                                Text("Claim")
                            }
                        }
                    }
                }
            }

            // Scruple Tips (kind:10022 + send kind:9322) card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scruple Tips (kind:10022 / kind:9322)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (ui.tipConfigPublished) {
                            "Tip settings advertised on Nostr relays. Incoming kind:9322 tips auto-claim when Tor is off."
                        } else {
                            "Publish your SQIsign tip key (kind:10022) so other Nostr users can tip you offline."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { controller.publishTipConfig(signer) },
                            enabled = signer != null && isConnected && !ui.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (ui.tipConfigPublished) "Re-publish 10022" else "Publish 10022", maxLines = 1)
                        }
                        Button(
                            onClick = { showTipDialog = true },
                            enabled = signer != null && isConnected && !torActive && !ui.busy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = ScrupleAccent, contentColor = Color.White)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_scruple_symbol),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Send Tip")
                        }
                    }
                }
            }

            // Federations section
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Federations (${snapshot?.federations?.size ?: 0})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { showAddFedDialog = true },
                            enabled = isConnected && !torActive && !ui.busy
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Join")
                        }
                    }
                    val feds = snapshot?.federations.orEmpty()
                    if (feds.isEmpty()) {
                        Text(
                            text = "No federations joined yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        feds.forEach { fed ->
                            val bal = scrupleRepo.balanceForFederation(fed.federationId)
                            val host = formatFederationHost(fed.guardianUrls.firstOrNull()) ?: fed.federationId.take(16)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(host, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                Text(formatGrains(bal), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // Backup & Recovery section
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Backup & Security", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { controller.revealMnemonic() },
                            enabled = isConnected && !ui.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("24-Word Seed", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { controller.backupMnemonicToRelays(signer) },
                            enabled = signer != null && isConnected && !ui.relayBackupBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Relay Backup", maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { showRestoreDialog = true },
                            enabled = !torActive && !ui.busy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Restore / Rescan") }
                        TextButton(
                            onClick = { showDeleteConfirm = true },
                            enabled = !ui.busy,
                            colors = ButtonDefaults.textButtonColors(contentColor = ScrupleErrRed),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete Wallet")
                        }
                    }
                }
            }

            // Recent activity
            if (transactions.isNotEmpty()) {
                var showAllActivity by remember { mutableStateOf(false) }
                val profileVer by eventRepo.profileVersion.collectAsState()
                val visibleTxs = if (showAllActivity) transactions else transactions.take(30)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Recent Activity (${transactions.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (transactions.size > 30) {
                                TextButton(onClick = { showAllActivity = !showAllActivity }) {
                                    Text(if (showAllActivity) "Show less" else "Show all")
                                }
                            }
                        }
                        visibleTxs.forEachIndexed { idx, tx ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            val counterpartyProfile = remember(tx.counterpartyPubkey, profileVer) {
                                tx.counterpartyPubkey?.let { eventRepo.getProfileData(it) }
                            }
                            val counterpartyName = counterpartyProfile?.displayString
                                ?: tx.counterpartyPubkey?.let { "${it.take(10)}…" }
                            val titleText = when (tx.kind) {
                                ScrupleTxKind.DEPOSIT -> "L1 Deposit"
                                ScrupleTxKind.WITHDRAW -> "L1 Withdraw"
                                ScrupleTxKind.SENT -> "Bearer Token Created"
                                ScrupleTxKind.RECEIVED -> "Received Token"
                                ScrupleTxKind.TIP_SENT -> counterpartyName ?: "Tip sent"
                                ScrupleTxKind.TIP_RECEIVED -> counterpartyName ?: "Tip received"
                                ScrupleTxKind.RESTORED -> "Restored Note"
                            }
                            val kindLabel = when (tx.kind) {
                                ScrupleTxKind.TIP_SENT -> "Tip sent"
                                ScrupleTxKind.TIP_RECEIVED -> "Tip received"
                                ScrupleTxKind.DEPOSIT -> "L1 deposit"
                                ScrupleTxKind.WITHDRAW -> "Withdrawal"
                                ScrupleTxKind.SENT -> "Carved into scashA… token"
                                ScrupleTxKind.RECEIVED -> "Bearer token claimed"
                                ScrupleTxKind.RESTORED -> tx.memo.ifBlank { "Restored from mint" }
                            }
                            val relTime = if (tx.timestampSec > 0L) formatScrupleRelativeTime(tx.timestampSec) else null
                            val subtitleText = buildString {
                                append(kindLabel)
                                if (relTime != null) append(" · $relTime")
                                if (tx.kind != ScrupleTxKind.RESTORED && tx.memo.isNotBlank()) {
                                    append(" · ${tx.memo}")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (tx.counterpartyPubkey != null) {
                                    ProfilePicture(url = counterpartyProfile?.picture, size = 34)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = titleText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val prefix = if (tx.kind.incoming) "+" else "-"
                                Text(
                                    text = "$prefix${formatGrains(tx.amountGrains)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (tx.kind.incoming) ScrupleAccent else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 24-Word Seed Dialog (protected with FLAG_SECURE on both dialog & activity windows)
    ui.revealedMnemonic?.let { phrase ->
        AlertDialog(
            onDismissRequest = { controller.dismissMnemonic(acknowledged = false) },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            icon = { Icon(Icons.Outlined.Lock, contentDescription = null, tint = ScrupleAccent) },
            title = { Text("24-Word Scruple Recovery Phrase") },
            text = {
                SecureWhileVisible()
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Write these 24 words down offline. Screenshots are blocked on this dialog.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = phrase,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { controller.dismissMnemonic(acknowledged = true) }) {
                    Text("I Saved It")
                }
            },
            dismissButton = {
                TextButton(onClick = { copyToClipboard("Recovery phrase", phrase, sensitive = true) }) {
                    Text("Copy")
                }
            }
        )
    }

    if (showDepositDialog) {
        var amountStr by remember { mutableStateOf("10000") }
        var isRequesting by remember { mutableStateOf(false) }
        var depositError by remember { mutableStateOf<String?>(null) }
        val amt = amountStr.toLongOrNull() ?: 0L
        AlertDialog(
            onDismissRequest = { if (!isRequesting) showDepositDialog = false },
            title = { Text("Deposit XSL → eCash") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = {
                            amountStr = it.filter { ch -> ch.isDigit() }
                            depositError = null
                        },
                        enabled = !isRequesting,
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isRequesting) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Requesting L1 deposit address…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    depositError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = ScrupleErrRed)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isRequesting = true
                        depositError = null
                        controller.requestDeposit(
                            amountGrains = amt,
                            onSuccess = {
                                isRequesting = false
                                showDepositDialog = false
                            },
                            onError = { err ->
                                isRequesting = false
                                depositError = err
                            }
                        )
                    },
                    enabled = amt > 0L && !isRequesting
                ) { Text(if (isRequesting) "Requesting…" else "Get Address") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDepositDialog = false },
                    enabled = !isRequesting
                ) { Text("Cancel") }
            }
        )
    }

    if (showWithdrawDialog) {
        var address by remember(prefillWithdrawAddress) { mutableStateOf(prefillWithdrawAddress) }
        var amountStr by remember { mutableStateOf("") }
        var isWithdrawing by remember { mutableStateOf(false) }
        var withdrawError by remember { mutableStateOf<String?>(null) }
        var showAddressScanner by remember { mutableStateOf(false) }
        val amt = amountStr.toLongOrNull() ?: 0L
        val exceedsBalance = amt > totalGrains
        AlertDialog(
            onDismissRequest = {
                if (!isWithdrawing) {
                    prefillWithdrawAddress = ""
                    showWithdrawDialog = false
                }
            },
            title = { Text("Withdraw eCash → L1 XSL") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Available: ${formatGrains(totalGrains)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = address,
                        onValueChange = {
                            address = it
                            withdrawError = null
                        },
                        enabled = !isWithdrawing,
                        label = { Text("Scruple L1 Address (xsl1…)") },
                        trailingIcon = {
                            IconButton(
                                onClick = { showAddressScanner = true },
                                enabled = !isWithdrawing
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.QrCodeScanner,
                                    contentDescription = "Scan L1 address QR",
                                    tint = ScrupleAccent
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = {
                            amountStr = it.filter { ch -> ch.isDigit() }
                            withdrawError = null
                        },
                        enabled = !isWithdrawing,
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (exceedsBalance) {
                        Text(
                            text = "Amount exceeds available balance (${formatGrains(totalGrains)}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScrupleErrRed
                        )
                    }
                    if (isWithdrawing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Submitting L1 withdrawal…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    withdrawError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = ScrupleErrRed)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isWithdrawing = true
                        withdrawError = null
                        controller.withdrawToL1(
                            address = address,
                            amountGrains = amt,
                            onSuccess = {
                                isWithdrawing = false
                                prefillWithdrawAddress = ""
                                showWithdrawDialog = false
                            },
                            onError = { err ->
                                isWithdrawing = false
                                withdrawError = err
                            }
                        )
                    },
                    enabled = address.isNotBlank() && amt > 0L && !exceedsBalance && !isWithdrawing
                ) { Text(if (isWithdrawing) "Withdrawing…" else "Withdraw") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        prefillWithdrawAddress = ""
                        showWithdrawDialog = false
                    },
                    enabled = !isWithdrawing
                ) { Text("Cancel") }
            }
        )

        if (showAddressScanner) {
            Dialog(onDismissRequest = { showAddressScanner = false }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Scan Scruple L1 Address QR",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(12.dp))
                        QrScanner(
                            onResult = { raw ->
                                showAddressScanner = false
                                val cleaned = raw.trim()
                                    .removePrefix("scruple:")
                                    .removePrefix("SCRUPLE:")
                                    .removePrefix("xsl:")
                                    .removePrefix("XSL:")
                                    .substringBefore("?")
                                    .trim()
                                address = cleaned
                                withdrawError = if (scrupleRepo.isValidL1Address(cleaned)) null
                                else "Scanned QR is not a valid Scruple L1 address (xsl1…)."
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp),
                            promptText = "Point camera at an xsl1… L1 address QR code"
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { showAddressScanner = false }) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }

    if (showSendDialog) {
        var amountStr by remember { mutableStateOf("") }
        var memo by remember { mutableStateOf("") }
        var isSending by remember { mutableStateOf(false) }
        var sendError by remember { mutableStateOf<String?>(null) }
        var showSendQrScanner by remember { mutableStateOf(false) }
        val amt = amountStr.toLongOrNull() ?: 0L
        val exceedsBalance = amt > totalGrains
        AlertDialog(
            onDismissRequest = { if (!isSending) showSendDialog = false },
            title = { Text("Send Bearer Token (scashA…)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Available: ${formatGrains(totalGrains)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { showSendQrScanner = true },
                        enabled = !isSending,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Scan QR (npub tip / xsl1… withdraw)")
                    }
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = {
                            amountStr = it.filter { ch -> ch.isDigit() }
                            sendError = null
                        },
                        enabled = !isSending,
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = memo,
                        onValueChange = { memo = it },
                        enabled = !isSending,
                        label = { Text("Memo (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (exceedsBalance) {
                        Text(
                            text = "Amount exceeds available balance (${formatGrains(totalGrains)}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScrupleErrRed
                        )
                    }
                    if (isSending) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Signing & swapping with federation (can take up to 60s)…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    sendError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = ScrupleErrRed)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isSending = true
                        sendError = null
                        controller.sendBearerToken(
                            amountGrains = amt,
                            memo = memo,
                            onSuccess = {
                                isSending = false
                                showSendDialog = false
                            },
                            onError = { err ->
                                isSending = false
                                sendError = err
                            }
                        )
                    },
                    enabled = amt > 0L && !exceedsBalance && !isSending
                ) { Text(if (isSending) "Creating…" else "Create Token") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSendDialog = false },
                    enabled = !isSending
                ) { Text("Cancel") }
            }
        )

        if (showSendQrScanner) {
            Dialog(onDismissRequest = { showSendQrScanner = false }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Scan QR to Send or Claim",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(12.dp))
                        QrScanner(
                            onResult = { raw ->
                                showSendQrScanner = false
                                val trimmed = raw.trim()
                                val token = scrupleRepo.extractToken(trimmed)
                                    ?: trimmed.takeIf { it.startsWith("scashA") }
                                val l1Candidate = trimmed
                                    .removePrefix("scruple:")
                                    .removePrefix("SCRUPLE:")
                                    .removePrefix("xsl:")
                                    .removePrefix("XSL:")
                                    .substringBefore("?")
                                    .trim()
                                val recipient = extractNostrRecipientFromQr(trimmed)
                                when {
                                    token != null -> {
                                        prefillReceiveToken = token
                                        showSendDialog = false
                                        showReceiveDialog = true
                                    }
                                    scrupleRepo.isValidL1Address(l1Candidate) -> {
                                        prefillWithdrawAddress = l1Candidate
                                        showSendDialog = false
                                        showWithdrawDialog = true
                                    }
                                    recipient != null -> {
                                        prefillTipRecipient = recipient
                                        showSendDialog = false
                                        showTipDialog = true
                                    }
                                    else -> {
                                        sendError = "Scanned QR is not a Nostr npub, xsl1… L1 address, or scashA… token."
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp),
                            promptText = "Scan a Nostr npub, xsl1… address, or scashA… token"
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { showSendQrScanner = false }) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }

    if (showReceiveDialog) {
        var tokenText by remember(prefillReceiveToken) { mutableStateOf(prefillReceiveToken) }
        var isClaiming by remember { mutableStateOf(false) }
        var claimError by remember { mutableStateOf<String?>(null) }
        var showQrScanner by remember { mutableStateOf(false) }
        val receiveScope = rememberCoroutineScope()

        fun applyScannedPayload(rawValue: String) {
            val extracted = scrupleRepo.extractToken(rawValue)
                ?: rawValue.trim().takeIf { it.startsWith("scashA") }
            if (extracted != null) {
                tokenText = extracted
                claimError = null
            } else {
                claimError = "No scashA… Scruple token found in QR code."
            }
        }

        val qrImageLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri: Uri? ->
            uri ?: return@rememberLauncherForActivityResult
            claimError = null
            receiveScope.launch {
                val decoded = withContext(Dispatchers.Default) {
                    runCatching {
                        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            ImageDecoder.decodeBitmap(
                                ImageDecoder.createSource(context.contentResolver, uri)
                            ) { decoder, _, _ ->
                                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            }
                        } else {
                            @Suppress("DEPRECATION")
                            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                        }
                        try {
                            QrCodeDecoder.decodeBitmap(bitmap)
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    }.getOrNull()
                }
                if (decoded != null) {
                    applyScannedPayload(decoded)
                } else {
                    claimError = "Could not read a QR code from that image."
                }
            }
        }

        val preview = remember(tokenText) {
            val extracted = scrupleRepo.extractToken(tokenText) ?: tokenText.trim()
            if (extracted.startsWith("scashA")) scrupleRepo.inspectToken(extracted) else null
        }
        AlertDialog(
            onDismissRequest = {
                if (!isClaiming) {
                    prefillReceiveToken = ""
                    showReceiveDialog = false
                }
            },
            title = { Text("Receive Bearer Token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = {
                            tokenText = it
                            claimError = null
                        },
                        enabled = !isClaiming,
                        label = { Text("Paste or scan scashA… token") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showQrScanner = true },
                            enabled = !isClaiming,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.QrCodeScanner,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Scan QR", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { qrImageLauncher.launch("image/*") },
                            enabled = !isClaiming,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Image,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("From Image", maxLines = 1)
                        }
                    }
                    if (preview != null) {
                        val host = formatFederationHost(preview.gatewayUrl)
                        Text(
                            text = buildString {
                                append("Valid token: ${formatGrains(preview.totalAmount.value)} (${preview.notes.size} note${if (preview.notes.size == 1) "" else "s"})")
                                if (!host.isNullOrBlank()) append(" · $host")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = ScrupleAccent
                        )
                        if (preview.memo.isNotBlank()) {
                            Text(
                                text = "Memo: ${preview.memo}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (isClaiming) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Claiming from mint…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    claimError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = ScrupleErrRed
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isClaiming = true
                        claimError = null
                        controller.receiveBearerToken(
                            rawText = tokenText,
                            onSuccess = {
                                isClaiming = false
                                prefillReceiveToken = ""
                                showReceiveDialog = false
                            },
                            onError = { err ->
                                isClaiming = false
                                claimError = err
                            }
                        )
                    },
                    enabled = tokenText.isNotBlank() && !isClaiming
                ) {
                    Text(if (isClaiming) "Claiming…" else "Claim")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        prefillReceiveToken = ""
                        showReceiveDialog = false
                    },
                    enabled = !isClaiming
                ) { Text("Cancel") }
            }
        )

        if (showQrScanner) {
            Dialog(onDismissRequest = { showQrScanner = false }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Scan Scruple Token QR",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(12.dp))
                        QrScanner(
                            onResult = { value ->
                                showQrScanner = false
                                applyScannedPayload(value)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp),
                            promptText = "Point camera at a Scruple eCash QR code"
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { showQrScanner = false }) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }

    if (showTipDialog) {
        var recipientInput by remember(prefillTipRecipient) { mutableStateOf(prefillTipRecipient) }
        var amountStr by remember { mutableStateOf("100") }
        var message by remember { mutableStateOf("") }
        var isSendingTip by remember { mutableStateOf(false) }
        var tipError by remember { mutableStateOf<String?>(null) }
        var showTipQrScanner by remember { mutableStateOf(false) }
        val amt = amountStr.toLongOrNull() ?: 0L
        val exceedsBalance = amt > totalGrains
        AlertDialog(
            onDismissRequest = {
                if (!isSendingTip) {
                    prefillTipRecipient = ""
                    showTipDialog = false
                }
            },
            title = { Text("Send Scruple Tip (kind:9322)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Available: ${formatGrains(totalGrains)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = recipientInput,
                        onValueChange = { recipientInput = it; tipError = null },
                        enabled = !isSendingTip,
                        label = { Text("Recipient npub or hex pubkey") },
                        trailingIcon = {
                            IconButton(
                                onClick = { showTipQrScanner = true },
                                enabled = !isSendingTip
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.QrCodeScanner,
                                    contentDescription = "Scan recipient QR",
                                    tint = ScrupleAccent
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { amountStr = it.filter { ch -> ch.isDigit() }; tipError = null },
                        enabled = !isSendingTip,
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        enabled = !isSendingTip,
                        label = { Text("Message (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (exceedsBalance) {
                        Text(
                            text = "Amount exceeds available balance (${formatGrains(totalGrains)}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScrupleErrRed
                        )
                    }
                    if (isSendingTip) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Sending Scruple tip…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    tipError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ScrupleErrRed) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pubkeyHex = extractNostrRecipientFromQr(recipientInput)
                        if (pubkeyHex == null) {
                            tipError = "Enter a valid npub1…, nprofile1…, or 64-char hex pubkey."
                        } else if (amt <= 0L) {
                            tipError = "Enter a positive grain amount."
                        } else if (exceedsBalance) {
                            tipError = "Amount exceeds available balance (${formatGrains(totalGrains)})."
                        } else {
                            isSendingTip = true
                            tipError = null
                            scrupleTipManager.sendTip(
                                recipientPubkey = pubkeyHex,
                                amountGrains = amt,
                                message = message.trim()
                            ) { ok, err ->
                                isSendingTip = false
                                if (ok) {
                                    prefillTipRecipient = ""
                                    showTipDialog = false
                                    Toast.makeText(context, "Sent ${formatGrains(amt)} tip!", Toast.LENGTH_SHORT).show()
                                } else {
                                    tipError = err ?: "Tip failed"
                                }
                            }
                        }
                    },
                    enabled = recipientInput.isNotBlank() && amt > 0L && !exceedsBalance && !isSendingTip
                ) { Text(if (isSendingTip) "Sending…" else "Send Tip") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        prefillTipRecipient = ""
                        showTipDialog = false
                    },
                    enabled = !isSendingTip
                ) { Text("Cancel") }
            }
        )

        if (showTipQrScanner) {
            Dialog(onDismissRequest = { showTipQrScanner = false }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Scan Recipient Nostr QR",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(12.dp))
                        QrScanner(
                            onResult = { raw ->
                                showTipQrScanner = false
                                val parsed = extractNostrRecipientFromQr(raw)
                                if (parsed != null) {
                                    recipientInput = raw.trim().removePrefix("nostr:").removePrefix("NOSTR:")
                                    tipError = null
                                } else {
                                    tipError = "Scanned QR is not a valid npub1… / nprofile1… / hex pubkey."
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp),
                            promptText = "Point camera at a Nostr profile QR code"
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { showTipQrScanner = false }) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }

    if (showAddFedDialog) {
        var fedUrl by remember { mutableStateOf("") }
        var isJoining by remember { mutableStateOf(false) }
        var joinError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!isJoining) showAddFedDialog = false },
            title = { Text("Join Scruple Federation") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fedUrl,
                        onValueChange = {
                            fedUrl = it
                            joinError = null
                        },
                        enabled = !isJoining,
                        label = { Text("Federation HTTPS URL") },
                        placeholder = { Text("https://scruple.grownostr.org") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isJoining) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ScrupleAccent
                            )
                            Text(
                                text = "Joining federation…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    joinError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = ScrupleErrRed)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isJoining = true
                        joinError = null
                        controller.joinFederation(
                            url = fedUrl,
                            signer = signer,
                            onSuccess = {
                                isJoining = false
                                showAddFedDialog = false
                            },
                            onError = { err ->
                                isJoining = false
                                joinError = err
                            }
                        )
                    },
                    enabled = fedUrl.isNotBlank() && !isJoining
                ) { Text(if (isJoining) "Joining…" else "Join") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddFedDialog = false },
                    enabled = !isJoining
                ) { Text("Cancel") }
            }
        )
    }

    if (showRestoreDialog) {
        var phrase by remember { mutableStateOf("") }
        var extraFeds by remember { mutableStateOf("") }
        LaunchedEffect(ui.relayBackupPhrase) {
            ui.relayBackupPhrase?.let { phrase = it }
        }
        val restoring = ui.restoreState is ScrupleRestoreState.Restoring
        AlertDialog(
            onDismissRequest = { if (!restoring) { controller.clearRestoreState(); showRestoreDialog = false } },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("Restore Scruple eCash Wallet") },
            text = {
                SecureWhileVisible()
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (signer != null) {
                        OutlinedButton(
                            onClick = { controller.searchRelayBackup(signer) },
                            enabled = !ui.relayBackupBusy && !restoring,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (ui.relayBackupBusy) "Searching relays…" else "Load Encrypted Relay Backup")
                        }
                    }
                    OutlinedTextField(
                        value = phrase,
                        onValueChange = { phrase = it },
                        label = { Text("24-word recovery phrase") },
                        minLines = 3,
                        maxLines = 5,
                        enabled = !restoring,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = extraFeds,
                        onValueChange = { extraFeds = it },
                        label = { Text("Extra federation URLs (optional)") },
                        singleLine = true,
                        enabled = !restoring,
                        modifier = Modifier.fillMaxWidth()
                    )
                    when (val rs = ui.restoreState) {
                        is ScrupleRestoreState.Restoring -> Text(rs.statusMessage, style = MaterialTheme.typography.labelSmall, color = ScrupleAccent)
                        is ScrupleRestoreState.Error -> Text(rs.message, style = MaterialTheme.typography.labelSmall, color = ScrupleErrRed)
                        is ScrupleRestoreState.Success -> {
                            LaunchedEffect(rs) {
                                controller.clearRestoreState()
                                showRestoreDialog = false
                            }
                        }
                        else -> Unit
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { controller.restoreFromMnemonic(phrase, extraFeds, signer) },
                    enabled = phrase.isNotBlank() && !restoring && !torActive
                ) { Text("Restore") }
            },
            dismissButton = {
                TextButton(
                    onClick = { controller.clearRestoreState(); showRestoreDialog = false },
                    enabled = !restoring
                ) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Local Scruple Wallet?") },
            text = {
                Text("Make sure you have saved your 24-word recovery phrase first. Deleting removes local eCash notes from this device.")
            },
            confirmButton = {
                TextButton(
                    onClick = { showDeleteConfirm = false; controller.deleteWallet() },
                    colors = ButtonDefaults.textButtonColors(contentColor = ScrupleErrRed)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ScrupleActionTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (enabled) ScrupleAccent.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) ScrupleAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                maxLines = 1
            )
        }
    }
}

private fun extractNostrRecipientFromQr(raw: String): String? {
    val trimmed = raw.trim()
    val stripped = when {
        trimmed.startsWith("nostr:", ignoreCase = true) -> trimmed.substring(6).trim()
        else -> trimmed
    }
    return when {
        stripped.startsWith("npub1", ignoreCase = true) ||
            stripped.startsWith("nprofile1", ignoreCase = true) ->
            (com.wisp.app.nostr.Nip19.decodeNostrUri("nostr:$stripped") as? com.wisp.app.nostr.NostrUriData.ProfileRef)?.pubkey
        Regex("^[0-9a-fA-F]{64}$").matches(stripped) -> stripped.lowercase()
        else -> null
    }
}

private fun formatScrupleRelativeTime(epochSec: Long): String {
    val diff = (System.currentTimeMillis() / 1000L - epochSec).coerceAtLeast(0L)
    return when {
        diff < 60 -> "just now"
        diff < 3600 -> "${diff / 60}m ago"
        diff < 86400 -> "${diff / 3600}h ago"
        diff < 86400 * 30 -> "${diff / 86400}d ago"
        else -> "${diff / (86400 * 30)}mo ago"
    }
}
