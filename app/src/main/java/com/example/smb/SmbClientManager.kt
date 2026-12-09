package com.example.smb

import com.example.model.SmbConnectionProfile
import com.example.model.SmbFileItem
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

class SmbClientManager {

    private var client: SMBClient? = null
    private var connection: Connection? = null
    private var session: Session? = null
    private var diskShare: DiskShare? = null

    val isConnected: Boolean
        get() = diskShare != null && (connection?.isConnected == true)

    suspend fun connect(profile: SmbConnectionProfile): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            disconnectInternal()
            val config = SmbConfig.builder()
                .withTimeout(12, TimeUnit.SECONDS)
                .withSoTimeout(20, TimeUnit.SECONDS)
                .build()
            val smbClient = SMBClient(config)
            val conn = smbClient.connect(profile.host.trim(), profile.port)
            val auth = when {
                profile.useGuest -> AuthenticationContext.guest()
                profile.username.isBlank() -> AuthenticationContext.anonymous()
                else -> AuthenticationContext(
                    profile.username.trim(),
                    profile.password.toCharArray(),
                    profile.domain.trim().ifEmpty { null }
                )
            }
            val sess = conn.authenticate(auth)
            val share = sess.connectShare(profile.shareName.trim()) as? DiskShare
                ?: throw IllegalStateException("Target share is not a disk share")

            client = smbClient
            connection = conn
            session = sess
            diskShare = share
        }.onFailure {
            disconnectInternal()
        }
    }

    suspend fun listDirectory(path: String): Result<List<SmbFileItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val share = diskShare ?: throw IllegalStateException("Not connected to SMB share")
            val smbPath = normalizeSmbPath(path)
            val entries = share.list(smbPath)
            entries.mapNotNull { info ->
                val name = info.fileName ?: return@mapNotNull null
                if (name == "." || name == "..") return@mapNotNull null
                val isDir = (info.fileAttributes and FILE_ATTR_DIRECTORY) != 0L
                val childPath = if (smbPath.isEmpty()) name else "$smbPath\\$name"
                SmbFileItem(
                    name = name,
                    fullPath = childPath,
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else info.endOfFile,
                    lastModified = info.lastWriteTime?.toEpochMillis() ?: 0L
                )
            }.sortedWith(compareBy<SmbFileItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }

    suspend fun createDirectory(parentPath: String, folderName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val share = diskShare ?: throw IllegalStateException("Not connected to SMB share")
            val base = normalizeSmbPath(parentPath)
            val target = if (base.isEmpty()) folderName.trim() else "$base\\${folderName.trim()}"
            share.mkdir(target)
        }
    }

    suspend fun deleteItem(fullPath: String, isDirectory: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val share = diskShare ?: throw IllegalStateException("Not connected to SMB share")
            val smbPath = normalizeSmbPath(fullPath)
            if (isDirectory) {
                share.rmdir(smbPath, true)
            } else {
                share.rm(smbPath)
            }
        }
    }

    suspend fun downloadFile(
        remoteFullPath: String,
        outputStream: OutputStream,
        onProgress: (Long) -> Unit = {}
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val share = diskShare ?: throw IllegalStateException("Not connected to SMB share")
            val smbPath = normalizeSmbPath(remoteFullPath)
            share.openFile(
                smbPath,
                EnumSet.of(AccessMask.GENERIC_READ),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                null
            ).use { file ->
                var total = 0L
                val buffer = ByteArray(64 * 1024)
                file.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        outputStream.write(buffer, 0, read)
                        total += read
                        onProgress(total)
                    }
                    outputStream.flush()
                }
                total
            }
        }
    }

    suspend fun uploadFile(
        parentPath: String,
        fileName: String,
        inputStream: InputStream,
        onProgress: (Long) -> Unit = {}
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val share = diskShare ?: throw IllegalStateException("Not connected to SMB share")
            val base = normalizeSmbPath(parentPath)
            val targetPath = if (base.isEmpty()) fileName else "$base\\$fileName"
            share.openFile(
                targetPath,
                EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.GENERIC_READ),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                null
            ).use { file ->
                var total = 0L
                val buffer = ByteArray(64 * 1024)
                file.outputStream.use { out ->
                    while (true) {
                        val read = inputStream.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                        onProgress(total)
                    }
                    out.flush()
                }
                total
            }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        disconnectInternal()
    }

    private fun disconnectInternal() {
        try { diskShare?.close() } catch (_: Exception) {}
        try { session?.close() } catch (_: Exception) {}
        try { connection?.close() } catch (_: Exception) {}
        try { client?.close() } catch (_: Exception) {}
        diskShare = null
        session = null
        connection = null
        client = null
    }

    private fun normalizeSmbPath(path: String): String {
        return path.replace('/', '\\').trim('\\')
    }

    companion object {
        private const val FILE_ATTR_DIRECTORY = 0x10L
    }
}
