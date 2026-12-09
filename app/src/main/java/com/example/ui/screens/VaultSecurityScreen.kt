package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppSettings
import com.example.model.FormatUtils
import com.example.model.ServerStatus
import com.example.model.TransferDirection
import com.example.model.TransferLogEntry
import com.example.model.TransferProtocol
import com.example.ui.components.PinDigitRow
import com.example.ui.theme.CardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberCyanContainer
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.ElectricVioletContainer
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonEmeraldContainer
import com.example.ui.theme.SubtleBorder

@Composable
fun VaultSecurityScreen(
    settings: AppSettings,
    serverStatus: ServerStatus,
    transferLogs: List<TransferLogEntry>,
    onToggleE2ee: (Boolean) -> Unit,
    onToggleAutoRotatePin: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit,
    onSetCustomPin: (String) -> Unit,
    onSetServerPort: (Int) -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showPinDialog by remember { mutableStateOf(false) }
    var customPinInput by remember { mutableStateOf("") }
    var showPortDialog by remember { mutableStateOf(false) }
    var customPortInput by remember { mutableStateOf(settings.serverPort.toString()) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column {
                    Text(
                        text = "Encryption Vault",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = "End-to-end transfer security & audit feed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // E2EE Configuration Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = CardSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, NeonEmerald.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(NeonEmeraldContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.EnhancedEncryption,
                                        contentDescription = "AES-256-GCM E2EE",
                                        tint = NeonEmerald
                                    )
                                }
                                Column {
                                    Text("AES-256-GCM Encryption", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "PBKDF2-HMAC-SHA256 key derived from PIN",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = settings.e2eeEnabled,
                                onCheckedChange = onToggleE2ee,
                                modifier = Modifier.testTag("e2ee_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Rotate PIN on Server Start", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Generate a fresh 4-digit PIN every time sharing starts",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.autoRotatePinOnStart,
                                onCheckedChange = onToggleAutoRotatePin,
                                modifier = Modifier.testTag("auto_rotate_pin_switch")
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Rounded.Key, contentDescription = "Key fingerprint", tint = CyberCyan, modifier = Modifier.size(18.dp))
                                    Text("Key Fingerprint", style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    text = serverStatus.keyFingerprint.ifEmpty { "—" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonEmerald
                                )
                            }
                        }
                    }
                }
            }

            // 4-Digit PIN & Port Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = CardSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, SubtleBorder, RoundedCornerShape(22.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("Pairing PIN & Server Port", style = MaterialTheme.typography.titleMedium)
                        PinDigitRow(
                            pin = serverStatus.pin,
                            isServerRunning = serverStatus.isRunning,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRegeneratePin,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("vault_regen_pin_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Generate PIN", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("New PIN")
                            }
                            OutlinedButton(
                                onClick = {
                                    customPinInput = serverStatus.pin
                                    showPinDialog = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("vault_custom_pin_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Set custom PIN", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Custom PIN")
                            }
                            OutlinedButton(
                                onClick = {
                                    customPortInput = settings.serverPort.toString()
                                    showPortDialog = true
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("vault_port_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(":${settings.serverPort}")
                            }
                        }
                    }
                }
            }

            // Developer & Web UI Identity Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = ElectricVioletContainer.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ElectricViolet.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = "Developer Venushan",
                            tint = CyberCyan,
                            modifier = Modifier.size(30.dp)
                        )
                        Column {
                            Text("VENUSHAN Web Hub", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Developer: Venushan • Responsive dark web UI with drag-and-drop and zero-plaintext PIN challenge authentication.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Transfer Logs Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = "Transfer Logs", tint = CyberCyan)
                        Text("Recent Transfers (${transferLogs.size})", style = MaterialTheme.typography.titleLarge)
                    }
                    if (transferLogs.isNotEmpty()) {
                        IconButton(
                            onClick = onClearLogs,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear transfer logs")
                        }
                    }
                }
            }

            if (transferLogs.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, SubtleBorder, RoundedCornerShape(18.dp))
                    ) {
                        Text(
                            text = "No file transfers recorded yet. Start sharing or transfer files via SMB to view activity here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
            } else {
                items(transferLogs, key = { it.id }) { entry ->
                    TransferLogRow(entry)
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Set 4-Digit Pairing PIN") },
            text = {
                OutlinedTextField(
                    value = customPinInput,
                    onValueChange = { v -> customPinInput = v.filter { it.isDigit() }.take(4) },
                    label = { Text("4-digit PIN") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            },
            confirmButton = {
                Button(
                    enabled = customPinInput.length == 4,
                    onClick = {
                        onSetCustomPin(customPinInput)
                        showPinDialog = false
                    }
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPortDialog) {
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            title = { Text("Server HTTP Port") },
            text = {
                OutlinedTextField(
                    value = customPortInput,
                    onValueChange = { v -> customPortInput = v.filter { it.isDigit() }.take(5) },
                    label = { Text("Port (1024 - 65535)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = customPortInput.toIntOrNull() ?: 8080
                        onSetServerPort(p)
                        showPortDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TransferLogRow(entry: TransferLogEntry) {
    val isUpload = entry.direction == TransferDirection.UPLOAD
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isUpload) CyberCyanContainer else NeonEmeraldContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isUpload) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                    contentDescription = if (isUpload) "Upload" else "Download",
                    tint = if (isUpload) CyberCyan else NeonEmerald
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.fileName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${FormatUtils.formatBytes(entry.sizeBytes)} • ${entry.clientInfo} • ${FormatUtils.formatTimestamp(entry.timestampMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (entry.encrypted) NeonEmeraldContainer else ElectricVioletContainer
            ) {
                Text(
                    text = when (entry.protocol) {
                        TransferProtocol.WEB_E2EE -> "E2EE"
                        TransferProtocol.WEB_LAN -> "WEB"
                        TransferProtocol.SMB -> "SMB"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.encrypted) NeonEmerald else CyberCyan,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}
