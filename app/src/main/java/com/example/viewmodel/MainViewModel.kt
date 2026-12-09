package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.E2eeCryptoManager
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.model.DiscoveredNetworkHost
import com.example.model.LocalFileItem
import com.example.model.ServerStatus
import com.example.model.SharedFolder
import com.example.model.SmbConnectionProfile
import com.example.model.SmbFileItem
import com.example.model.TransferDirection
import com.example.model.TransferLogEntry
import com.example.model.TransferProtocol
import com.example.network.NetworkUtils
import com.example.server.ServerRuntimeHub
import com.example.server.ShareServerService
import com.example.smb.SmbClientManager
import com.example.smb.SmbDiscoveryManager
import com.example.storage.SharedFolderStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class SmbUiState(
    val activeProfile: SmbConnectionProfile? = null,
    val currentPath: String = "",
    val files: List<SmbFileItem> = emptyList(),
    val isConnecting: Boolean = false,
    val isLoadingFiles: Boolean = false,
    val transferProgressText: String? = null,
    val errorMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsRepo = SettingsRepository(appContext)
    private val storage = SharedFolderStorage(appContext)
    private val smbClient = SmbClientManager()
    private val smbDiscovery = SmbDiscoveryManager(appContext)

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val serverStatus: StateFlow<ServerStatus> = ServerRuntimeHub.status
    val transferLogs: StateFlow<List<TransferLogEntry>> = ServerRuntimeHub.transferLogs
    val discoveredHosts: StateFlow<List<DiscoveredNetworkHost>> = smbDiscovery.hosts
    val isScanningLan: StateFlow<Boolean> = smbDiscovery.isScanning

    private val _localBrowserPath = MutableStateFlow("")
    val localBrowserPath: StateFlow<String> = _localBrowserPath.asStateFlow()

    private val _localBrowserItems = MutableStateFlow<List<LocalFileItem>>(emptyList())
    val localBrowserItems: StateFlow<List<LocalFileItem>> = _localBrowserItems.asStateFlow()

    private val _smbUiState = MutableStateFlow(SmbUiState())
    val smbUiState: StateFlow<SmbUiState> = _smbUiState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        viewModelScope.launch {
            val (pin, current, activeFolder, ip, fingerprint) = withContext(Dispatchers.IO) {
                val ensuredPin = settingsRepo.ensurePinInitialized()
                val loaded = settingsRepo.settingsFlow.first()
                val folder = loaded.sharedFolders.firstOrNull { it.id == loaded.activeFolderId }
                    ?: loaded.sharedFolders.firstOrNull()
                val localIp = NetworkUtils.getLocalIpAddress(appContext)
                val fp = ServerRuntimeHub.computePinFingerprint(ensuredPin)
                Tuple5(ensuredPin, loaded, folder, localIp, fp)
            }
            ServerRuntimeHub.updateStatus { status ->
                if (status.isRunning) {
                    status
                } else {
                    status.copy(
                        ipAddress = ip,
                        port = current.serverPort,
                        pin = pin,
                        activeFolderName = activeFolder?.displayName ?: "",
                        e2eeEnabled = current.e2eeEnabled,
                        keyFingerprint = fingerprint
                    )
                }
            }
            if (activeFolder != null) {
                refreshLocalBrowser("")
            }
        }
        smbDiscovery.startMdnsDiscovery()
    }

    private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

    override fun onCleared() {
        smbDiscovery.stopMdnsDiscovery()
        viewModelScope.launch { smbClient.disconnect() }
        super.onCleared()
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    private fun postMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    // -------------------------------------------------------------------------
    // Local Folder Sharing & Browser
    // -------------------------------------------------------------------------

    fun addSharedFolder(treeUri: Uri) {
        viewModelScope.launch {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
            } catch (_: Exception) {
                try {
                    appContext.contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
            }

            val stats = withContext(Dispatchers.IO) { storage.inspectTree(treeUri.toString()) }
            if (stats == null) {
                postMessage("Unable to access selected folder.")
                return@launch
            }

            val current = settingsRepo.settingsFlow.first()
            val existing = current.sharedFolders.firstOrNull { it.uriString == treeUri.toString() }
            val targetId = existing?.id ?: UUID.randomUUID().toString()
            val updatedList = if (existing != null) {
                current.sharedFolders.map {
                    if (it.id == existing.id) {
                        it.copy(
                            displayName = stats.displayName,
                            itemCount = stats.itemCount,
                            totalSizeBytes = stats.totalSizeBytes,
                            isActive = true
                        )
                    } else it.copy(isActive = false)
                }
            } else {
                current.sharedFolders.map { it.copy(isActive = false) } + SharedFolder(
                    id = targetId,
                    uriString = treeUri.toString(),
                    displayName = stats.displayName,
                    itemCount = stats.itemCount,
                    totalSizeBytes = stats.totalSizeBytes,
                    isActive = true
                )
            }
            settingsRepo.saveSharedFolders(updatedList, targetId)
            val pin = current.pin.ifEmpty { settingsRepo.ensurePinInitialized() }
            ServerRuntimeHub.updateLiveConfig(
                pin = pin,
                folderUri = treeUri.toString(),
                folderName = stats.displayName,
                e2eeEnabled = current.e2eeEnabled
            )
            refreshLocalBrowser("")
            postMessage("Folder \"${stats.displayName}\" ready to share")
        }
    }

    fun selectActiveFolder(folderId: String) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val target = current.sharedFolders.firstOrNull { it.id == folderId } ?: return@launch
            val stats = withContext(Dispatchers.IO) { storage.inspectTree(target.uriString) }
            val updated = current.sharedFolders.map {
                it.copy(
                    isActive = it.id == folderId,
                    itemCount = if (it.id == folderId && stats != null) stats.itemCount else it.itemCount,
                    totalSizeBytes = if (it.id == folderId && stats != null) stats.totalSizeBytes else it.totalSizeBytes
                )
            }
            settingsRepo.saveSharedFolders(updated, folderId)
            val pin = current.pin.ifEmpty { settingsRepo.ensurePinInitialized() }
            ServerRuntimeHub.updateLiveConfig(
                pin = pin,
                folderUri = target.uriString,
                folderName = target.displayName,
                e2eeEnabled = current.e2eeEnabled
            )
            refreshLocalBrowser("")
        }
    }

    fun removeSharedFolder(folderId: String) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val remaining = current.sharedFolders.filterNot { it.id == folderId }
            val newActive = if (current.activeFolderId == folderId) {
                remaining.firstOrNull()?.id
            } else {
                current.activeFolderId
            }
            val updated = remaining.map { it.copy(isActive = it.id == newActive) }
            settingsRepo.saveSharedFolders(updated, newActive)
            val activeObj = updated.firstOrNull { it.id == newActive }
            val pin = current.pin.ifEmpty { settingsRepo.ensurePinInitialized() }
            ServerRuntimeHub.updateLiveConfig(
                pin = pin,
                folderUri = activeObj?.uriString,
                folderName = activeObj?.displayName ?: "",
                e2eeEnabled = current.e2eeEnabled
            )
            if (activeObj != null) {
                refreshLocalBrowser("")
            } else {
                _localBrowserPath.value = ""
                _localBrowserItems.value = emptyList()
            }
        }
    }

    fun refreshLocalBrowser(path: String = _localBrowserPath.value) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId }
                ?: current.sharedFolders.firstOrNull()
            if (active == null) {
                _localBrowserItems.value = emptyList()
                return@launch
            }
            val items = withContext(Dispatchers.IO) {
                storage.listFiles(active.uriString, path)
            }
            _localBrowserPath.value = path
            _localBrowserItems.value = items
        }
    }

    fun createLocalSubfolder(folderName: String) {
        if (folderName.isBlank()) return
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId } ?: return@launch
            val ok = withContext(Dispatchers.IO) {
                storage.createDirectory(active.uriString, _localBrowserPath.value, folderName)
            }
            if (ok) {
                refreshLocalBrowser(_localBrowserPath.value)
                postMessage("Folder created")
            } else {
                postMessage("Could not create folder")
            }
        }
    }

    fun deleteLocalItem(item: LocalFileItem) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId } ?: return@launch
            val ok = withContext(Dispatchers.IO) {
                storage.deleteItem(active.uriString, item.relativePath)
            }
            if (ok) {
                refreshLocalBrowser(_localBrowserPath.value)
                postMessage("Deleted ${item.name}")
            } else {
                postMessage("Could not delete ${item.name}")
            }
        }
    }

    fun importFilesToSharedFolder(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId }
            if (active == null) {
                postMessage("Select a shared folder first")
                return@launch
            }
            var count = 0
            withContext(Dispatchers.IO) {
                uris.forEach { uri ->
                    val name = resolveDisplayName(uri) ?: "file_${System.currentTimeMillis()}"
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        val ok = storage.writeFileStream(active.uriString, _localBrowserPath.value, name) { out ->
                            input.copyTo(out, 64 * 1024)
                        }
                        if (ok) count++
                    }
                }
            }
            refreshLocalBrowser(_localBrowserPath.value)
            postMessage("Added $count file(s) to ${active.displayName}")
        }
    }

    // -------------------------------------------------------------------------
    // Server & E2EE PIN Controls
    // -------------------------------------------------------------------------

    fun toggleServer() {
        if (serverStatus.value.isRunning) {
            stopServer()
        } else {
            startServer()
        }
    }

    fun startServer() {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId }
                ?: current.sharedFolders.firstOrNull()
            if (active == null) {
                postMessage("Pick a folder to share before starting the server")
                return@launch
            }
            var pin = current.pin.ifEmpty { settingsRepo.ensurePinInitialized() }
            if (current.autoRotatePinOnStart) {
                pin = E2eeCryptoManager.generatePin()
                settingsRepo.savePin(pin)
            }
            val intent = Intent(appContext, ShareServerService::class.java).apply {
                action = ShareServerService.ACTION_START
                putExtra(ShareServerService.EXTRA_PORT, current.serverPort)
                putExtra(ShareServerService.EXTRA_PIN, pin)
                putExtra(ShareServerService.EXTRA_FOLDER_URI, active.uriString)
                putExtra(ShareServerService.EXTRA_FOLDER_NAME, active.displayName)
                putExtra(ShareServerService.EXTRA_E2EE, current.e2eeEnabled)
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    fun stopServer() {
        val intent = Intent(appContext, ShareServerService::class.java).apply {
            action = ShareServerService.ACTION_STOP
        }
        appContext.startService(intent)
    }

    fun regeneratePin() {
        viewModelScope.launch {
            val newPin = E2eeCryptoManager.generatePin()
            applyNewPin(newPin)
            postMessage("New 4-digit E2EE PIN generated: $newPin")
        }
    }

    fun setCustomPin(pin: String) {
        if (pin.length != 4 || !pin.all { it.isDigit() }) {
            postMessage("PIN must be exactly 4 digits")
            return
        }
        viewModelScope.launch {
            applyNewPin(pin)
            postMessage("PIN updated to $pin")
        }
    }

    private suspend fun applyNewPin(newPin: String) {
        settingsRepo.savePin(newPin)
        val current = settingsRepo.settingsFlow.first()
        val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId }
            ?: current.sharedFolders.firstOrNull()
        ServerRuntimeHub.updateLiveConfig(
            pin = newPin,
            folderUri = active?.uriString,
            folderName = active?.displayName ?: "",
            e2eeEnabled = current.e2eeEnabled,
            invalidateSessions = true
        )
    }

    fun setE2eeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setE2eeEnabled(enabled)
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId }
            val pin = current.pin.ifEmpty { settingsRepo.ensurePinInitialized() }
            ServerRuntimeHub.updateLiveConfig(
                pin = pin,
                folderUri = active?.uriString,
                folderName = active?.displayName ?: "",
                e2eeEnabled = enabled
            )
        }
    }

    fun setAutoRotatePin(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoRotatePin(enabled) }
    }

    fun setServerPort(port: Int) {
        viewModelScope.launch {
            settingsRepo.setServerPort(port)
            ServerRuntimeHub.updateStatus { it.copy(port = port.coerceIn(1024, 65535)) }
            postMessage("Port updated to $port (restart server to apply)")
        }
    }

    fun clearLogs() {
        ServerRuntimeHub.clearLogs()
    }

    // -------------------------------------------------------------------------
    // SMB / Samba Network Shares Client
    // -------------------------------------------------------------------------

    fun scanLanForSmb() {
        viewModelScope.launch {
            smbDiscovery.scanLocalSubnetSmb()
        }
    }

    fun saveAndConnectSmb(profile: SmbConnectionProfile) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val exists = current.smbProfiles.any { it.id == profile.id }
            val updated = if (exists) {
                current.smbProfiles.map { if (it.id == profile.id) profile else it }
            } else {
                current.smbProfiles + profile
            }
            settingsRepo.saveSmbProfiles(updated)
            connectSmbProfile(profile)
        }
    }

    fun deleteSmbProfile(profileId: String) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            settingsRepo.saveSmbProfiles(current.smbProfiles.filterNot { it.id == profileId })
        }
    }

    fun connectSmbProfile(profile: SmbConnectionProfile) {
        viewModelScope.launch {
            _smbUiState.update { it.copy(isConnecting = true, errorMessage = null) }
            val res = smbClient.connect(profile)
            if (res.isSuccess) {
                _smbUiState.update {
                    it.copy(
                        activeProfile = profile,
                        currentPath = "",
                        isConnecting = false,
                        errorMessage = null
                    )
                }
                browseSmbPath("")
            } else {
                _smbUiState.update {
                    it.copy(
                        isConnecting = false,
                        errorMessage = res.exceptionOrNull()?.message ?: "Connection failed"
                    )
                }
            }
        }
    }

    fun disconnectSmb() {
        viewModelScope.launch {
            smbClient.disconnect()
            _smbUiState.value = SmbUiState()
        }
    }

    fun browseSmbPath(path: String) {
        viewModelScope.launch {
            _smbUiState.update { it.copy(isLoadingFiles = true, errorMessage = null) }
            val res = smbClient.listDirectory(path)
            if (res.isSuccess) {
                _smbUiState.update {
                    it.copy(
                        currentPath = path,
                        files = res.getOrDefault(emptyList()),
                        isLoadingFiles = false
                    )
                }
            } else {
                _smbUiState.update {
                    it.copy(
                        isLoadingFiles = false,
                        errorMessage = res.exceptionOrNull()?.message ?: "Failed to list directory"
                    )
                }
            }
        }
    }

    fun createSmbFolder(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val path = _smbUiState.value.currentPath
            val res = smbClient.createDirectory(path, name)
            if (res.isSuccess) {
                browseSmbPath(path)
                postMessage("Created SMB folder \"$name\"")
            } else {
                postMessage(res.exceptionOrNull()?.message ?: "Failed to create SMB folder")
            }
        }
    }

    fun deleteSmbItem(item: SmbFileItem) {
        viewModelScope.launch {
            val res = smbClient.deleteItem(item.fullPath, item.isDirectory)
            if (res.isSuccess) {
                browseSmbPath(_smbUiState.value.currentPath)
                postMessage("Deleted ${item.name}")
            } else {
                postMessage(res.exceptionOrNull()?.message ?: "Delete failed")
            }
        }
    }

    fun uploadUriToSmb(uri: Uri) {
        viewModelScope.launch {
            val profile = _smbUiState.value.activeProfile ?: return@launch
            val fileName = resolveDisplayName(uri) ?: "upload_${System.currentTimeMillis()}"
            val path = _smbUiState.value.currentPath
            _smbUiState.update { it.copy(transferProgressText = "Uploading $fileName to ${profile.shareName}...") }
            val res = withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    smbClient.uploadFile(path, fileName, input)
                } ?: Result.failure(IllegalStateException("Cannot open source file"))
            }
            _smbUiState.update { it.copy(transferProgressText = null) }
            if (res.isSuccess) {
                val bytes = res.getOrDefault(0L)
                ServerRuntimeHub.addTransferLog(
                    TransferLogEntry(
                        id = UUID.randomUUID().toString(),
                        fileName = fileName,
                        direction = TransferDirection.UPLOAD,
                        protocol = TransferProtocol.SMB,
                        sizeBytes = bytes,
                        encrypted = false,
                        timestampMillis = System.currentTimeMillis(),
                        clientInfo = "${profile.host}/${profile.shareName}"
                    )
                )
                browseSmbPath(path)
                postMessage("Uploaded $fileName to SMB share")
            } else {
                postMessage("SMB upload failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun downloadSmbFileToUri(item: SmbFileItem, destUri: Uri) {
        viewModelScope.launch {
            val profile = _smbUiState.value.activeProfile ?: return@launch
            _smbUiState.update { it.copy(transferProgressText = "Downloading ${item.name}...") }
            val res = withContext(Dispatchers.IO) {
                appContext.contentResolver.openOutputStream(destUri, "w")?.use { out ->
                    smbClient.downloadFile(item.fullPath, out)
                } ?: Result.failure(IllegalStateException("Cannot open destination file"))
            }
            _smbUiState.update { it.copy(transferProgressText = null) }
            if (res.isSuccess) {
                ServerRuntimeHub.addTransferLog(
                    TransferLogEntry(
                        id = UUID.randomUUID().toString(),
                        fileName = item.name,
                        direction = TransferDirection.DOWNLOAD,
                        protocol = TransferProtocol.SMB,
                        sizeBytes = res.getOrDefault(item.sizeBytes),
                        encrypted = false,
                        timestampMillis = System.currentTimeMillis(),
                        clientInfo = "${profile.host}/${profile.shareName}"
                    )
                )
                postMessage("Saved ${item.name}")
            } else {
                postMessage("Download failed: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun downloadSmbFileToActiveSharedFolder(item: SmbFileItem) {
        viewModelScope.launch {
            val current = settingsRepo.settingsFlow.first()
            val active = current.sharedFolders.firstOrNull { it.id == current.activeFolderId }
            if (active == null) {
                postMessage("Select a local shared folder in Share Hub first")
                return@launch
            }
            val profile = _smbUiState.value.activeProfile ?: return@launch
            _smbUiState.update { it.copy(transferProgressText = "Syncing ${item.name} to ${active.displayName}...") }
            val handle = withContext(Dispatchers.IO) {
                storage.openOutputWriteHandle(active.uriString, "", item.name)
            }
            if (handle == null) {
                _smbUiState.update { it.copy(transferProgressText = null) }
                postMessage("Could not create ${item.name} in ${active.displayName}")
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                handle.outputStream.use { out ->
                    smbClient.downloadFile(item.fullPath, out)
                }
            }
            _smbUiState.update { it.copy(transferProgressText = null) }
            if (result.isSuccess) {
                val copiedBytes = result.getOrDefault(item.sizeBytes)
                ServerRuntimeHub.addTransferLog(
                    TransferLogEntry(
                        id = UUID.randomUUID().toString(),
                        fileName = item.name,
                        direction = TransferDirection.DOWNLOAD,
                        protocol = TransferProtocol.SMB,
                        sizeBytes = copiedBytes,
                        encrypted = false,
                        timestampMillis = System.currentTimeMillis(),
                        clientInfo = "${profile.host}/${profile.shareName}"
                    )
                )
                refreshLocalBrowser(_localBrowserPath.value)
                postMessage("Synced ${item.name} into ${active.displayName}")
            } else {
                withContext(Dispatchers.IO) { handle.documentFile.delete() }
                postMessage("Failed to sync ${item.name}: ${result.exceptionOrNull()?.message}")
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
