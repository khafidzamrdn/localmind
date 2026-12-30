package com.localmind.app.core.runtime

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Facade coordinating Alpine rootfs lifecycle, DNS sync, and PRoot execution
 * for LocalMind Micro Runtime (Phase 1).
 */
class MicroRuntimeManager(context: Context) {

    private val appContext: Context = context.applicationContext
    private val dnsSync = DnsSync(appContext)
    private val installer = RootfsInstaller(appContext, dnsSync)
    private val runner = ProotRunner(
        nativeLibDir = File(appContext.applicationInfo.nativeLibraryDir),
        installer = installer,
        dnsSync = dnsSync,
    )

    val workspaceDir: File get() = installer.workspaceDir

    fun status(): MicroRuntimeStatus {
        val abiSupported = Build.SUPPORTED_ABIS.any { it == REQUIRED_ABI }
        val binaries = runner.binariesStatus()
        val installed = installer.isInstalled()
        val dns = dnsSync.activeDnsServers()
        val dnsSummary = if (dns.isEmpty()) {
            "fallback (${DnsSync.FALLBACK_DNS.joinToString(", ")})"
        } else {
            DnsSync.normalizeServers(dns).take(3).joinToString(", ")
        }
        return MicroRuntimeStatus(
            abiSupported = abiSupported,
            binaries = binaries,
            installed = installed,
            alpineVersion = if (installed) installer.installedVersion() else null,
            hasBash = if (installed) installer.hasBash() else false,
            rootfsBytes = if (installed) installer.rootfsBytes() else 0L,
            dnsSummary = dnsSummary,
            workspacePath = "/workspace",
        )
    }

    suspend fun install(onProgress: (RuntimeInstallProgress) -> Unit = {}) {
        installer.install(onProgress)
    }

    suspend fun uninstall() {
        runner.stopCurrent()
        installer.uninstall()
    }

    suspend fun run(
        command: String,
        timeoutMs: Long = ProotRunner.DEFAULT_TIMEOUT_MS,
    ): RuntimeExecResult {
        if (!Build.SUPPORTED_ABIS.any { it == REQUIRED_ABI }) {
            return RuntimeExecResult.Failed(
                "Unsupported device ABI (${Build.SUPPORTED_ABIS.joinToString()}).",
                "LocalMind Micro Runtime requires $REQUIRED_ABI.",
            )
        }
        return runner.run(command = command, timeoutMs = timeoutMs)
    }

    fun stopCurrent(): Boolean = runner.stopCurrent()

    companion object {
        const val REQUIRED_ABI = "arm64-v8a"
    }
}
