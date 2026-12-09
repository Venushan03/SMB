package com.example.storage

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.example.model.LocalFileItem
import java.io.InputStream
import java.io.OutputStream

class SharedFolderStorage(private val context: Context) {

    data class FolderStats(
        val displayName: String,
        val itemCount: Int,
        val totalSizeBytes: Long
    )

    data class OpenWriteHandle(
        val documentFile: DocumentFile,
        val outputStream: OutputStream
    )

    fun inspectTree(uriString: String): FolderStats? {
        val root = DocumentFile.fromTreeUri(context, Uri.parse(uriString)) ?: return null
        if (!root.exists() || !root.isDirectory) return null
        val children = root.listFiles()
        var size = 0L
        children.forEach { child ->
            if (child.isFile) size += child.length()
        }
        return FolderStats(
            displayName = root.name ?: "Shared Folder",
            itemCount = children.size,
            totalSizeBytes = size
        )
    }

    fun listFiles(rootUriString: String, relativePath: String): List<LocalFileItem> {
        val dir = resolveDirectory(rootUriString, relativePath) ?: return emptyList()
        val cleanBase = sanitizeRelativePath(relativePath)
        return dir.listFiles()
            .mapNotNull { doc ->
                val name = doc.name ?: return@mapNotNull null
                val childRel = if (cleanBase.isEmpty()) name else "$cleanBase/$name"
                LocalFileItem(
                    name = name,
                    relativePath = childRel,
                    isDirectory = doc.isDirectory,
                    sizeBytes = if (doc.isDirectory) 0L else doc.length(),
                    lastModified = doc.lastModified(),
                    mimeType = doc.type ?: guessMimeType(name)
                )
            }
            .sortedWith(compareBy<LocalFileItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun resolveDocument(rootUriString: String, relativePath: String): DocumentFile? {
        val root = DocumentFile.fromTreeUri(context, Uri.parse(rootUriString)) ?: return null
        val segments = sanitizeSegments(relativePath)
        var current: DocumentFile? = root
        for (segment in segments) {
            current = current?.findFile(segment) ?: return null
        }
        return current
    }

    fun resolveDirectory(rootUriString: String, relativePath: String): DocumentFile? {
        val doc = resolveDocument(rootUriString, relativePath) ?: return null
        return if (doc.isDirectory) doc else null
    }

    fun openInputStream(doc: DocumentFile): InputStream? {
        return context.contentResolver.openInputStream(doc.uri)
    }

    fun openOutputWriteHandle(
        rootUriString: String,
        parentRelativePath: String,
        fileName: String
    ): OpenWriteHandle? {
        val parent = resolveDirectory(rootUriString, parentRelativePath) ?: return null
        val safeName = sanitizeFileName(fileName)
        if (safeName.isEmpty()) return null
        val existing = parent.findFile(safeName)
        if (existing != null && existing.isFile) {
            existing.delete()
        }
        val mime = guessMimeType(safeName)
        val created = parent.createFile(mime, safeName) ?: return null
        val stream = context.contentResolver.openOutputStream(created.uri, "w") ?: run {
            created.delete()
            return null
        }
        return OpenWriteHandle(created, stream)
    }

    fun writeFile(
        rootUriString: String,
        parentRelativePath: String,
        fileName: String,
        data: ByteArray
    ): Boolean {
        val handle = openOutputWriteHandle(rootUriString, parentRelativePath, fileName) ?: return false
        return handle.outputStream.use { out ->
            out.write(data)
            out.flush()
            true
        }
    }

    fun writeFileStream(
        rootUriString: String,
        parentRelativePath: String,
        fileName: String,
        writer: (OutputStream) -> Unit
    ): Boolean {
        val handle = openOutputWriteHandle(rootUriString, parentRelativePath, fileName) ?: return false
        return handle.outputStream.use { out ->
            writer(out)
            out.flush()
            true
        }
    }

    fun createDirectory(rootUriString: String, parentRelativePath: String, dirName: String): Boolean {
        val parent = resolveDirectory(rootUriString, parentRelativePath) ?: return false
        val safeName = sanitizeFileName(dirName)
        if (safeName.isEmpty()) return false
        if (parent.findFile(safeName) != null) return false
        return parent.createDirectory(safeName) != null
    }

    fun deleteItem(rootUriString: String, relativePath: String): Boolean {
        if (sanitizeSegments(relativePath).isEmpty()) return false
        val target = resolveDocument(rootUriString, relativePath) ?: return false
        return target.delete()
    }

    fun renameItem(rootUriString: String, relativePath: String, newName: String): Boolean {
        if (sanitizeSegments(relativePath).isEmpty()) return false
        val safeNew = sanitizeFileName(newName)
        if (safeNew.isEmpty()) return false
        val target = resolveDocument(rootUriString, relativePath) ?: return false
        return target.renameTo(safeNew)
    }

    companion object {
        fun sanitizeRelativePath(path: String): String {
            return sanitizeSegments(path).joinToString("/")
        }

        fun sanitizeSegments(path: String): List<String> {
            return path.replace('\\', '/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }
        }

        fun sanitizeFileName(name: String): String {
            return name.replace('/', '_')
                .replace('\\', '_')
                .replace("\u0000", "")
                .trim()
                .takeIf { it != "." && it != ".." } ?: ""
        }

        fun guessMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return "application/octet-stream"
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: when (ext) {
                    "kt", "kts", "ts", "tsx", "jsx", "md", "yaml", "yml", "toml", "json", "log", "env" -> "text/plain"
                    "webp" -> "image/webp"
                    "svg" -> "image/svg+xml"
                    "mkv" -> "video/x-matroska"
                    else -> "application/octet-stream"
                }
        }
    }
}
