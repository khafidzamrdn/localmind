package com.localmind.app.core.runtime

import android.content.Context
import android.os.Build
import com.localmind.app.core.ui.components.LiveActivityHub
import com.localmind.app.core.ui.components.LiveActivityState
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Facade coordinating Alpine rootfs lifecycle, DNS sync, package presets,
 * on-demand foreground service lifetime, LiveActivityHub updates, and PRoot
 * command execution for LocalMind Micro Runtime.
 */
class MicroRuntimeManager(
    context: Context,
    private val liveActivityHub: LiveActivityHub? = null,
) {
    private val appContext: Context = context.applicationContext
    private val dnsSync = DnsSync(appContext)
    private val installer = RootfsInstaller(appContext, dnsSync)
    private val runner = ProotRunner(
        nativeLibDir = File(appContext.applicationInfo.nativeLibraryDir),
        installer = installer,
        dnsSync = dnsSync,
    )
    private val activeOps = AtomicInteger(0)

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
        val storage = installer.storageInfo()
        val presetIds = if (installed) RuntimePresets.installedPresetIds(installer.alpineDir) else emptySet()
        val toolLabels = if (installed) RuntimePresets.installedAgentToolLabels(installer.alpineDir) else emptyList()
        val colabCliInstalled = "colab" in presetIds
        val colabSignedIn = installed && ColabKeyring.hasStoredCredentials(installer.alpineDir)
        return MicroRuntimeStatus(
            abiSupported = abiSupported,
            binaries = binaries,
            installed = installed,
            alpineVersion = if (installed) installer.installedVersion() else null,
            hasBash = if (installed) installer.hasBash() else false,
            storage = storage,
            installedPresetIds = presetIds,
            installedToolLabels = toolLabels,
            colabCliInstalled = colabCliInstalled,
            colabSignedIn = colabSignedIn,
            dnsSummary = dnsSummary,
            workspacePath = "/workspace",
        )
    }

    suspend fun install(onProgress: (RuntimeInstallProgress) -> Unit = {}) {
        val opStarted = beginForegroundOp("Micro Runtime", "Installing Alpine ${AlpineReleaseSpec.VERSION}…")
        try {
            installer.install { progress ->
                onProgress(progress)
                liveActivityHub?.update(
                    LiveActivityState(
                        title = "Micro Runtime",
                        badge = "${progress.stage.name.lowercase()} ${progress.percent}%",
                        detail = progress.detail,
                        targetRoute = ROUTE_CONSOLE,
                        actionLabel = "Open",
                        isSpinner = true,
                        onStop = null,
                    ),
                )
            }
            ColabKeyring.ensureConfigured(installer.alpineDir)
        } finally {
            endForegroundOp(opStarted)
        }
    }

    suspend fun installPreset(preset: RuntimePreset): RuntimeExecResult {
        return run(
            command = preset.installCommand,
            timeoutMs = PRESET_TIMEOUT_MS,
            label = "Installing ${preset.name}",
            activityTitle = "Micro Runtime · ${preset.name}",
            activityBadge = "installing",
        )
    }

    suspend fun clearCaches(): Long = installer.clearCaches()

    suspend fun uninstall() {
        runner.stopCurrent()
        installer.uninstall()
    }

    suspend fun run(
        command: String,
        timeoutMs: Long = ProotRunner.DEFAULT_TIMEOUT_MS,
        label: String = command,
        activityTitle: String = "Micro Runtime",
        activityBadge: String = "running",
    ): RuntimeExecResult {
        if (!Build.SUPPORTED_ABIS.any { it == REQUIRED_ABI }) {
            return RuntimeExecResult.Failed(
                "Unsupported device ABI (${Build.SUPPORTED_ABIS.joinToString()}).",
                "LocalMind Micro Runtime requires $REQUIRED_ABI.",
            )
        }
        val cleanLabel = label.trim().ifEmpty { "Shell command" }.take(64)
        val opStarted = beginForegroundOp(activityTitle, cleanLabel)
        liveActivityHub?.update(
            LiveActivityState(
                title = activityTitle,
                badge = activityBadge,
                detail = cleanLabel,
                targetRoute = ROUTE_CONSOLE,
                actionLabel = "Stop",
                isSpinner = true,
                onStop = { stopCurrent() },
            ),
        )
        return try {
            runner.run(command = command, timeoutMs = timeoutMs)
        } finally {
            endForegroundOp(opStarted)
        }
    }

    fun stopCurrent(): Boolean = runner.stopCurrent()

    private fun beginForegroundOp(title: String, detail: String): Boolean {
        val count = activeOps.incrementAndGet()
        if (count == 1) {
            RuntimeForegroundService.start(appContext, title, detail)
        }
        return true
    }

    private fun endForegroundOp(started: Boolean) {
        if (!started) return
        val remaining = activeOps.decrementAndGet().coerceAtLeast(0)
        if (remaining == 0) {
            liveActivityHub?.update(null)
            RuntimeForegroundService.stop(appContext)
        }
    }

    companion object {
        const val REQUIRED_ABI = "arm64-v8a"
        const val ROUTE_CONSOLE = "micro-runtime-console"
        const val PRESET_TIMEOUT_MS = 300_000L
    }
}
