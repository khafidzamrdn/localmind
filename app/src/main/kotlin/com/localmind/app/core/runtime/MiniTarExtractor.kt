package com.localmind.app.core.runtime

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

/** Abstraction over POSIX symlink/hardlink/chmod/lstat operations so extractor is JVM unit-testable. */
interface FsOps {
    fun createSymlink(target: String, link: File)
    fun createHardlink(existing: File, link: File)
    fun setPermissions(file: File, mode: Int)
    fun isSymlink(file: File): Boolean
}

/** Android implementation backed by android.system.Os. */
object AndroidFsOps : FsOps {
    override fun createSymlink(target: String, link: File) {
        if (link.exists() || isSymlink(link)) link.delete()
        Os.symlink(target, link.absolutePath)
    }

    override fun createHardlink(existing: File, link: File) {
        if (link.exists() || isSymlink(link)) link.delete()
        try {
            Os.link(existing.absolutePath, link.absolutePath)
        } catch (_: ErrnoException) {
            existing.copyTo(link, overwrite = true)
        }
    }

    override fun setPermissions(file: File, mode: Int) {
        runCatching { Os.chmod(file.absolutePath, mode) }
    }

    override fun isSymlink(file: File): Boolean = try {
        OsConstants.S_ISLNK(Os.lstat(file.absolutePath).st_mode)
    } catch (_: ErrnoException) {
        false
    }
}

/**
 * Minimal, pure-Kotlin streaming `.tar.gz` extractor tailored for Alpine minirootfs.
 *
 * - Supports USTAR prefixes, GNU longname/longlink (`L`/`K`), and PAX extended headers (`x`/`g`).
 * - Preserves symlink targets verbatim as guest-root paths (never resolves symlinks on host).
 * - Confines all extracted paths and hardlink targets strictly inside `destDir`.
 * - Strips setuid/setgid/sticky bits and ensures owner read/write bits so the app UID
 *   can always inspect, upgrade, or delete the rootfs.
 * - Skips device nodes and FIFOs cleanly.
 */
object MiniTarExtractor {

    private const val BLOCK_SIZE = 512

    fun extractTarGz(
        tarGzFile: File,
        destDir: File,
        fsOps: FsOps = AndroidFsOps,
        onEntry: ((Int) -> Unit)? = null,
    ): Int {
        destDir.mkdirs()
        val canonicalRoot = destDir.canonicalFile
        val header = ByteArray(BLOCK_SIZE)
        var pendingLongName: String? = null
        var pendingLongLink: String? = null
        var paxPath: String? = null
        var paxLinkPath: String? = null
        var globalPaxPath: String? = null
        var globalPaxLinkPath: String? = null
        var extractedEntries = 0
        val deferredDirModes = mutableListOf<Pair<File, Int>>()

        FileInputStream(tarGzFile).use { fileIn ->
            GZIPInputStream(BufferedInputStream(fileIn, 32 * 1024)).use { gzipIn ->
                while (true) {
                    val read = readFully(gzipIn, header, 0, BLOCK_SIZE)
                    if (read == 0 || isZeroBlock(header)) break
                    if (read < BLOCK_SIZE) {
                        throw IllegalStateException("Truncated tar header ($read bytes)")
                    }

                    val rawName = readAscii(header, 0, 100)
                    val mode = parseOctal(header, 100, 8).toInt()
                    val size = parseOctal(header, 124, 12)
                    val typeFlag = header[156].toInt().toChar()
                    val rawLink = readAscii(header, 157, 100)
                    val magic = readAscii(header, 257, 6)
                    val prefix = if (magic.startsWith("ustar")) readAscii(header, 345, 155) else ""

                    when (typeFlag) {
                        'L' -> {
                            pendingLongName = readPayloadString(gzipIn, size).trimEnd('\u0000')
                            skipPadding(gzipIn, size)
                            continue
                        }
                        'K' -> {
                            pendingLongLink = readPayloadString(gzipIn, size).trimEnd('\u0000')
                            skipPadding(gzipIn, size)
                            continue
                        }
                        'x' -> {
                            val records = parsePaxRecords(readPayloadString(gzipIn, size))
                            records["path"]?.let { paxPath = it }
                            records["linkpath"]?.let { paxLinkPath = it }
                            skipPadding(gzipIn, size)
                            continue
                        }
                        'g' -> {
                            val records = parsePaxRecords(readPayloadString(gzipIn, size))
                            records["path"]?.let { globalPaxPath = it }
                            records["linkpath"]?.let { globalPaxLinkPath = it }
                            skipPadding(gzipIn, size)
                            continue
                        }
                    }

                    val entryName = paxPath
                        ?: pendingLongName
                        ?: globalPaxPath
                        ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                    val linkTarget = paxLinkPath
                        ?: pendingLongLink
                        ?: globalPaxLinkPath
                        ?: rawLink

                    pendingLongName = null
                    pendingLongLink = null
                    paxPath = null
                    paxLinkPath = null

                    val relPath = sanitizeRelativePath(entryName)
                    if (relPath.isEmpty()) {
                        skipBytes(gzipIn, size)
                        skipPadding(gzipIn, size)
                        continue
                    }

                    val targetFile = resolveConfined(canonicalRoot, relPath)
                    val sanitizedMode = sanitizeMode(mode, isDir = typeFlag == '5')

                    when (typeFlag) {
                        '5' -> {
                            targetFile.mkdirs()
                            deferredDirModes += targetFile to sanitizedMode
                        }
                        '0', '\u0000' -> {
                            targetFile.parentFile?.mkdirs()
                            if (targetFile.exists() || fsOps.isSymlink(targetFile)) {
                                targetFile.delete()
                            }
                            writeEntryFile(gzipIn, targetFile, size)
                            fsOps.setPermissions(targetFile, sanitizedMode)
                            skipPadding(gzipIn, size)
                        }
                        '2' -> {
                            // Keep guest symlink targets verbatim (e.g. /bin/busybox).
                            targetFile.parentFile?.mkdirs()
                            fsOps.createSymlink(linkTarget, targetFile)
                            skipBytes(gzipIn, size)
                            skipPadding(gzipIn, size)
                        }
                        '1' -> {
                            val relTarget = sanitizeRelativePath(linkTarget)
                            if (relTarget.isNotEmpty()) {
                                val existingFile = resolveConfined(canonicalRoot, relTarget)
                                targetFile.parentFile?.mkdirs()
                                if (existingFile.exists()) {
                                    fsOps.createHardlink(existingFile, targetFile)
                                }
                            }
                            skipBytes(gzipIn, size)
                            skipPadding(gzipIn, size)
                        }
                        '3', '4', '6' -> {
                            // Skip char/block device nodes and FIFOs cleanly.
                            skipBytes(gzipIn, size)
                            skipPadding(gzipIn, size)
                        }
                        else -> {
                            skipBytes(gzipIn, size)
                            skipPadding(gzipIn, size)
                        }
                    }

                    extractedEntries++
                    onEntry?.invoke(extractedEntries)
                }
            }
        }

        // Apply directory modes deepest-first so read-only parent dirs never block child writes.
        deferredDirModes
            .sortedByDescending { it.first.absolutePath.length }
            .forEach { (dir, mode) -> fsOps.setPermissions(dir, mode) }

        return extractedEntries
    }

    /** Deletes a directory tree without following symlinks outside [root]. */
    fun deleteRecursivelyNoFollow(root: File, fsOps: FsOps = AndroidFsOps) {
        if (!fsOps.isSymlink(root) && !root.exists()) return
        if (fsOps.isSymlink(root)) {
            root.delete()
            return
        }
        if (root.isDirectory) {
            runCatching { fsOps.setPermissions(root, 0b111_000_000 or 0b000_101_101) }
            root.listFiles()?.forEach { child ->
                deleteRecursivelyNoFollow(child, fsOps)
            }
        }
        root.delete()
    }

    /** Computes disk size in bytes without following symlinks or double-counting linked files. */
    fun directorySizeBytesNoFollow(root: File, fsOps: FsOps = AndroidFsOps): Long {
        if (fsOps.isSymlink(root) || !root.exists()) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        root.listFiles()?.forEach { child ->
            total += directorySizeBytesNoFollow(child, fsOps)
        }
        return total
    }

    private fun sanitizeRelativePath(raw: String): String {
        var path = raw.replace('\\', '/')
        while (path.startsWith("./")) path = path.removePrefix("./")
        while (path.startsWith("/")) path = path.removePrefix("/")
        while (path.endsWith("/")) path = path.removeSuffix("/")
        if (path == "." || path.isEmpty()) return ""
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        for (part in parts) {
            if (part == "..") {
                throw SecurityException("Tar entry contains path traversal: $raw")
            }
        }
        return parts.joinToString("/")
    }

    private fun resolveConfined(canonicalRoot: File, relPath: String): File {
        val candidate = File(canonicalRoot, relPath)
        val rootPath = canonicalRoot.path
        // Check parent canonical path as well to prevent escaping via an intermediate symlink dir.
        val parent = candidate.parentFile
        if (parent != null) {
            val parentCanonical = parent.canonicalPath
            if (parentCanonical != rootPath && !parentCanonical.startsWith("$rootPath/")) {
                throw SecurityException("Tar entry escapes destination directory: $relPath")
            }
        }
        val normalized = candidate.toPath().normalize().toFile().path
        if (normalized != rootPath && !normalized.startsWith("$rootPath/")) {
            throw SecurityException("Tar entry escapes destination directory: $relPath")
        }
        return candidate
    }

    private fun sanitizeMode(rawMode: Int, isDir: Boolean): Int {
        // Strip setuid, setgid, and sticky bits.
        var mode = rawMode and 0x1FF
        mode = if (isDir) {
            mode or 0x1C0 // at least 0700 for owner
        } else {
            mode or 0x180 // at least 0600 for owner (keeps existing execute bits)
        }
        return mode
    }

    private fun writeEntryFile(input: InputStream, target: File, size: Long) {
        val buffer = ByteArray(16 * 1024)
        var remaining = size
        FileOutputStream(target).use { out ->
            while (remaining > 0L) {
                val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                val n = input.read(buffer, 0, toRead)
                if (n < 0) throw IllegalStateException("Unexpected EOF while extracting ${target.name}")
                out.write(buffer, 0, n)
                remaining -= n
            }
        }
    }

    private fun readPayloadString(input: InputStream, size: Long): String {
        val out = ByteArrayOutputStream(size.toInt().coerceAtLeast(0))
        val buffer = ByteArray(4096)
        var remaining = size
        while (remaining > 0L) {
            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
            val n = input.read(buffer, 0, toRead)
            if (n < 0) throw IllegalStateException("Unexpected EOF in tar metadata entry")
            out.write(buffer, 0, n)
            remaining -= n
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun parsePaxRecords(content: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        var offset = 0
        while (offset < bytes.size) {
            var spaceIdx = offset
            while (spaceIdx < bytes.size && bytes[spaceIdx] != ' '.code.toByte()) spaceIdx++
            if (spaceIdx >= bytes.size) break
            val length = String(bytes, offset, spaceIdx - offset, StandardCharsets.US_ASCII)
                .toIntOrNull() ?: break
            if (length <= 0 || offset + length > bytes.size) break
            val recordStart = spaceIdx + 1
            val recordEnd = (offset + length - 1).coerceAtLeast(recordStart) // strip trailing '\n'
            val record = String(bytes, recordStart, recordEnd - recordStart, StandardCharsets.UTF_8)
            val eq = record.indexOf('=')
            if (eq > 0) {
                result[record.substring(0, eq)] = record.substring(eq + 1)
            }
            offset += length
        }
        return result
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val remainder = (size % BLOCK_SIZE).toInt()
        if (remainder != 0) {
            skipBytes(input, (BLOCK_SIZE - remainder).toLong())
        }
    }

    private fun skipBytes(input: InputStream, count: Long) {
        if (count <= 0L) return
        val buffer = ByteArray(8192)
        var remaining = count
        while (remaining > 0L) {
            val toSkip = minOf(remaining, buffer.size.toLong()).toInt()
            val n = input.read(buffer, 0, toSkip)
            if (n < 0) return
            remaining -= n
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray, offset: Int, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = input.read(buffer, offset + total, length - total)
            if (n < 0) return total
            total += n
        }
        return total
    }

    private fun isZeroBlock(block: ByteArray): Boolean = block.all { it == 0.toByte() }

    private fun readAscii(block: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = (offset + length).coerceAtMost(block.size)
        while (end < limit && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, StandardCharsets.UTF_8).trim()
    }

    private fun parseOctal(block: ByteArray, offset: Int, length: Int): Long {
        val raw = readAscii(block, offset, length)
        if (raw.isEmpty()) return 0L
        return raw.toLongOrNull(8) ?: 0L
    }
}
