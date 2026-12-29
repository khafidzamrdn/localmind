package com.localmind.app.core.workspace

/** Persisted grant to a single user-selected folder via Android SAF. */
data class WorkspaceGrant(
    val treeUri: String,
    val displayName: String,
    val grantedAt: Long,
    val fileToolsEnabled: Boolean = true,
)

/** One file or directory entry inside the granted workspace. */
data class WorkspaceEntry(
    val name: String,
    val relativePath: String,
    val documentId: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val mimeType: String,
)

/** One match returned by workspace search. */
data class WorkspaceSearchMatch(
    val relativePath: String,
    val lineNumber: Int? = null,
    val preview: String,
)

/**
 * Pure-Kotlin relative path sanitizer ensuring workspace tools can never escape
 * the user-granted SAF directory tree.
 */
object WorkspacePathValidator {

    /**
     * Normalizes a relative path into clean slash-separated segments.
     * Returns `null` if the path attempts directory traversal (`..`), is
     * absolute, or contains invalid characters. Empty / `.` maps to `""` (root).
     */
    fun normalizeRelativePath(raw: String?): String? {
        if (raw == null) return ""
        val trimmed = raw.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "./") return ""
        if (trimmed.startsWith("/") || trimmed.contains('\u0000')) return null
        // Reject Windows drive letters like "C:/foo".
        if (Regex("^[A-Za-z]:").containsMatchIn(trimmed)) return null

        val parts = trimmed.split('/')
        val clean = mutableListOf<String>()
        for (part in parts) {
            when {
                part.isEmpty() || part == "." -> continue
                part == ".." -> return null
                else -> clean += part
            }
        }
        return clean.joinToString("/")
    }

    fun segments(raw: String?): List<String>? {
        val normalized = normalizeRelativePath(raw) ?: return null
        return if (normalized.isEmpty()) emptyList() else normalized.split('/')
    }

    fun isSafeRelativePath(raw: String?): Boolean = normalizeRelativePath(raw) != null

    /** True if [raw] points to a non-root file path inside the workspace. */
    fun isSafeFilePath(raw: String?): Boolean {
        val normalized = normalizeRelativePath(raw) ?: return false
        return normalized.isNotEmpty()
    }

    fun parentPath(relativePath: String): String {
        val normalized = normalizeRelativePath(relativePath).orEmpty()
        val slash = normalized.lastIndexOf('/')
        return if (slash < 0) "" else normalized.substring(0, slash)
    }
}
