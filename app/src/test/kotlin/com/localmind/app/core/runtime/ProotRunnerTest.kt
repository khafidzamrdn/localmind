package com.localmind.app.core.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProotRunnerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `builds isolated PRoot command spec without mounting app private root`() {
        val nativeLibDir = File("/data/app/localmind/lib/arm64")
        val libStagingDir = File("/data/user/0/com.localmind.app/files/runtime/lib")
        val rootfsDir = File("/data/user/0/com.localmind.app/files/runtime/alpine")
        val workspaceDir = File("/data/user/0/com.localmind.app/files/runtime/workspace")
        val tmpDir = File("/data/user/0/com.localmind.app/files/runtime/tmp")
        val shmDir = File("/data/user/0/com.localmind.app/files/runtime/shm")
        val prootTmpDir = File("/data/user/0/com.localmind.app/files/runtime/proot-tmp")
        val statStub = File("/data/user/0/com.localmind.app/files/runtime/proc/stat")

        val spec = ProotRunner.buildCommandSpec(
            nativeLibDir = nativeLibDir,
            libStagingDir = libStagingDir,
            rootfsDir = rootfsDir,
            workspaceDir = workspaceDir,
            tmpDir = tmpDir,
            shmDir = shmDir,
            prootTmpDir = prootTmpDir,
            procStubBindings = listOf(statStub to "/proc/stat"),
            command = "echo hello",
            hasBash = true,
        )

        assertEquals("/data/app/localmind/lib/arm64/libproot.so", spec.argv.first())
        assertTrue("--kill-on-exit" in spec.argv)
        assertTrue("--link2symlink" in spec.argv)
        assertTrue("-0" in spec.argv)
        assertTrue(rootfsDir.absolutePath in spec.argv)
        assertTrue("/workspace" in spec.argv)
        assertTrue("${workspaceDir.absolutePath}:/workspace" in spec.argv)
        assertTrue("${tmpDir.absolutePath}:/tmp" in spec.argv)
        assertTrue("${shmDir.absolutePath}:/dev/shm" in spec.argv)
        assertTrue("${statStub.absolutePath}:/proc/stat" in spec.argv)

        // App private root, databases, and shared_prefs must never be bound.
        assertFalse(spec.argv.any { it.contains("databases") || it.contains("shared_prefs") || it.contains("datastore") })
        assertFalse(spec.argv.any { it == "/data/user/0/com.localmind.app" || it == "/data/data/com.localmind.app" })

        // Guest environment must be cleared via env -i and include /root/.local/bin for pip CLIs.
        assertTrue("/usr/bin/env" in spec.argv)
        assertTrue("-i" in spec.argv)
        assertTrue(spec.argv.any { it.startsWith("PATH=/root/.local/bin:") })
        assertEquals("/bin/bash", spec.shellPath)
        assertEquals(listOf("/bin/bash", "-c", "echo hello"), spec.argv.takeLast(3))

        // Host PRoot env vars must be wired correctly.
        assertEquals("${libStagingDir.absolutePath}:${nativeLibDir.absolutePath}", spec.env["LD_LIBRARY_PATH"])
        assertEquals("/data/app/localmind/lib/arm64/libproot_loader.so", spec.env["PROOT_LOADER"])
        assertEquals(prootTmpDir.absolutePath, spec.env["PROOT_TMP_DIR"])
    }

    @Test
    fun `falls back to busybox sh when bash is not installed`() {
        val spec = ProotRunner.buildCommandSpec(
            nativeLibDir = File("/lib"),
            libStagingDir = File("/stage"),
            rootfsDir = File("/rootfs"),
            workspaceDir = File("/ws"),
            tmpDir = File("/tmp-host"),
            shmDir = File("/shm"),
            prootTmpDir = File("/ptmp"),
            procStubBindings = emptyList(),
            command = "uname -a",
            hasBash = false,
        )

        assertEquals("/bin/sh", spec.shellPath)
        assertEquals(listOf("/bin/sh", "-c", "uname -a"), spec.argv.takeLast(3))
    }

    @Test
    fun `sha256Hex matches known digest`() {
        val f = tempFolder.newFile("hello.txt").apply { writeText("hello") }
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            RootfsInstaller.sha256Hex(f),
        )
    }
}
