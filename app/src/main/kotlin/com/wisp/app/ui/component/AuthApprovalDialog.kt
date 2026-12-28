package com.wisp.app.ui.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
fun AuthApprovalDialog(
    relayUrl: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text("Relay Authentication (NIP-42)") },
        text = {
            Text(
                text = "The relay $relayUrl is requesting NIP-42 authentication.\n\n" +
                    "• Allow: reveals your pubkey to this relay operator so you can access this chat room.\n" +
                    "• Deny: keeps your pubkey hidden from this relay operator.\n\n" +
                    "Your choice will be remembered for this relay.",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text("Allow")
            }
        },
        dismissButton = {
            TextButton(onClick = onDeny) {
                Text("Deny")
            }
        }
    )
}
