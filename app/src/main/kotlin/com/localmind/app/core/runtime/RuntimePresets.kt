package com.localmind.app.core.runtime

import java.io.File

/** One-click package bundle installable inside the Alpine PRoot runtime. */
data class RuntimePreset(
    val id: String,
    val name: String,
    val summary: String,
    val approxDisk: String,
    val installCommand: String,
    val probePaths: List<String>,
    val requireAllProbes: Boolean = true,
    val agentToolLabel: String,
)

/** Curated lightweight Alpine package presets for LocalMind Micro Runtime. */
object RuntimePresets {

    val ALL: List<RuntimePreset> = listOf(
        RuntimePreset(
            id = "base",
            name = "Base Tools",
            summary = "bash, curl, ca-certificates, coreutils, jq",
            approxDisk = "~18 MB",
            installCommand = "apk add --no-cache bash curl ca-certificates coreutils jq",
            probePaths = listOf("bin/bash", "usr/bin/curl"),
            requireAllProbes = true,
            agentToolLabel = "bash, curl, jq",
        ),
        RuntimePreset(
            id = "git",
            name = "Git + SSH",
            summary = "git, openssh-client",
            approxDisk = "~20 MB",
            installCommand = "apk add --no-cache git openssh-client",
            probePaths = listOf("usr/bin/git"),
            requireAllProbes = true,
            agentToolLabel = "git",
        ),
        RuntimePreset(
            id = "python",
            name = "Python 3 + pip",
            summary = "python3, py3-pip",
            approxDisk = "~55 MB",
            installCommand = "apk add --no-cache python3 py3-pip",
            probePaths = listOf("usr/bin/python3"),
            requireAllProbes = true,
            agentToolLabel = "python3, pip",
        ),
        RuntimePreset(
            id = "node",
            name = "Node.js + npm",
            summary = "nodejs, npm",
            approxDisk = "~75 MB",
            installCommand = "apk add --no-cache nodejs npm",
            probePaths = listOf("usr/bin/node"),
            requireAllProbes = true,
            agentToolLabel = "node, npm",
        ),
        RuntimePreset(
            id = "colab",
            name = "Colab CLI",
            summary = "google-colab-cli (via pip)",
            approxDisk = "~90 MB",
            installCommand = "apk add --no-cache python3 py3-pip && pip install --no-cache-dir --break-system-packages google-colab-cli",
            probePaths = listOf("usr/bin/colab", "usr/local/bin/colab", "root/.local/bin/colab"),
            requireAllProbes = false,
            agentToolLabel = "colab",
        ),
    )

    fun isInstalled(
        preset: RuntimePreset,
        rootfsDir: File,
        fsOps: FsOps = AndroidFsOps,
    ): Boolean {
        val check: (String) -> Boolean = { rel ->
            val target = File(rootfsDir, rel)
            target.isFile || fsOps.isSymlink(target)
        }
        return if (preset.requireAllProbes) {
            preset.probePaths.all(check)
        } else {
            preset.probePaths.any(check)
        }
    }

    fun installedPresetIds(
        rootfsDir: File,
        fsOps: FsOps = AndroidFsOps,
    ): Set<String> = ALL
        .filter { isInstalled(it, rootfsDir, fsOps) }
        .mapTo(linkedSetOf()) { it.id }

    fun installedAgentToolLabels(
        rootfsDir: File,
        fsOps: FsOps = AndroidFsOps,
    ): List<String> = ALL
        .filter { isInstalled(it, rootfsDir, fsOps) }
        .map { it.agentToolLabel }
}
