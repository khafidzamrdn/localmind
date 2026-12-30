package com.localmind.app.core.runtime

/** Pinned upstream Alpine Linux ARM64 minirootfs metadata verified against SHA-256. */
object AlpineReleaseSpec {
    const val VERSION = "3.25.1"
    const val BRANCH = "v3.25"
    const val ARCH = "aarch64"
    const val FILENAME = "alpine-minirootfs-3.25.1-aarch64.tar.gz"
    const val URL =
        "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.1-aarch64.tar.gz"
    const val EXPECTED_BYTES = 4_048_131L
    const val SHA256 = "ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964"
}

/** Presence check for the four extracted PRoot runtime libraries in nativeLibraryDir. */
data class ProotBinariesStatus(
    val nativeLibDir: String,
    val prootPresent: Boolean,
    val loaderPresent: Boolean,
    val tallocPresent: Boolean,
    val shmemPresent: Boolean,
) {
    val presentCount: Int
        get() = listOf(prootPresent, loaderPresent, tallocPresent, shmemPresent).count { it }

    val ready: Boolean
        get() = prootPresent && loaderPresent && tallocPresent && shmemPresent
}

/** Disk usage breakdown for the internal Alpine runtime (no-follow sizes). */
data class RuntimeStorageInfo(
    val rootfsBytes: Long = 0L,
    val apkCacheBytes: Long = 0L,
    val workspaceBytes: Long = 0L,
    val tempBytes: Long = 0L,
) {
    val totalBytes: Long
        get() = rootfsBytes + workspaceBytes + tempBytes
}

/** Current readiness and storage summary of the internal Alpine + PRoot runtime. */
data class MicroRuntimeStatus(
    val abiSupported: Boolean,
    val binaries: ProotBinariesStatus,
    val installed: Boolean,
    val alpineVersion: String?,
    val hasBash: Boolean,
    val storage: RuntimeStorageInfo = RuntimeStorageInfo(),
    val installedPresetIds: Set<String> = emptySet(),
    val installedToolLabels: List<String> = emptyList(),
    val colabCliInstalled: Boolean = false,
    val colabSignedIn: Boolean = false,
    val dnsSummary: String,
    val workspacePath: String,
) {
    val rootfsBytes: Long
        get() = storage.rootfsBytes

    val ready: Boolean
        get() = abiSupported && binaries.ready && installed

    val headline: String
        get() = when {
            !abiSupported -> "UNSUPPORTED ABI"
            !binaries.ready -> "BINARIES MISSING"
            !installed -> "NOT INSTALLED"
            else -> "READY"
        }
}

enum class InstallStage {
    DOWNLOADING,
    VERIFYING,
    EXTRACTING,
    CONFIGURING,
}

data class RuntimeInstallProgress(
    val stage: InstallStage,
    val percent: Int,
    val detail: String,
)

/** Outcome of executing a single shell command inside LocalMind Micro Runtime. */
sealed interface RuntimeExecResult {
    data class Completed(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val stdoutTruncated: Boolean,
        val stderrTruncated: Boolean,
        val durationMs: Long,
    ) : RuntimeExecResult {
        val isSuccess: Boolean get() = exitCode == 0
    }

    data class Failed(
        val message: String,
        val hint: String? = null,
    ) : RuntimeExecResult

    data class TimedOut(
        val timeoutMs: Long,
        val stdout: String = "",
        val stderr: String = "",
        val hint: String? = null,
    ) : RuntimeExecResult

    data class Cancelled(
        val durationMs: Long,
        val stdout: String = "",
        val stderr: String = "",
    ) : RuntimeExecResult
}
