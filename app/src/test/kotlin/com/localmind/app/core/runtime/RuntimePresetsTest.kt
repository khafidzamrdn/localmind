package com.localmind.app.core.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimePresetsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val jvmFsOps = object : FsOps {
        override fun createSymlink(target: String, link: File) {
            Files.createSymbolicLink(link.toPath(), Paths.get(target))
        }

        override fun createHardlink(existing: File, link: File) {
            Files.createLink(link.toPath(), existing.toPath())
        }

        override fun setPermissions(file: File, mode: Int) = Unit

        override fun isSymlink(file: File): Boolean = Files.isSymbolicLink(file.toPath())
    }

    @Test
    fun `all presets have unique ids and non-empty install commands`() {
        val ids = RuntimePresets.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(RuntimePresets.ALL.all { it.installCommand.isNotBlank() && it.probePaths.isNotEmpty() })
    }

    @Test
    fun `detects requireAllProbes and any-probe presets accurately`() {
        val rootfs = tempFolder.newFolder("alpine")
        File(rootfs, "bin/bash").apply { parentFile?.mkdirs(); writeText("sh") }
        // Base requires both bash and curl -> still false until curl exists.
        assertFalse(RuntimePresets.installedPresetIds(rootfs, jvmFsOps).contains("base"))

        File(rootfs, "usr/bin/curl").apply { parentFile?.mkdirs(); writeText("curl") }
        // Colab only needs any one of its probe paths -> true once root/.local/bin/colab exists.
        File(rootfs, "root/.local/bin/colab").apply { parentFile?.mkdirs(); writeText("colab") }
        File(rootfs, "usr/bin/git").apply { parentFile?.mkdirs(); writeText("git") }

        val ids = RuntimePresets.installedPresetIds(rootfs, jvmFsOps)
        assertEquals(setOf("base", "git", "colab"), ids)

        val labels = RuntimePresets.installedAgentToolLabels(rootfs, jvmFsOps)
        assertEquals(listOf("bash, curl, jq", "git", "colab"), labels)
    }
}
