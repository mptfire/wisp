package com.wisp.app.ui.screen

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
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
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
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
import com.wisp.app.ui.component.SecureWhileVisible
import com.wisp.app.ui.component.generateQrBitmap
import com.wisp.app.viewmodel.ScrupleTipManager
import com.wisp.app.viewmodel.ScrupleWalletController

private val ScrupleAccent = Color(0xFF059669)
private val ScrupleWarnAmber = Color(0xFFB45309)
private val ScrupleErrRed = Color(0xFFDC2626)

@Composable
fun ScrupleWalletTabContent(
    scrupleRepo: ScrupleRepository,
    scrupleTipManager: ScrupleTipManager,
    eventRepo: EventRepository,
    relayPool: RelayPool,
    userPubkey: String?,
    signer: NostrSigner?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val controller = remember(scrupleRepo, relayPool, eventRepo, userPubkey) {
        ScrupleWalletController(context.applicationContext, scrupleRepo, relayPool, eventRepo) { userPubkey }
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    val ui by controller.uiState.collectAsState()
    val walletExists by scrupleRepo.walletExists.collectAsState()
    val isConnected by scrupleRepo.isConnected.collectAsState()
    val snapshot by scrupleRepo.snapshot.collectAsState()
    val transactions by scrupleRepo.transactions.collectAsState()
    val torActive by HttpClientFactory.isTorActiveFlow.collectAsState()

    var showDepositDialog by remember { mutableStateOf(false) }
    var showWithdrawDialog by remember { mutableStateOf(false) }
    var showSendDialog by remember { mutableStateOf(false) }
    var showReceiveDialog by remember { mutableStateOf(false) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showAddFedDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showTipDialog by remember { mutableStateOf(false) }

    LaunchedEffect(walletExists, userPubkey) {
        controller.refreshUiPrefs()
        if (walletExists) controller.openExistingIfPresent()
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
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
                }
            }
        } else {
            val totalGrains = snapshot?.totalUnspent?.value ?: 0L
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

            // Created bearer token QR card
            ui.lastBearerToken?.let { token ->
                SecureWhileVisible()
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { copyToClipboard("Scruple token", token, sensitive = true) },
                                colors = ButtonDefaults.buttonColors(containerColor = ScrupleAccent, contentColor = Color.White)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Token")
                            }
                            TextButton(onClick = { controller.clearBearerToken() }) { Text("Done") }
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
                                ScrupleTxKind.SENT -> "Sent Token"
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
                                ScrupleTxKind.SENT -> "Bearer token sent"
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
        AlertDialog(
            onDismissRequest = { showDepositDialog = false },
            title = { Text("Deposit XSL → eCash") },
            text = {
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Amount (grains)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val amt = amountStr.toLongOrNull() ?: 0L
                    showDepositDialog = false
                    controller.requestDeposit(amt)
                }) { Text("Get Address") }
            },
            dismissButton = { TextButton(onClick = { showDepositDialog = false }) { Text("Cancel") } }
        )
    }

    if (showWithdrawDialog) {
        var address by remember { mutableStateOf("") }
        var amountStr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showWithdrawDialog = false },
            title = { Text("Withdraw eCash → L1 XSL") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("Scruple L1 Address (xsl1…)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { amountStr = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amt = amountStr.toLongOrNull() ?: 0L
                    controller.withdrawToL1(address, amt) { showWithdrawDialog = false }
                }) { Text("Withdraw") }
            },
            dismissButton = { TextButton(onClick = { showWithdrawDialog = false }) { Text("Cancel") } }
        )
    }

    if (showSendDialog) {
        var amountStr by remember { mutableStateOf("") }
        var memo by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSendDialog = false },
            title = { Text("Send Bearer Token (scashA…)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { amountStr = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = memo,
                        onValueChange = { memo = it },
                        label = { Text("Memo (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amt = amountStr.toLongOrNull() ?: 0L
                    showSendDialog = false
                    controller.sendBearerToken(amt, memo)
                }) { Text("Create Token") }
            },
            dismissButton = { TextButton(onClick = { showSendDialog = false }) { Text("Cancel") } }
        )
    }

    if (showReceiveDialog) {
        var tokenText by remember { mutableStateOf("") }
        val preview = remember(tokenText) {
            val extracted = scrupleRepo.extractToken(tokenText) ?: tokenText.trim()
            if (extracted.startsWith("scashA")) scrupleRepo.inspectToken(extracted) else null
        }
        AlertDialog(
            onDismissRequest = { showReceiveDialog = false },
            title = { Text("Receive Bearer Token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = { tokenText = it },
                        label = { Text("Paste scashA… token") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (preview != null) {
                        Text(
                            text = "Valid token: ${formatGrains(preview.totalAmount.value)} (${preview.notes.size} note${if (preview.notes.size == 1) "" else "s"})",
                            style = MaterialTheme.typography.labelMedium,
                            color = ScrupleAccent
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { controller.receiveBearerToken(tokenText) { showReceiveDialog = false } },
                    enabled = tokenText.isNotBlank()
                ) { Text("Claim") }
            },
            dismissButton = { TextButton(onClick = { showReceiveDialog = false }) { Text("Cancel") } }
        )
    }

    if (showTipDialog) {
        var recipientInput by remember { mutableStateOf("") }
        var amountStr by remember { mutableStateOf("100") }
        var message by remember { mutableStateOf("") }
        var tipError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showTipDialog = false },
            title = { Text("Send Scruple Tip (kind:9322)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = recipientInput,
                        onValueChange = { recipientInput = it; tipError = null },
                        label = { Text("Recipient npub or hex pubkey") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { amountStr = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Amount (grains)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        label = { Text("Message (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    tipError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ScrupleErrRed) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val trimmed = recipientInput.trim()
                    val pubkeyHex = when {
                        trimmed.startsWith("npub1", ignoreCase = true) ->
                            (com.wisp.app.nostr.Nip19.decodeNostrUri("nostr:$trimmed") as? com.wisp.app.nostr.NostrUriData.ProfileRef)?.pubkey
                        Regex("^[0-9a-fA-F]{64}$").matches(trimmed) -> trimmed.lowercase()
                        else -> null
                    }
                    val amt = amountStr.toLongOrNull() ?: 0L
                    if (pubkeyHex == null) {
                        tipError = "Enter a valid npub1… or 64-char hex pubkey."
                    } else if (amt <= 0L) {
                        tipError = "Enter a positive grain amount."
                    } else {
                        scrupleTipManager.sendTip(
                            recipientPubkey = pubkeyHex,
                            amountGrains = amt,
                            message = message.trim()
                        ) { ok, err ->
                            if (ok) {
                                showTipDialog = false
                                Toast.makeText(context, "Sent ${formatGrains(amt)} tip!", Toast.LENGTH_SHORT).show()
                            } else {
                                tipError = err ?: "Tip failed"
                            }
                        }
                    }
                }) { Text("Send Tip") }
            },
            dismissButton = { TextButton(onClick = { showTipDialog = false }) { Text("Cancel") } }
        )
    }

    if (showAddFedDialog) {
        var fedUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddFedDialog = false },
            title = { Text("Join Scruple Federation") },
            text = {
                OutlinedTextField(
                    value = fedUrl,
                    onValueChange = { fedUrl = it },
                    label = { Text("Federation HTTPS URL") },
                    placeholder = { Text("https://scruple.grownostr.org") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    controller.joinFederation(fedUrl, signer) { showAddFedDialog = false }
                }, enabled = fedUrl.isNotBlank()) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { showAddFedDialog = false }) { Text("Cancel") } }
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
