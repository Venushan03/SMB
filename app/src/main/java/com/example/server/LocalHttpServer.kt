package com.example.server

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.example.crypto.E2eeCryptoManager
import com.example.model.TransferDirection
import com.example.model.TransferLogEntry
import com.example.model.TransferProtocol
import com.example.storage.SharedFolderStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalHttpServer(
    private val context: Context,
    private val storage: SharedFolderStorage,
    private val onSessionCountChanged: (Int) -> Unit,
    private val onTransferLogged: (TransferLogEntry) -> Unit
) {
    data class Session(
        val token: String,
        val aesKey: ByteArray,
        val clientIp: String,
        val createdAt: Long
    )

    data class ChallengeNonce(
        val nonceHex: String,
        val createdAt: Long
    )

    class PendingUpload(
        val uploadId: String,
        val fileName: String,
        val documentFile: DocumentFile,
        val outputStream: BufferedOutputStream,
        val encrypted: Boolean,
        val sessionToken: String,
        val clientIp: String,
        val createdAt: Long = System.currentTimeMillis(),
        @Volatile var bytesWritten: Long = 0L
    )

    private var scope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile private var currentPin: String = "0000"
    @Volatile private var activeFolderUri: String? = null
    @Volatile private var activeFolderName: String = "No Folder Selected"
    @Volatile private var e2eeEnabled: Boolean = true
    @Volatile private var saltBytes: ByteArray = E2eeCryptoManager.generateRandomBytes(16)

    private val pendingNonces = ConcurrentHashMap<String, ChallengeNonce>()
    private val activeSessions = ConcurrentHashMap<String, Session>()
    private val activeUploads = ConcurrentHashMap<String, PendingUpload>()

    private val webUiBytes: ByteArray by lazy {
        context.assets.open("web_ui.html").use { it.readBytes() }
    }

    fun updateConfig(
        pin: String,
        folderUri: String?,
        folderName: String,
        e2ee: Boolean,
        invalidateSessions: Boolean = false
    ) {
        val pinChanged = currentPin != pin
        currentPin = pin
        activeFolderUri = folderUri
        activeFolderName = folderName.ifBlank { "No Folder Selected" }
        e2eeEnabled = e2ee
        if (pinChanged || invalidateSessions) {
            saltBytes = E2eeCryptoManager.generateRandomBytes(16)
            activeSessions.clear()
            pendingNonces.clear()
            abortAllUploads()
            onSessionCountChanged(0)
        }
    }

    fun start(port: Int) {
        stop()
        val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = serverScope
        val socket = ServerSocket(port, 64, InetAddress.getByName("0.0.0.0"))
        serverSocket = socket

        acceptJob = serverScope.launch {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch { handleClient(client) }
                } catch (_: Throwable) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        scope?.cancel()
        scope = null
        activeSessions.clear()
        pendingNonces.clear()
        abortAllUploads()
        onSessionCountChanged(0)
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { sock ->
                sock.soTimeout = 180_000
                sock.tcpNoDelay = true
                val input = BufferedInputStream(sock.getInputStream(), 64 * 1024)
                val output = BufferedOutputStream(sock.getOutputStream(), 64 * 1024)
                val clientIp = sock.inetAddress?.hostAddress ?: "unknown"

                val req = readHttpRequest(input) ?: return
                var responseStarted = false
                try {
                    routeRequest(req, clientIp, output) { responseStarted = true }
                } catch (t: Throwable) {
                    if (!responseStarted) {
                        runCatching {
                            sendJson(
                                output,
                                500,
                                JSONObject().put("error", t.message ?: "Transfer error")
                            )
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val headerBytes = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b == -1) return null
            headerBytes.write(b)
            if (headerBytes.size() > 64 * 1024) return null
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) 4 else 0
                else -> 0
            }
            if (state == 4) break
        }

        val headerStr = headerBytes.toString(Charsets.UTF_8.name())
        val lines = headerStr.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val requestLine = lines[0].split(" ")
        if (requestLine.size < 2) return null
        val method = requestLine[0].uppercase()
        val rawTarget = requestLine[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
        val query = parseQuery(queryStr)

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon > 0) {
                val k = lines[i].substring(0, colon).trim().lowercase()
                val v = lines[i].substring(colon + 1).trim()
                headers[k] = v
            }
        }

        val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        if (contentLength > 16L * 1024L * 1024L) {
            // Reject single unchunked bodies > 16MB; chunked upload API handles arbitrary sizes
            return HttpRequest(method, path, query, headers, ByteArray(0))
        }
        val body = if (contentLength > 0L) {
            readExactBytes(input, contentLength.toInt())
        } else {
            ByteArray(0)
        }
        return HttpRequest(method, path, query, headers, body)
    }

    private fun readExactBytes(input: InputStream, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(result, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) result else result.copyOf(offset)
    }

    private fun parseQuery(queryStr: String): Map<String, String> {
        if (queryStr.isEmpty()) return emptyMap()
        val map = HashMap<String, String>()
        queryStr.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun routeRequest(
        req: HttpRequest,
        clientIp: String,
        out: OutputStream,
        markResponseStarted: () -> Unit
    ) {
        if (req.method == "OPTIONS") {
            markResponseStarted()
            sendEmpty(out, 204)
            return
        }

        if (req.method == "GET" && (req.path == "/" || req.path == "/index.html")) {
            markResponseStarted()
            sendBytes(out, 200, "text/html; charset=utf-8", webUiBytes)
            return
        }

        if (req.method == "GET" && req.path == "/api/info") {
            pruneOldNonces()
            pruneStaleUploads()
            val nonceHex = E2eeCryptoManager.generateHexToken(16)
            pendingNonces[nonceHex] = ChallengeNonce(nonceHex, System.currentTimeMillis())
            val info = JSONObject().apply {
                put("app", "VenuShare")
                put("developer", "Venushan")
                put("activeFolderName", activeFolderName)
                put("hasFolder", activeFolderUri != null)
                put("e2eeEnabled", e2eeEnabled)
                put("chunkSize", E2eeCryptoManager.STREAM_CHUNK_SIZE)
                put("salt", E2eeCryptoManager.toHex(saltBytes))
                put("nonce", nonceHex)
            }
            markResponseStarted()
            sendJson(out, 200, info)
            return
        }

        if (req.method == "POST" && req.path == "/api/auth/verify") {
            val json = JSONObject(String(req.body, Charsets.UTF_8))
            val nonceHex = json.optString("nonce", "")
            val proofHex = json.optString("proof", "")
            val challenge = pendingNonces.remove(nonceHex)
            if (challenge == null || System.currentTimeMillis() - challenge.createdAt > 120_000L) {
                markResponseStarted()
                sendJson(out, 401, JSONObject().put("error", "Expired challenge"))
                return
            }
            val derivedKey = E2eeCryptoManager.verifyChallengeProof(
                pin = currentPin,
                saltHex = E2eeCryptoManager.toHex(saltBytes),
                nonceHex = nonceHex,
                clientProofHex = proofHex
            )
            if (derivedKey == null) {
                markResponseStarted()
                sendJson(out, 401, JSONObject().put("error", "Invalid PIN"))
                return
            }
            val token = E2eeCryptoManager.generateHexToken(24)
            activeSessions[token] = Session(token, derivedKey, clientIp, System.currentTimeMillis())
            onSessionCountChanged(activeSessions.size)
            val resp = JSONObject().apply {
                put("token", token)
                put("fingerprint", E2eeCryptoManager.keyFingerprint(derivedKey))
            }
            markResponseStarted()
            sendJson(out, 200, resp)
            return
        }

        if (req.method == "POST" && req.path == "/api/auth/logout") {
            val token = extractToken(req)
            if (token != null) {
                activeSessions.remove(token)
                onSessionCountChanged(activeSessions.size)
            }
            markResponseStarted()
            sendJson(out, 200, JSONObject().put("ok", true))
            return
        }

        val session = authenticate(req)
        if (session == null) {
            markResponseStarted()
            sendJson(out, 401, JSONObject().put("error", "Unauthorized"))
            return
        }

        val rootUri = activeFolderUri
        if (rootUri == null) {
            markResponseStarted()
            sendJson(out, 400, JSONObject().put("error", "No shared folder selected on host device"))
            return
        }

        when {
            req.method == "GET" && req.path == "/api/files" -> {
                val relPath = req.query["path"] ?: ""
                val items = storage.listFiles(rootUri, relPath)
                val arr = JSONArray()
                items.forEach { item ->
                    arr.put(
                        JSONObject().apply {
                            put("name", item.name)
                            put("relativePath", item.relativePath)
                            put("isDirectory", item.isDirectory)
                            put("sizeBytes", item.sizeBytes)
                            put("lastModified", item.lastModified)
                            put("mimeType", item.mimeType)
                        }
                    )
                }
                markResponseStarted()
                sendJson(out, 200, JSONObject().put("items", arr))
            }

            req.method == "POST" && req.path == "/api/mkdir" -> {
                val json = JSONObject(String(req.body, Charsets.UTF_8))
                val parentPath = json.optString("path", "")
                val name = json.optString("name", "")
                val created = storage.createDirectory(rootUri, parentPath, name)
                markResponseStarted()
                if (created) {
                    sendJson(out, 200, JSONObject().put("ok", true))
                } else {
                    sendJson(out, 400, JSONObject().put("error", "Could not create folder"))
                }
            }

            req.method == "DELETE" && req.path == "/api/files" -> {
                val relPath = req.query["path"] ?: ""
                val deleted = storage.deleteItem(rootUri, relPath)
                markResponseStarted()
                if (deleted) {
                    sendJson(out, 200, JSONObject().put("ok", true))
                } else {
                    sendJson(out, 400, JSONObject().put("error", "Could not delete item"))
                }
            }

            req.method == "GET" && req.path == "/api/download" -> {
                handleStreamingDownload(req, rootUri, session, clientIp, out, markResponseStarted)
            }

            req.method == "POST" && req.path == "/api/upload/init" -> {
                val json = JSONObject(String(req.body, Charsets.UTF_8))
                val parentPath = json.optString("path", "")
                val fileName = json.optString("name", "upload.bin")
                val encrypted = json.optBoolean("encrypted", e2eeEnabled)
                if (e2eeEnabled && !encrypted) {
                    markResponseStarted()
                    sendJson(out, 400, JSONObject().put("error", "E2EE encryption required"))
                    return
                }
                val handle = storage.openOutputWriteHandle(rootUri, parentPath, fileName)
                markResponseStarted()
                if (handle == null) {
                    sendJson(out, 500, JSONObject().put("error", "Could not open target file"))
                    return
                }
                val uploadId = E2eeCryptoManager.generateHexToken(12)
                activeUploads[uploadId] = PendingUpload(
                    uploadId = uploadId,
                    fileName = handle.documentFile.name ?: fileName,
                    documentFile = handle.documentFile,
                    outputStream = BufferedOutputStream(handle.outputStream, 64 * 1024),
                    encrypted = encrypted,
                    sessionToken = session.token,
                    clientIp = clientIp
                )
                sendJson(out, 200, JSONObject().put("uploadId", uploadId))
            }

            req.method == "POST" && req.path == "/api/upload/chunk" -> {
                val uploadId = req.query["uploadId"] ?: ""
                val pending = activeUploads[uploadId]
                if (pending == null || pending.sessionToken != session.token) {
                    markResponseStarted()
                    sendJson(out, 404, JSONObject().put("error", "Upload session not found"))
                    return
                }
                val plainChunk = if (pending.encrypted) {
                    try {
                        E2eeCryptoManager.decryptAesGcm(session.aesKey, req.body)
                    } catch (_: Throwable) {
                        markResponseStarted()
                        sendJson(out, 400, JSONObject().put("error", "Chunk E2EE decryption failed"))
                        return
                    }
                } else {
                    req.body
                }
                synchronized(pending) {
                    pending.outputStream.write(plainChunk)
                    pending.bytesWritten += plainChunk.size
                }
                markResponseStarted()
                sendJson(
                    out,
                    200,
                    JSONObject().put("ok", true).put("bytesWritten", pending.bytesWritten)
                )
            }

            req.method == "POST" && req.path == "/api/upload/finish" -> {
                val uploadId = req.query["uploadId"] ?: ""
                val pending = activeUploads.remove(uploadId)
                markResponseStarted()
                if (pending == null || pending.sessionToken != session.token) {
                    sendJson(out, 404, JSONObject().put("error", "Upload session not found"))
                    return
                }
                synchronized(pending) {
                    pending.outputStream.flush()
                    pending.outputStream.close()
                }
                sendJson(
                    out,
                    200,
                    JSONObject().put("ok", true).put("bytesWritten", pending.bytesWritten)
                )
                onTransferLogged(
                    TransferLogEntry(
                        id = UUID.randomUUID().toString(),
                        fileName = pending.fileName,
                        direction = TransferDirection.UPLOAD,
                        protocol = if (pending.encrypted) TransferProtocol.WEB_E2EE else TransferProtocol.WEB_LAN,
                        sizeBytes = pending.bytesWritten,
                        encrypted = pending.encrypted,
                        timestampMillis = System.currentTimeMillis(),
                        clientInfo = pending.clientIp
                    )
                )
            }

            req.method == "POST" && req.path == "/api/upload/abort" -> {
                val uploadId = req.query["uploadId"] ?: ""
                val pending = activeUploads.remove(uploadId)
                if (pending != null) {
                    closeAndDeletePending(pending)
                }
                markResponseStarted()
                sendJson(out, 200, JSONObject().put("ok", true))
            }

            req.method == "POST" && req.path == "/api/upload" -> {
                val parentPath = req.query["path"] ?: ""
                val encodedName = req.headers["x-file-name"] ?: req.query["name"] ?: "upload.bin"
                val fileName = runCatching { URLDecoder.decode(encodedName, "UTF-8") }.getOrDefault(encodedName)
                val isEncrypted = req.headers["x-venushare-e2ee"] == "1"
                if (e2eeEnabled && !isEncrypted) {
                    markResponseStarted()
                    sendJson(out, 400, JSONObject().put("error", "E2EE encryption required"))
                    return
                }
                val plainBytes = if (isEncrypted) {
                    try {
                        E2eeCryptoManager.decryptAesGcm(session.aesKey, req.body)
                    } catch (_: Throwable) {
                        markResponseStarted()
                        sendJson(out, 400, JSONObject().put("error", "E2EE decryption failed"))
                        return
                    }
                } else {
                    req.body
                }
                val ok = storage.writeFile(rootUri, parentPath, fileName, plainBytes)
                markResponseStarted()
                if (ok) {
                    sendJson(out, 200, JSONObject().put("ok", true))
                    onTransferLogged(
                        TransferLogEntry(
                            id = UUID.randomUUID().toString(),
                            fileName = fileName,
                            direction = TransferDirection.UPLOAD,
                            protocol = if (isEncrypted) TransferProtocol.WEB_E2EE else TransferProtocol.WEB_LAN,
                            sizeBytes = plainBytes.size.toLong(),
                            encrypted = isEncrypted,
                            timestampMillis = System.currentTimeMillis(),
                            clientInfo = clientIp
                        )
                    )
                } else {
                    sendJson(out, 500, JSONObject().put("error", "Failed to save file"))
                }
            }

            else -> {
                markResponseStarted()
                sendJson(out, 404, JSONObject().put("error", "Not found"))
            }
        }
    }

    private fun handleStreamingDownload(
        req: HttpRequest,
        rootUri: String,
        session: Session,
        clientIp: String,
        out: OutputStream,
        markResponseStarted: () -> Unit
    ) {
        val relPath = req.query["path"] ?: ""
        val doc = storage.resolveDocument(rootUri, relPath)
        if (doc == null || doc.isDirectory) {
            markResponseStarted()
            sendJson(out, 404, JSONObject().put("error", "File not found"))
            return
        }
        val inputStream = storage.openInputStream(doc)
        if (inputStream == null) {
            markResponseStarted()
            sendJson(out, 500, JSONObject().put("error", "Could not open file stream"))
            return
        }

        val fileSize = doc.length().coerceAtLeast(0L)
        val fileName = doc.name ?: "file"
        val encryptRequested = e2eeEnabled && (req.query["encrypted"] != "0")
        val contentLength = if (encryptRequested) {
            E2eeCryptoManager.computeChunkedStreamLength(fileSize, E2eeCryptoManager.STREAM_CHUNK_SIZE)
        } else {
            fileSize
        }

        val asciiName = fileName.replace(Regex("[^\\x20-\\x7E]"), "_").replace("\"", "")
        val utf8Name = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

        val extraHeaders = mutableMapOf(
            "Content-Disposition" to "attachment; filename=\"$asciiName\"; filename*=UTF-8''$utf8Name",
            "X-Plain-Size" to fileSize.toString()
        )
        if (encryptRequested) {
            extraHeaders["X-VenuShare-E2EE"] = "VSENC2"
        }

        inputStream.use { stream ->
            markResponseStarted()
            sendHeaders(out, 200, "application/octet-stream", contentLength, extraHeaders)

            if (encryptRequested) {
                out.write(E2eeCryptoManager.buildStreamHeader(fileSize, E2eeCryptoManager.STREAM_CHUNK_SIZE))
                val chunkBuf = ByteArray(E2eeCryptoManager.STREAM_CHUNK_SIZE)
                if (fileSize == 0L) {
                    val emptyEnc = E2eeCryptoManager.encryptAesGcmRange(session.aesKey, chunkBuf, 0, 0)
                    out.write(emptyEnc)
                } else {
                    var remaining = fileSize
                    while (remaining > 0L) {
                        val targetRead = minOf(remaining, E2eeCryptoManager.STREAM_CHUNK_SIZE.toLong()).toInt()
                        val actuallyRead = readUpTo(stream, chunkBuf, targetRead)
                        if (actuallyRead <= 0) break
                        val encryptedChunk = E2eeCryptoManager.encryptAesGcmRange(
                            session.aesKey,
                            chunkBuf,
                            0,
                            actuallyRead
                        )
                        out.write(encryptedChunk)
                        remaining -= actuallyRead
                    }
                }
            } else {
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
            out.flush()
        }

        onTransferLogged(
            TransferLogEntry(
                id = UUID.randomUUID().toString(),
                fileName = fileName,
                direction = TransferDirection.DOWNLOAD,
                protocol = if (encryptRequested) TransferProtocol.WEB_E2EE else TransferProtocol.WEB_LAN,
                sizeBytes = fileSize,
                encrypted = encryptRequested,
                timestampMillis = System.currentTimeMillis(),
                clientInfo = clientIp
            )
        )
    }

    private fun readUpTo(stream: InputStream, buffer: ByteArray, targetBytes: Int): Int {
        var total = 0
        while (total < targetBytes) {
            val read = stream.read(buffer, total, targetBytes - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    private fun closeAndDeletePending(pending: PendingUpload) {
        synchronized(pending) {
            runCatching { pending.outputStream.close() }
            runCatching { pending.documentFile.delete() }
        }
    }

    private fun abortAllUploads() {
        val keys = activeUploads.keys.toList()
        keys.forEach { id ->
            activeUploads.remove(id)?.let { closeAndDeletePending(it) }
        }
    }

    private fun pruneStaleUploads() {
        val now = System.currentTimeMillis()
        val staleIds = activeUploads.entries
            .filter { now - it.value.createdAt > 10 * 60_000L }
            .map { it.key }
        staleIds.forEach { id ->
            activeUploads.remove(id)?.let { closeAndDeletePending(it) }
        }
    }

    private fun extractToken(req: HttpRequest): String? {
        val auth = req.headers["authorization"]
        if (auth != null && auth.startsWith("Bearer ", ignoreCase = true)) {
            return auth.substring(7).trim()
        }
        return req.query["token"]
    }

    private fun authenticate(req: HttpRequest): Session? {
        val token = extractToken(req) ?: return null
        return activeSessions[token]
    }

    private fun pruneOldNonces() {
        val now = System.currentTimeMillis()
        pendingNonces.entries.removeIf { now - it.value.createdAt > 120_000L }
    }

    private fun sendJson(out: OutputStream, status: Int, obj: JSONObject) {
        sendBytes(out, status, "application/json; charset=utf-8", obj.toString().toByteArray(Charsets.UTF_8))
    }

    private fun sendEmpty(out: OutputStream, status: Int) {
        val header = "HTTP/1.1 $status ${reasonPhrase(status)}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Headers: Authorization, Content-Type, X-File-Name, X-VenuShare-E2EE\r\n" +
            "Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    private fun sendHeaders(
        out: OutputStream,
        status: Int,
        contentType: String,
        contentLength: Long,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reasonPhrase(status)).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Content-Length: ").append(contentLength).append("\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Expose-Headers: X-VenuShare-E2EE, X-Plain-Size, Content-Disposition\r\n")
        extraHeaders.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    private fun sendBytes(
        out: OutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        sendHeaders(out, status, contentType, body.size.toLong(), extraHeaders)
        out.write(body)
        out.flush()
    }

    private fun reasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        500 -> "Internal Server Error"
        else -> "Status"
    }
}
