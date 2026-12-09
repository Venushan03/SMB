package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DiscoveredNetworkHost
import com.example.model.FormatUtils
import com.example.model.SmbConnectionProfile
import com.example.model.SmbFileItem
import com.example.ui.theme.CardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberCyanContainer
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonEmeraldContainer
import com.example.ui.theme.RoseAlert
import com.example.ui.theme.SubtleBorder
import com.example.viewmodel.SmbUiState
import java.util.UUID

@Composable
fun NetworkSharesScreen(
    savedProfiles: List<SmbConnectionProfile>,
    discoveredHosts: List<DiscoveredNetworkHost>,
    isScanningLan: Boolean,
    smbState: SmbUiState,
    hasActiveLocalFolder: Boolean,
    onScanLan: () -> Unit,
    onSaveAndConnect: (SmbConnectionProfile) -> Unit,
    onConnectProfile: (SmbConnectionProfile) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onDisconnect: () -> Unit,
    onBrowsePath: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onDeleteItem: (SmbFileItem) -> Unit,
    onUploadUri: (Uri) -> Unit,
    onDownloadToUri: (SmbFileItem, Uri) -> Unit,
    onSyncToSharedFolder: (SmbFileItem) -> Unit,
    modifier: Modifier = Modifier
) {
    var showConnectDialog by remember { mutableStateOf(false) }
    var draftProfile by remember { mutableStateOf<SmbConnectionProfile?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var pendingDownloadItem by remember { mutableStateOf<SmbFileItem?>(null) }

    BackHandler(enabled = smbState.activeProfile != null && smbState.currentPath.isNotEmpty()) {
        val parent = smbState.currentPath.substringBeforeLast('\\', "")
        onBrowsePath(parent)
    }

    val uploadPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onUploadUri(uri)
    }

    val saveAsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val item = pendingDownloadItem
        pendingDownloadItem = null
        if (uri != null && item != null) {
            onDownloadToUri(item, uri)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Network Shares",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = "SMB2 / SMB3 Samba Client",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (smbState.activeProfile == null) {
                        Button(
                            onClick = {
                                draftProfile = null
                                showConnectDialog = true
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("add_smb_share_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Connect SMB share", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Connect")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("disconnect_smb_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Disconnect SMB", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Disconnect")
                        }
                    }
                }
            }

            if (smbState.isConnecting) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, CyberCyan.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), color = CyberCyan)
                            Text("Authenticating SMB2/SMB3 session...", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            if (!smbState.errorMessage.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = RoseAlert.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, RoseAlert.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    ) {
                        Text(
                            text = smbState.errorMessage,
                            color = RoseAlert,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            if (smbState.activeProfile == null) {
                // LAN Discovery Section
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = CardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, SubtleBorder, RoundedCornerShape(20.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                                    Icon(Icons.Rounded.Radar, contentDescription = "LAN Discovery", tint = CyberCyan)
                                    Text("Local Network Devices", style = MaterialTheme.typography.titleMedium)
                                }
                                FilledTonalButton(
                                    onClick = onScanLan,
                                    enabled = !isScanningLan,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("scan_lan_smb_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (isScanningLan) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Scanning")
                                    } else {
                                        Text("Scan :445")
                                    }
                                }
                            }

                            if (discoveredHosts.isEmpty()) {
                                Text(
                                    text = "No SMB devices discovered yet. Tap Scan :445 or tap Connect to enter a server IP manually.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                discoveredHosts.forEach { host ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                                            .clickable {
                                                draftProfile = SmbConnectionProfile(
                                                    id = UUID.randomUUID().toString(),
                                                    name = host.name,
                                                    host = host.host,
                                                    port = host.port,
                                                    shareName = "Shared"
                                                )
                                                showConnectDialog = true
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Rounded.Computer, contentDescription = host.name, tint = NeonEmerald)
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(host.name, style = MaterialTheme.typography.bodyLarge)
                                                Text(
                                                    "${host.host}:${host.port} • ${host.serviceType}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = CyberCyan
                                                )
                                            }
                                            Text("Use", style = MaterialTheme.typography.labelLarge, color = CyberCyan)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Saved SMB Profiles
                item {
                    Text(
                        text = "Saved Samba Shares",
                        style = MaterialTheme.typography.titleLarge
                    )
                }

                if (savedProfiles.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SubtleBorder, RoundedCornerShape(18.dp))
                                .clickable {
                                    draftProfile = null
                                    showConnectDialog = true
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Storage, contentDescription = "No saved SMB shares", tint = ElectricViolet, modifier = Modifier.size(34.dp))
                                Text("No Saved SMB Shares", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Connect to Windows, macOS, Linux Samba, or NAS shares to browse, upload, and download files.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(savedProfiles, key = { it.id }) { profile ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SubtleBorder, RoundedCornerShape(18.dp))
                                .clickable { onConnectProfile(profile) }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(CyberCyanContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Storage, contentDescription = profile.name, tint = CyberCyan)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(profile.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "smb://${profile.host}/${profile.shareName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CyberCyan
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteProfile(profile.id) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete profile", tint = RoseAlert)
                                }
                            }
                        }
                    }
                }
            } else {
                // Active SMB Browser
                val active = smbState.activeProfile
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = CardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, NeonEmerald.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (smbState.currentPath.isNotEmpty()) {
                                        IconButton(
                                            onClick = { onBrowsePath(smbState.currentPath.substringBeforeLast('\\', "")) },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Up", tint = CyberCyan)
                                        }
                                    }
                                    Column {
                                        Text(
                                            text = "${active.name} (${active.shareName})",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = NeonEmerald
                                        )
                                        Text(
                                            text = "smb://${active.host}/${active.shareName}/${smbState.currentPath.replace('\\', '/')}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CyberCyan,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Row {
                                    IconButton(
                                        onClick = { onBrowsePath(smbState.currentPath) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh SMB")
                                    }
                                    IconButton(
                                        onClick = { showNewFolderDialog = true },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New SMB folder")
                                    }
                                    IconButton(
                                        onClick = { uploadPicker.launch(arrayOf("*/*")) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("smb_upload_button")
                                    ) {
                                        Icon(Icons.Rounded.UploadFile, contentDescription = "Upload to SMB", tint = CyberCyan)
                                    }
                                }
                            }

                            if (!smbState.transferProgressText.isNullOrBlank()) {
                                Text(smbState.transferProgressText, style = MaterialTheme.typography.labelMedium, color = CyberCyan)
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CyberCyan)
                            }
                            if (smbState.isLoadingFiles) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonEmerald)
                            }
                        }
                    }
                }

                if (smbState.files.isEmpty() && !smbState.isLoadingFiles) {
                    item {
                        Text(
                            text = "This remote SMB directory is empty.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else {
                    items(smbState.files, key = { it.fullPath }) { item ->
                        SmbFileRow(
                            item = item,
                            hasActiveLocalFolder = hasActiveLocalFolder,
                            onOpen = { if (item.isDirectory) onBrowsePath(item.fullPath) },
                            onDownloadToDevice = {
                                pendingDownloadItem = item
                                saveAsPicker.launch(item.name)
                            },
                            onSyncToSharedFolder = { onSyncToSharedFolder(item) },
                            onDelete = { onDeleteItem(item) }
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showConnectDialog) {
        SmbConnectDialog(
            initial = draftProfile,
            onDismiss = { showConnectDialog = false },
            onConnect = { profile ->
                showConnectDialog = false
                onSaveAndConnect(profile)
            }
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Remote Folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateFolder(newFolderName)
                        newFolderName = ""
                        showNewFolderDialog = false
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SmbFileRow(
    item: SmbFileItem,
    hasActiveLocalFolder: Boolean,
    onOpen: () -> Unit,
    onDownloadToDevice: () -> Unit,
    onSyncToSharedFolder: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
            .clickable(enabled = item.isDirectory, onClick = onOpen)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (item.isDirectory) CyberCyanContainer else NeonEmeraldContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (item.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                    contentDescription = item.name,
                    tint = if (item.isDirectory) CyberCyan else NeonEmerald
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (item.isDirectory) "SMB Folder" else FormatUtils.formatBytes(item.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!item.isDirectory) {
                if (hasActiveLocalFolder) {
                    IconButton(
                        onClick = onSyncToSharedFolder,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderCopy,
                            contentDescription = "Copy to active shared folder",
                            tint = NeonEmerald
                        )
                    }
                }
                IconButton(
                    onClick = onDownloadToDevice,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Download ${item.name}",
                        tint = CyberCyan
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete ${item.name}",
                    tint = RoseAlert.copy(alpha = 0.85f)
                )
            }
        }
    }
}

@Composable
private fun SmbConnectDialog(
    initial: SmbConnectionProfile?,
    onDismiss: () -> Unit,
    onConnect: (SmbConnectionProfile) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "My Network Share") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: 445).toString()) }
    var shareName by remember { mutableStateOf(initial?.shareName ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var domain by remember { mutableStateOf(initial?.domain ?: "") }
    var useGuest by remember { mutableStateOf(initial?.useGuest ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect SMB Share") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Label") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("Host / IP") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = shareName,
                    onValueChange = { shareName = it },
                    label = { Text("Share Name (e.g. Public)") },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useGuest, onCheckedChange = { useGuest = it })
                    Text("Connect as Guest / Anonymous")
                }
                if (!useGuest) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    OutlinedTextField(
                        value = domain,
                        onValueChange = { domain = it },
                        label = { Text("Domain / Workgroup (optional)") },
                        singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = host.isNotBlank() && shareName.isNotBlank(),
                onClick = {
                    onConnect(
                        SmbConnectionProfile(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            name = name.ifBlank { host },
                            host = host.trim(),
                            port = port.toIntOrNull() ?: 445,
                            shareName = shareName.trim(),
                            username = username,
                            password = password,
                            domain = domain,
                            useGuest = useGuest
                        )
                    )
                }
            ) {
                Text("Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
