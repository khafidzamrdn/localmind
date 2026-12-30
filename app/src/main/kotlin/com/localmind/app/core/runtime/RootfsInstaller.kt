package com.localmind.app.core.runtime

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages the on-demand Alpine Linux ARM64 minirootfs directory layout,
 * SHA-256-verified download, atomic staging extraction, and clean reset.
 */
class RootfsInstaller(
    context: Context,
    private val dnsSync: DnsSync,
) {
    private val appContext: Context = context.applicationContext

    val runtimeRoot: File = File(appContext.filesDir, "runtime")
    val alpineDir: File = File(runtimeRoot, "alpine")
    val workspaceDir: File = File(runtimeRoot, "workspace")
    val libStagingDir: File = File(runtimeRoot, "lib")
    val tmpDir: File = File(runtimeRoot, "tmp")
    val shmDir: File = File(runtimeRoot, "shm")
    val prootTmpDir: File = File(runtimeRoot, "proot-tmp")
    val procStubDir: File = File(runtimeRoot, "proc")

    private val stagingDir: File = File(runtimeRoot, "alpine.staging")
    private val downloadTempFile: File = File(runtimeRoot, "alpine-download.tar.gz.part")
    private val versionMarker: File = File(alpineDir, VERSION_MARKER_NAME)

    fun isInstalled(): Boolean =
        File(alpineDir, "bin/busybox").isFile && File(alpineDir, "etc/alpine-release").isFile

    fun installedVersion(): String? {
        val releaseFile = File(alpineDir, "etc/alpine-release")
        if (releaseFile.isFile) {
            return runCatching { releaseFile.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        if (versionMarker.isFile) {
            return runCatching { versionMarker.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    fun hasBash(): Boolean = File(alpineDir, "bin/bash").let { it.isFile || AndroidFsOps.isSymlink(it) }

    fun rootfsBytes(): Long = MiniTarExtractor.directorySizeBytesNoFollow(alpineDir)

    fun storageInfo(): RuntimeStorageInfo {
        val rootfs = if (isInstalled()) MiniTarExtractor.directorySizeBytesNoFollow(alpineDir) else 0L
        val apkCache = MiniTarExtractor.directorySizeBytesNoFollow(File(alpineDir, "var/cache/apk")) +
            MiniTarExtractor.directorySizeBytesNoFollow(File(alpineDir, "etc/apk/cache"))
        val workspace = MiniTarExtractor.directorySizeBytesNoFollow(workspaceDir)
        val temp = MiniTarExtractor.directorySizeBytesNoFollow(tmpDir) +
            MiniTarExtractor.directorySizeBytesNoFollow(prootTmpDir) +
            MiniTarExtractor.directorySizeBytesNoFollow(shmDir)
        return RuntimeStorageInfo(
            rootfsBytes = rootfs,
            apkCacheBytes = apkCache,
            workspaceBytes = workspace,
            tempBytes = temp,
        )
    }

    suspend fun clearCaches(): Long = withContext(Dispatchers.IO) {
        val before = storageInfo()
        val cacheDirs = listOf(
            File(alpineDir, "var/cache/apk"),
            File(alpineDir, "etc/apk/cache"),
            tmpDir,
            prootTmpDir,
        )
        cacheDirs.forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.forEach { child -> MiniTarExtractor.deleteRecursivelyNoFollow(child) }
            }
            dir.mkdirs()
        }
        val after = storageInfo()
        ((before.apkCacheBytes + before.tempBytes) - (after.apkCacheBytes + after.tempBytes)).coerceAtLeast(0L)
    }

    fun ensureHostSupportDirs() {
        runtimeRoot.mkdirs()
        workspaceDir.mkdirs()
        libStagingDir.mkdirs()
        tmpDir.mkdirs()
        shmDir.mkdirs()
        prootTmpDir.mkdirs()
        procStubDir.mkdirs()
    }

    suspend fun install(onProgress: (RuntimeInstallProgress) -> Unit = {}) = withContext(Dispatchers.IO) {
        runtimeRoot.mkdirs()
        if (downloadTempFile.exists()) downloadTempFile.delete()
        MiniTarExtractor.deleteRecursivelyNoFollow(stagingDir)

        try {
            onProgress(RuntimeInstallProgress(InstallStage.DOWNLOADING, 2, "Connecting to Alpine CDN…"))
            downloadArchive(AlpineReleaseSpec.URL, downloadTempFile) { readBytes, totalBytes ->
                val expected = if (totalBytes > 0L) totalBytes else AlpineReleaseSpec.EXPECTED_BYTES
                val ratio = (readBytes.toDouble() / expected.toDouble()).coerceIn(0.0, 1.0)
                val percent = (2 + (ratio * 53)).toInt().coerceIn(2, 55)
                val mb = readBytes / (1024.0 * 1024.0)
                val totalMb = expected / (1024.0 * 1024.0)
                onProgress(
                    RuntimeInstallProgress(
                        stage = InstallStage.DOWNLOADING,
                        percent = percent,
                        detail = String.format("Downloading Alpine %s (%.1f / %.1f MB)", AlpineReleaseSpec.VERSION, mb, totalMb),
                    ),
                )
            }

            onProgress(RuntimeInstallProgress(InstallStage.VERIFYING, 60, "Verifying SHA-256 digest…"))
            val actualSha = sha256Hex(downloadTempFile)
            if (!actualSha.equals(AlpineReleaseSpec.SHA256, ignoreCase = true)) {
                throw IllegalStateException(
                    "Alpine rootfs SHA-256 mismatch (expected ${AlpineReleaseSpec.SHA256.take(12)}…, got ${actualSha.take(12)}…).",
                )
            }

            onProgress(RuntimeInstallProgress(InstallStage.EXTRACTING, 65, "Extracting minirootfs…"))
            stagingDir.mkdirs()
            val entryCount = MiniTarExtractor.extractTarGz(downloadTempFile, stagingDir) { count ->
                if (count % 40 == 0) {
                    val percent = (65 + (count.coerceAtMost(550) * 25 / 550)).coerceIn(65, 90)
                    onProgress(
                        RuntimeInstallProgress(
                            stage = InstallStage.EXTRACTING,
                            percent = percent,
                            detail = "Extracted $count entries…",
                        ),
                    )
                }
            }

            onProgress(RuntimeInstallProgress(InstallStage.CONFIGURING, 94, "Preparing runtime directories & DNS…"))
            listOf("workspace", "tmp", "dev/shm", "root", "proc", "sys").forEach { sub ->
                File(stagingDir, sub).mkdirs()
            }
            File(stagingDir, VERSION_MARKER_NAME).writeText(AlpineReleaseSpec.VERSION)
            ensureHostSupportDirs()

            MiniTarExtractor.deleteRecursivelyNoFollow(alpineDir)
            if (!stagingDir.renameTo(alpineDir)) {
                throw IllegalStateException("Could not move extracted Alpine rootfs into place.")
            }

            dnsSync.sync(alpineDir)
            onProgress(
                RuntimeInstallProgress(
                    stage = InstallStage.CONFIGURING,
                    percent = 100,
                    detail = "Alpine ${AlpineReleaseSpec.VERSION} ready ($entryCount entries).",
                ),
            )
        } finally {
            if (downloadTempFile.exists()) downloadTempFile.delete()
            if (stagingDir.exists()) MiniTarExtractor.deleteRecursivelyNoFollow(stagingDir)
        }
    }

    suspend fun uninstall() = withContext(Dispatchers.IO) {
        MiniTarExtractor.deleteRecursivelyNoFollow(alpineDir)
        MiniTarExtractor.deleteRecursivelyNoFollow(tmpDir)
        MiniTarExtractor.deleteRecursivelyNoFollow(shmDir)
        MiniTarExtractor.deleteRecursivelyNoFollow(prootTmpDir)
        MiniTarExtractor.deleteRecursivelyNoFollow(stagingDir)
        if (downloadTempFile.exists()) downloadTempFile.delete()
    }

    private fun downloadArchive(
        initialUrl: String,
        targetFile: File,
        onBytes: (readBytes: Long, totalBytes: Long) -> Unit,
    ) {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "LocalMind/0.7.2 (+https://github.com/khafidzamrdn/localmind)")
            }
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect missing Location header (HTTP $code).")
                    if (!location.startsWith("https://", ignoreCase = true)) {
                        throw IllegalStateException("Refusing non-HTTPS redirect: $location")
                    }
                    currentUrl = location
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw IllegalStateException("Failed to download Alpine rootfs (HTTP $code).")
                }
                val total = conn.contentLengthLong
                val buffer = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastReportBytes = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            downloaded += n
                            if (downloaded - lastReportBytes >= 64 * 1024L || (total > 0L && downloaded == total)) {
                                lastReportBytes = downloaded
                                onBytes(downloaded, total)
                            }
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects downloading Alpine rootfs.")
    }

    companion object {
        private const val VERSION_MARKER_NAME = ".localmind-alpine-version"
        private const val MAX_REDIRECTS = 5

        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
