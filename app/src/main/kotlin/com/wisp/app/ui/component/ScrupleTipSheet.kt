package com.wisp.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wisp.app.R
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.repo.scruple.formatGrains
import com.wisp.app.viewmodel.ScrupleTipManager

val ScrupleTipGreen = Color(0xFF059669)
private val ScrupleTipWarnAmber = Color(0xFFB45309)

data class ScrupleTipRequest(
    val recipientPubkey: String,
    val recipientLabel: String? = null,
    val eventId: String? = null,
    val aTag: String? = null,
    val eventKind: Int? = null
)

class ScrupleTipUi(
    val manager: ScrupleTipManager,
    val isWalletConnected: () -> Boolean,
    val hasWallet: () -> Boolean,
    val onRequestTip: (ScrupleTipRequest) -> Unit,
    val onOpenScrupleWallet: () -> Unit
)

val LocalScrupleTipUi = compositionLocalOf<ScrupleTipUi?> { null }

private val TipPresetsGrains = listOf(1_000L, 10_000L, 100_000L, 1_000_000L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrupleTipSheet(
    recipientLabel: String?,
    isWalletConnected: Boolean,
    onDismiss: () -> Unit,
    onGoToWallet: () -> Unit,
    onSend: (amountGrains: Long, message: String, isAnonymous: Boolean) -> Unit
) {
    var selectedPreset by remember { mutableStateOf(TipPresetsGrains[1]) }
    var isCustom by remember { mutableStateOf(false) }
    var customAmount by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var isAnonymous by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }

    val torActive by HttpClientFactory.isTorActiveFlow.collectAsState()
    val amountGrains = if (isCustom) customAmount.toLongOrNull() ?: 0L else selectedPreset

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .imePadding()
                .navigationBarsPadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_scruple_logo),
                    contentDescription = "Scruple",
                    tint = Color.Unspecified,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Tip with Scruple eCash",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (!recipientLabel.isNullOrBlank()) {
                        Text(
                            text = recipientLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (torActive) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ScrupleTipWarnAmber.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tor is active — Scruple eCash mint requests are paused to prevent clearnet IP leaks.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrupleTipWarnAmber,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = formatGrains(amountGrains),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = ScrupleTipGreen,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                TipPresetsGrains.forEach { preset ->
                    val selected = !isCustom && selectedPreset == preset
                    TipAmountTab(
                        label = "%,d".format(preset),
                        selected = selected,
                        onClick = {
                            selectedPreset = preset
                            isCustom = false
                        }
                    )
                }
                TipAmountTab(
                    label = "Custom",
                    selected = isCustom,
                    onClick = { isCustom = true }
                )
            }

            if (isCustom) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = customAmount,
                    onValueChange = { text -> customAmount = text.filter { it.isDigit() } },
                    label = { Text("Amount (grains)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                label = { Text("Message (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Anonymous tip", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Sign kind:9322 with a throwaway keypair",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isAnonymous,
                    onCheckedChange = { isAnonymous = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = ScrupleTipGreen)
                )
            }

            Spacer(Modifier.height(16.dp))
            if (!isWalletConnected) {
                Button(
                    onClick = {
                        onDismiss()
                        onGoToWallet()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ScrupleTipGreen,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Scruple eCash Wallet")
                }
            } else {
                Button(
                    onClick = {
                        if (!submitted && amountGrains > 0L) {
                            submitted = true
                            onSend(amountGrains, message.trim(), isAnonymous)
                            onDismiss()
                        }
                    },
                    enabled = !submitted && !torActive && amountGrains > 0L,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ScrupleTipGreen,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_scruple_symbol),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Send ${formatGrains(amountGrains)}", fontWeight = FontWeight.SemiBold)
                }
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("Cancel")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun TipAmountTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) ScrupleTipGreen else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(if (selected) 24.dp else 0.dp)
                .height(2.dp)
                .background(if (selected) ScrupleTipGreen else Color.Transparent)
        )
    }
}
