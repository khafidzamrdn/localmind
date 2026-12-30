package com.localmind.app.core.runtime

import android.os.SystemClock
import android.system.Os
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Fully resolved PRoot process invocation spec. */
data class ProotCommandSpec(
    val argv: List<String>,
    val env: Map<String, String>,
    val shellPath: String,
)

/**
 * Runs one command inside the isolated Alpine Linux ARM64 rootfs using the
 * bundled `libproot.so` + `libproot_loader.so` in `nativeLibraryDir`.
 *
 * Host private directories (Room DB, DataStore, Keystore, shared prefs) are
 * never bind-mounted into the guest.
 */
class ProotRunner(
    private val nativeLibDir: File,
    private val installer: RootfsInstaller,
    private val dnsSync: DnsSync,
) {
    private val activeProcess = AtomicReference<Process?>(null)
    private val cancelRequested = AtomicBoolean(false)

    fun binariesStatus(): ProotBinariesStatus = ProotBinariesStatus(
        nativeLibDir = nativeLibDir.absolutePath,
        prootPresent = File(nativeLibDir, LIB_PROOT).isFile,
        loaderPresent = File(nativeLibDir, LIB_PROOT_LOADER).isFile,
        tallocPresent = File(nativeLibDir, LIB_TALLOC).isFile,
        shmemPresent = File(nativeLibDir, LIB_SHMEM).isFile,
    )

    fun stopCurrent(): Boolean {
        cancelRequested.set(true)
        val process = activeProcess.get() ?: return false
        runCatching { process.destroyForcibly() }
        return true
    }

    suspend fun run(
        command: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): RuntimeExecResult = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return@withContext RuntimeExecResult.Failed("The command is empty.")
        }
        val bins = binariesStatus()
        if (!bins.ready) {
            return@withContext RuntimeExecResult.Failed(
                "PRoot binaries are missing (${bins.presentCount}/4 found).",
                "Reinstall an arm64-v8a build of LocalMind that includes libproot.so, libproot_loader.so, libtalloc.so, and libandroid-shmem.so.",
            )
        }
        if (!installer.isInstalled()) {
            return@withContext RuntimeExecResult.Failed(
                "Alpine rootfs is not installed.",
                "Tap Install Alpine first to set up the internal Linux environment.",
            )
        }

        installer.ensureHostSupportDirs()
        ensureTallocSymlink()
        ColabKeyring.ensureConfigured(installer.alpineDir)
        com.localmind.app.core.tool.ColabBridge.ensureLocalScripts(installer.alpineDir, installer.workspaceDir)
        runCatching { dnsSync.sync(installer.alpineDir) }
        val procStubBindings = prepareProcStubs()

        val spec = buildCommandSpec(
            nativeLibDir = nativeLibDir,
            libStagingDir = installer.libStagingDir,
            rootfsDir = installer.alpineDir,
            workspaceDir = installer.workspaceDir,
            tmpDir = installer.tmpDir,
            shmDir = installer.shmDir,
            prootTmpDir = installer.prootTmpDir,
            procStubBindings = procStubBindings,
            command = trimmed,
            hasBash = installer.hasBash(),
        )

        cancelRequested.set(false)
        val startedAt = SystemClock.elapsedRealtime()
        val stdoutBuf = BoundedStreamBuffer(MAX_STREAM_CHARS)
        val stderrBuf = BoundedStreamBuffer(MAX_STREAM_CHARS)

        val process = try {
            val pb = ProcessBuilder(spec.argv)
                .directory(installer.workspaceDir)
                .redirectErrorStream(false)
            val env = pb.environment()
            env.remove("LD_PRELOAD")
            env.remove("PROOT_LOADER_32")
            spec.env.forEach { (k, v) -> env[k] = v }
            pb.start()
        } catch (error: Exception) {
            return@withContext RuntimeExecResult.Failed(
                error.message ?: "Failed to start PRoot process.",
                "Check that native libraries are extracted (android:extractNativeLibs=true) and ABI is arm64-v8a.",
            )
        }

        activeProcess.set(process)
        try {
            // Close stdin immediately so commands reading stdin do not hang.
            runCatching { process.outputStream.close() }

            coroutineScope {
                val stdoutJob = async(Dispatchers.IO) { drainStream(process.inputStream, stdoutBuf) }
                val stderrJob = async(Dispatchers.IO) { drainStream(process.errorStream, stderrBuf) }

                val exitCode = withTimeoutOrNull(timeoutMs) {
                    runInterruptible(Dispatchers.IO) { process.waitFor() }
                }

                if (exitCode == null) {
                    runCatching { process.destroyForcibly() }
                    runCatching { stdoutJob.await() }
                    runCatching { stderrJob.await() }
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    return@coroutineScope if (cancelRequested.get()) {
                        RuntimeExecResult.Cancelled(
                            durationMs = elapsed,
                            stdout = stdoutBuf.text(),
                            stderr = stderrBuf.text(),
                        )
                    } else {
                        RuntimeExecResult.TimedOut(
                            timeoutMs = timeoutMs,
                            stdout = stdoutBuf.text(),
                            stderr = stderrBuf.text(),
                            hint = "Process was terminated cleanly via --kill-on-exit.",
                        )
                    }
                }

                stdoutJob.await()
                stderrJob.await()
                val elapsed = SystemClock.elapsedRealtime() - startedAt

                if (cancelRequested.get()) {
                    return@coroutineScope RuntimeExecResult.Cancelled(
                        durationMs = elapsed,
                        stdout = stdoutBuf.text(),
                        stderr = stderrBuf.text(),
                    )
                }

                RuntimeExecResult.Completed(
                    exitCode = exitCode,
                    stdout = stdoutBuf.text(),
                    stderr = stderrBuf.text(),
                    stdoutTruncated = stdoutBuf.truncated,
                    stderrTruncated = stderrBuf.truncated,
                    durationMs = elapsed,
                )
            }
        } catch (cancelled: CancellationException) {
            runCatching { process.destroyForcibly() }
            throw cancelled
        } catch (error: Exception) {
            runCatching { process.destroyForcibly() }
            RuntimeExecResult.Failed(
                error.message ?: "PRoot execution failed.",
            )
        } finally {
            activeProcess.compareAndSet(process, null)
            cancelRequested.set(false)
        }
    }

    /**
     * `libproot.so` has `DT_NEEDED: libtalloc.so.2`, while Android packaging
     * requires `.so` names in `jniLibs`. Refresh the symlink on every run
     * because Android changes `nativeLibraryDir` across APK updates.
     */
    private fun ensureTallocSymlink() {
        val target = File(nativeLibDir, LIB_TALLOC).absolutePath
        val link = File(installer.libStagingDir, TALLOC_SONAME)
        val currentTarget = runCatching { Os.readlink(link.absolutePath) }.getOrNull()
        if (currentTarget == target) return
        if (link.exists() || AndroidFsOps.isSymlink(link)) link.delete()
        Os.symlink(target, link.absolutePath)
    }

    private fun prepareProcStubs(): List<Pair<File, String>> {
        val bindings = mutableListOf<Pair<File, String>>()
        PROC_STUBS.forEach { (name, stubContent) ->
            val hostProc = File("/proc/$name")
            if (!runCatching { hostProc.canRead() }.getOrDefault(false)) {
                val stubFile = File(installer.procStubDir, name)
                if (!stubFile.exists()) {
                    runCatching { stubFile.writeText(stubContent) }
                }
                if (stubFile.isFile) {
                    bindings += stubFile to "/proc/$name"
                }
            }
        }
        return bindings
    }

    private fun drainStream(input: InputStream, sink: BoundedStreamBuffer) {
        val buffer = ByteArray(8192)
        runCatching {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                sink.append(buffer, n)
            }
        }
    }

    private class BoundedStreamBuffer(private val maxChars: Int) {
        private val out = java.io.ByteArrayOutputStream()
        var truncated: Boolean = false
            private set

        @Synchronized
        fun append(bytes: ByteArray, length: Int) {
            if (length <= 0) return
            val remaining = maxChars - out.size()
            if (remaining <= 0) {
                truncated = true
                return
            }
            if (length <= remaining) {
                out.write(bytes, 0, length)
            } else {
                out.write(bytes, 0, remaining)
                truncated = true
            }
        }

        @Synchronized
        fun text(): String = out.toString(StandardCharsets.UTF_8.name())
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val MAX_STREAM_CHARS = 48_000

        const val LIB_PROOT = "libproot.so"
        const val LIB_PROOT_LOADER = "libproot_loader.so"
        const val LIB_TALLOC = "libtalloc.so"
        const val LIB_SHMEM = "libandroid-shmem.so"
        const val TALLOC_SONAME = "libtalloc.so.2"

        private val PROC_STUBS = listOf(
            "stat" to "cpu  0 0 0 0 0 0 0 0 0 0\ncpu0 0 0 0 0 0 0 0 0 0\nintr 0\nctxt 0\nbtime 0\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n",
            "uptime" to "0.00 0.00\n",
            "loadavg" to "0.00 0.00 0.00 1/1 1\n",
            "vmstat" to "nr_free_pages 0\n",
            "version" to "Linux version 6.1.0-localmind (localmind@android) #1 SMP PREEMPT\n",
        )

        fun buildCommandSpec(
            nativeLibDir: File,
            libStagingDir: File,
            rootfsDir: File,
            workspaceDir: File,
            tmpDir: File,
            shmDir: File,
            prootTmpDir: File,
            procStubBindings: List<Pair<File, String>>,
            command: String,
            hasBash: Boolean,
        ): ProotCommandSpec {
            val shellPath = if (hasBash) "/bin/bash" else "/bin/sh"
            val argv = buildList {
                add(File(nativeLibDir, LIB_PROOT).absolutePath)
                add("--kill-on-exit")
                add("--link2symlink")
                add("-0")
                add("-r")
                add(rootfsDir.absolutePath)
                add("-w")
                add("/workspace")
                add("-b")
                add("/dev")
                add("-b")
                add("/proc")
                add("-b")
                add("/sys")
                add("-b")
                add("${tmpDir.absolutePath}:/tmp")
                add("-b")
                add("${shmDir.absolutePath}:/dev/shm")
                add("-b")
                add("${workspaceDir.absolutePath}:/workspace")
                procStubBindings.forEach { (hostFile, guestPath) ->
                    add("-b")
                    add("${hostFile.absolutePath}:$guestPath")
                }
                // Clear host environment before exec'ing guest musl binaries so Android
                // bionic LD_LIBRARY_PATH and PROOT_* vars never leak inside Alpine.
                add("/usr/bin/env")
                add("-i")
                add("HOME=/root")
                add("TERM=xterm-256color")
                add("LANG=C.UTF-8")
                add("TMPDIR=/tmp")
                add("PATH=/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
                add(shellPath)
                add("-c")
                add(command)
            }
            val env = mapOf(
                "LD_LIBRARY_PATH" to "${libStagingDir.absolutePath}:${nativeLibDir.absolutePath}",
                "PROOT_LOADER" to File(nativeLibDir, LIB_PROOT_LOADER).absolutePath,
                "PROOT_TMP_DIR" to prootTmpDir.absolutePath,
            )
            return ProotCommandSpec(argv = argv, env = env, shellPath = shellPath)
        }
    }
}
