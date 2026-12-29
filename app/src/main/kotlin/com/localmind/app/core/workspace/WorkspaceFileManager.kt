package com.localmind.app.core.workspace

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SAF-scoped file operations strictly confined to the user-granted directory
 * tree URI. Uses Android's built-in [DocumentsContract] with no extra library.
 */
class WorkspaceFileManager(
    private val context: Context,
) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** Resolves a human-readable folder name from a SAF tree URI. */
    fun resolveFolderName(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return treeUri.lastPathSegment.orEmpty().ifBlank { "Workspace" }
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val queried = querySingleString(docUri, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        if (!queried.isNullOrBlank()) return queried
        return docId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Workspace" }
    }

    fun takePersistableGrant(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(treeUri, flags) }
            .onFailure {
                runCatching {
                    resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
    }

    fun releasePersistableGrant(treeUriString: String) {
        val uri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.releasePersistableUriPermission(uri, flags) }
    }

    suspend fun listDirectory(
        treeUriString: String,
        relativePath: String = "",
    ): Result<List<WorkspaceEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = WorkspacePathValidator.normalizeRelativePath(relativePath)
                ?: throw IllegalArgumentException("Invalid relative path: $relativePath")
            val treeUri = Uri.parse(treeUriString)
            val parentDocId = resolveDocumentId(treeUri, normalized)
                ?: throw IllegalArgumentException(
                    if (normalized.isEmpty()) "Workspace folder cannot be opened."
                    else "Folder not found: $normalized",
                )
            val entries = queryChildren(treeUri, parentDocId, normalized)
            entries.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }

    suspend fun readTextFile(
        treeUriString: String,
        relativePath: String,
        maxChars: Int = MAX_READ_CHARS,
    ): Result<Pair<String, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = WorkspacePathValidator.normalizeRelativePath(relativePath)
                ?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Invalid file path: $relativePath")
            val treeUri = Uri.parse(treeUriString)
            val docId = resolveDocumentId(treeUri, normalized)
                ?: throw IllegalArgumentException("File not found: $normalized")
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val mime = querySingleString(docUri, DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                throw IllegalArgumentException("$normalized is a folder, not a file.")
            }
            readTextFromUri(docUri, maxChars)
        }
    }

    /** Creates or replaces a UTF-8 text file inside the workspace (creating parent dirs as needed). */
    suspend fun writeTextFile(
        treeUriString: String,
        relativePath: String,
        content: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val segments = WorkspacePathValidator.segments(relativePath)
                ?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Invalid file path: $relativePath")
            val treeUri = Uri.parse(treeUriString)
            var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)

            // Walk/create parent directories.
            for (dirName in segments.dropLast(1)) {
                val existing = findChild(treeUri, currentDocId, dirName)
                currentDocId = when {
                    existing == null -> {
                        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                        val created = DocumentsContract.createDocument(
                            resolver,
                            parentUri,
                            DocumentsContract.Document.MIME_TYPE_DIR,
                            dirName,
                        ) ?: throw IllegalStateException("Could not create folder '$dirName'.")
                        DocumentsContract.getDocumentId(created)
                    }
                    existing.isDirectory -> existing.documentId
                    else -> throw IllegalStateException("'$dirName' already exists as a file.")
                }
            }

            val fileName = segments.last()
            val existingFile = findChild(treeUri, currentDocId, fileName)
            val targetUri = if (existingFile != null) {
                if (existingFile.isDirectory) {
                    throw IllegalStateException("'$relativePath' is a folder, not a file.")
                }
                DocumentsContract.buildDocumentUriUsingTree(treeUri, existingFile.documentId)
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                DocumentsContract.createDocument(
                    resolver,
                    parentUri,
                    guessMimeType(fileName),
                    fileName,
                ) ?: throw IllegalStateException("Could not create file '$fileName'.")
            }

            val bytes = content.toByteArray(Charsets.UTF_8)
            val stream = resolver.openOutputStream(targetUri, "wt")
                ?: resolver.openOutputStream(targetUri, "w")
                ?: throw IllegalStateException("Could not open '$relativePath' for writing.")
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            if (existingFile != null) "updated" else "created"
        }
    }

    suspend fun deleteEntry(
        treeUriString: String,
        relativePath: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = WorkspacePathValidator.normalizeRelativePath(relativePath)
                ?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Invalid path: $relativePath")
            val treeUri = Uri.parse(treeUriString)
            val docId = resolveDocumentId(treeUri, normalized)
                ?: throw IllegalArgumentException("Not found: $normalized")
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val deleted = DocumentsContract.deleteDocument(resolver, docUri)
            if (!deleted) {
                throw IllegalStateException("Could not delete '$normalized'.")
            }
        }
    }

    /** Searches filenames and UTF-8 text contents inside the workspace with safe bounds. */
    suspend fun searchWorkspace(
        treeUriString: String,
        query: String,
        maxMatches: Int = MAX_SEARCH_MATCHES,
    ): Result<List<WorkspaceSearchMatch>> = withContext(Dispatchers.IO) {
        runCatching {
            val needle = query.trim()
            if (needle.isEmpty()) throw IllegalArgumentException("Search query cannot be empty.")
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val matches = mutableListOf<WorkspaceSearchMatch>()
            var visitedFiles = 0

            val queue = ArrayDeque<Pair<String, String>>()
            queue += rootDocId to ""

            while (queue.isNotEmpty() && matches.size < maxMatches && visitedFiles < MAX_SEARCH_FILES) {
                val (dirId, relPath) = queue.removeFirst()
                val children = queryChildren(treeUri, dirId, relPath)
                for (entry in children) {
                    if (matches.size >= maxMatches) break
                    if (entry.isDirectory) {
                        if (entry.name !in SKIPPED_DIRS) {
                            queue += entry.documentId to entry.relativePath
                        }
                        continue
                    }
                    if (entry.name.contains(needle, ignoreCase = true)) {
                        matches += WorkspaceSearchMatch(
                            relativePath = entry.relativePath,
                            preview = "filename match",
                        )
                        if (matches.size >= maxMatches) break
                    }
                    if (visitedFiles < MAX_SEARCH_FILES && entry.sizeBytes <= MAX_SEARCH_FILE_BYTES && isLikelyText(entry)) {
                        visitedFiles++
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
                        val text = runCatching { readTextFromUri(docUri, MAX_SEARCH_FILE_BYTES.toInt()).first }
                            .getOrNull() ?: continue
                        val lines = text.lineSequence()
                        lines.forEachIndexed { idx, line ->
                            if (matches.size < maxMatches && line.contains(needle, ignoreCase = true)) {
                                matches += WorkspaceSearchMatch(
                                    relativePath = entry.relativePath,
                                    lineNumber = idx + 1,
                                    preview = line.trim().take(140),
                                )
                            }
                        }
                    }
                }
            }
            matches
        }
    }

    /** Reads a user-picked SAF document URI for chat file attachments. */
    suspend fun readAttachment(
        uri: Uri,
        maxChars: Int = MAX_ATTACHMENT_CHARS,
    ): Result<ChatAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            val name = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty().ifBlank { "attachment.txt" }
            val (content, truncated) = readTextFromUri(uri, maxChars)
            ChatAttachment(
                name = name,
                content = content,
                truncated = truncated,
            )
        }
    }

    private fun resolveDocumentId(treeUri: Uri, normalizedRelativePath: String): String? {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        if (normalizedRelativePath.isEmpty()) return currentDocId
        for (segment in normalizedRelativePath.split('/')) {
            val child = findChild(treeUri, currentDocId, segment) ?: return null
            currentDocId = child.documentId
        }
        return currentDocId
    }

    private fun findChild(treeUri: Uri, parentDocId: String, name: String): WorkspaceEntry? =
        queryChildren(treeUri, parentDocId, "").firstOrNull { it.name == name }

    private fun queryChildren(
        treeUri: Uri,
        parentDocId: String,
        parentRelativePath: String,
    ): List<WorkspaceEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val result = mutableListOf<WorkspaceEntry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else continue
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                val relPath = if (parentRelativePath.isEmpty()) name else "$parentRelativePath/$name"
                result += WorkspaceEntry(
                    name = name,
                    relativePath = relPath,
                    documentId = docId,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    sizeBytes = size,
                    lastModified = modified,
                    mimeType = mime,
                )
            }
        }
        return result
    }

    private fun readTextFromUri(uri: Uri, maxChars: Int): Pair<String, Boolean> {
        val stream = resolver.openInputStream(uri)
            ?: throw IllegalStateException("File cannot be read.")
        return stream.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(4096)
            val sb = StringBuilder()
            var truncated = false
            while (true) {
                val read = reader.read(buffer)
                if (read < 0) break
                val remaining = maxChars - sb.length
                if (read > remaining) {
                    if (remaining > 0) sb.append(buffer, 0, remaining)
                    truncated = true
                    break
                }
                sb.append(buffer, 0, read)
                if (sb.length >= maxChars) {
                    truncated = reader.read() >= 0
                    break
                }
            }
            sb.toString() to truncated
        }
    }

    private fun querySingleString(uri: Uri, column: String): String? =
        runCatching {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        }.getOrNull()

    private fun queryDisplayName(uri: Uri): String? =
        querySingleString(uri, OpenableColumns.DISPLAY_NAME)

    private fun isLikelyText(entry: WorkspaceEntry): Boolean {
        val mime = entry.mimeType.lowercase()
        if (mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("javascript")) {
            return true
        }
        val ext = entry.name.substringAfterLast('.', "").lowercase()
        return ext in TEXT_EXTENSIONS
    }

    private fun guessMimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "md" -> "text/markdown"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs" -> "text/javascript"
        "kt", "kts", "java", "py", "ts", "tsx", "jsx", "c", "cpp", "h", "hpp", "rs", "go", "sh", "yaml", "yml", "toml", "gradle", "txt", "ini", "cfg", "properties", "sql", "csv" -> "text/plain"
        else -> "text/plain"
    }

    companion object {
        const val MAX_READ_CHARS = 8_000
        const val MAX_ATTACHMENT_CHARS = 24_000
        const val MAX_SEARCH_MATCHES = 30
        const val MAX_SEARCH_FILES = 80
        const val MAX_SEARCH_FILE_BYTES = 128_000L

        private val SKIPPED_DIRS = setOf(".git", "node_modules", "build", ".gradle", ".idea", "__pycache__", "dist")

        private val TEXT_EXTENSIONS = setOf(
            "txt", "md", "kt", "kts", "java", "py", "js", "mjs", "ts", "tsx", "jsx",
            "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "properties", "gradle",
            "c", "cpp", "cc", "h", "hpp", "rs", "go", "sh", "bash", "zsh", "html", "htm",
            "css", "scss", "sql", "csv", "env", "gitignore", "dockerfile", "makefile",
        )
    }
}

/** One text file attached to a user chat prompt. */
data class ChatAttachment(
    val name: String,
    val content: String,
    val truncated: Boolean = false,
) {
    /** Formats the attachment cleanly for the model prompt. */
    fun formatForPrompt(): String = buildString {
        append("--- Attached file: ").append(name)
        if (truncated) append(" (truncated)")
        append(" ---\n")
        append(content.trimEnd())
        append("\n--- End of ").append(name).append(" ---")
    }
}
