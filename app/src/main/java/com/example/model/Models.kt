package com.example.model

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SharedFolder(
    val id: String,
    val uriString: String,
    val displayName: String,
    val itemCount: Int = 0,
    val totalSizeBytes: Long = 0L,
    val isActive: Boolean = false
)

data class LocalFileItem(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val mimeType: String
)

data class SmbConnectionProfile(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 445,
    val shareName: String,
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val useGuest: Boolean = false
)

data class DiscoveredNetworkHost(
    val name: String,
    val host: String,
    val port: Int,
    val serviceType: String
)

data class SmbFileItem(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long
)

enum class TransferDirection {
    UPLOAD,
    DOWNLOAD
}

enum class TransferProtocol {
    WEB_E2EE,
    WEB_LAN,
    SMB
}

data class TransferLogEntry(
    val id: String,
    val fileName: String,
    val direction: TransferDirection,
    val protocol: TransferProtocol,
    val sizeBytes: Long,
    val encrypted: Boolean,
    val timestampMillis: Long,
    val clientInfo: String,
    val success: Boolean = true
)

data class ServerStatus(
    val isRunning: Boolean = false,
    val ipAddress: String = "0.0.0.0",
    val port: Int = 8080,
    val pin: String = "0000",
    val activeFolderName: String = "",
    val activeSessions: Int = 0,
    val e2eeEnabled: Boolean = true,
    val keyFingerprint: String = "",
    val mdnsPublished: Boolean = false,
    val lastError: String? = null
) {
    val shareUrl: String
        get() = if (ipAddress != "0.0.0.0") "http://$ipAddress:$port" else "http://127.0.0.1:$port"
}

object FormatUtils {
    private val sizeUnits = arrayOf("B", "KB", "MB", "GB", "TB")
    private val df = DecimalFormat("#,##0.#")

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        var value = bytes.toDouble()
        var idx = 0
        while (value >= 1024.0 && idx < sizeUnits.lastIndex) {
            value /= 1024.0
            idx++
        }
        return "${df.format(value)} ${sizeUnits[idx]}"
    }

    fun formatTimestamp(millis: Long): String {
        if (millis <= 0L) return "—"
        val fmt = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())
        return fmt.format(Date(millis))
    }
}
