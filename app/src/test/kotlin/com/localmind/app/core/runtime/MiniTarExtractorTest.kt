package com.localmind.app.core.runtime

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MiniTarExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val jvmFsOps = object : FsOps {
        val appliedModes = mutableMapOf<String, Int>()

        override fun createSymlink(target: String, link: File) {
            if (Files.isSymbolicLink(link.toPath()) || link.exists()) link.delete()
            Files.createSymbolicLink(link.toPath(), Paths.get(target))
        }

        override fun createHardlink(existing: File, link: File) {
            if (Files.isSymbolicLink(link.toPath()) || link.exists()) link.delete()
            Files.createLink(link.toPath(), existing.toPath())
        }

        override fun setPermissions(file: File, mode: Int) {
            appliedModes[file.name] = mode
            runCatching {
                val perms = PosixFilePermissions.fromString(modeToPosixString(mode))
                Files.setPosixFilePermissions(file.toPath(), perms)
            }
        }

        override fun isSymlink(file: File): Boolean = Files.isSymbolicLink(file.toPath())
    }

    @Test
    fun `extracts regular files, directories, symlinks, and hardlinks`() {
        val tarBytes = buildTar {
            dir("./bin/", 0b111_101_101)
            file("./bin/busybox", "ELF-MOCK".toByteArray(), 0b100_111_101_101) // 04755 (setuid)
            symlink("./bin/sh", "/bin/busybox")
            hardlink("./bin/ash", "./bin/busybox")
            file("./etc/alpine-release", "3.25.1\n".toByteArray(), 0b110_100_100)
        }
        val archive = writeGz("alpine.tar.gz", tarBytes)
        val dest = tempFolder.newFolder("rootfs")

        val count = MiniTarExtractor.extractTarGz(archive, dest, jvmFsOps)

        assertEquals(5, count)
        val busybox = File(dest, "bin/busybox")
        assertTrue(busybox.isFile)
        assertEquals("ELF-MOCK", busybox.readText())
        // Setuid bit (04000) must be stripped, keeping 0755.
        assertEquals(0b111_101_101, jvmFsOps.appliedModes["busybox"])

        val shLink = File(dest, "bin/sh")
        assertTrue(Files.isSymbolicLink(shLink.toPath()))
        assertEquals("/bin/busybox", Files.readSymbolicLink(shLink.toPath()).toString())

        val ashHardlink = File(dest, "bin/ash")
        assertTrue(ashHardlink.isFile)
        assertEquals("ELF-MOCK", ashHardlink.readText())
        assertEquals("3.25.1\n", File(dest, "etc/alpine-release").readText())
    }

    @Test(expected = SecurityException::class)
    fun `rejects path traversal entries`() {
        val tarBytes = buildTar {
            file("../escape.txt", "bad".toByteArray(), 0b110_100_100)
        }
        val archive = writeGz("evil.tar.gz", tarBytes)
        val dest = tempFolder.newFolder("safe")

        MiniTarExtractor.extractTarGz(archive, dest, jvmFsOps)
    }

    @Test
    fun `skips device nodes cleanly without failing`() {
        val tarBytes = buildTar {
            entry("./dev/null", '3', ByteArray(0), "", 0b110_110_110)
            file("./ok.txt", "ok".toByteArray(), 0b110_100_100)
        }
        val archive = writeGz("dev.tar.gz", tarBytes)
        val dest = tempFolder.newFolder("devroot")

        MiniTarExtractor.extractTarGz(archive, dest, jvmFsOps)

        assertFalse(File(dest, "dev/null").exists())
        assertEquals("ok", File(dest, "ok.txt").readText())
    }

    @Test
    fun `deleteRecursivelyNoFollow does not delete symlink target outside root`() {
        val outsideDir = tempFolder.newFolder("outside")
        val secretFile = File(outsideDir, "secret.txt").apply { writeText("keep me") }
        val rootDir = tempFolder.newFolder("root")
        val linkToOutside = File(rootDir, "link-out")
        Files.createSymbolicLink(linkToOutside.toPath(), outsideDir.toPath())

        assertEquals(0L, MiniTarExtractor.directorySizeBytesNoFollow(rootDir, jvmFsOps))

        MiniTarExtractor.deleteRecursivelyNoFollow(rootDir, jvmFsOps)

        assertFalse(rootDir.exists())
        assertTrue(secretFile.exists())
        assertEquals("keep me", secretFile.readText())
    }

    private fun writeGz(name: String, tarBytes: ByteArray): File {
        val file = tempFolder.newFile(name)
        FileOutputStream(file).use { out ->
            GZIPOutputStream(out).use { gz -> gz.write(tarBytes) }
        }
        return file
    }

    private fun buildTar(block: TarBuilder.() -> Unit): ByteArray {
        val builder = TarBuilder()
        builder.block()
        return builder.finish()
    }

    private class TarBuilder {
        private val out = ByteArrayOutputStream()

        fun dir(name: String, mode: Int) = entry(name, '5', ByteArray(0), "", mode)
        fun file(name: String, data: ByteArray, mode: Int) = entry(name, '0', data, "", mode)
        fun symlink(name: String, target: String) = entry(name, '2', ByteArray(0), target, 0b111_111_111)
        fun hardlink(name: String, target: String) = entry(name, '1', ByteArray(0), target, 0b111_101_101)

        fun entry(name: String, type: Char, data: ByteArray, linkName: String, mode: Int) {
            val header = ByteArray(512)
            writeAscii(header, 0, 100, name)
            writeOctal(header, 100, 8, mode.toLong())
            writeOctal(header, 108, 8, 0L)
            writeOctal(header, 116, 8, 0L)
            writeOctal(header, 124, 12, data.size.toLong())
            writeOctal(header, 136, 12, 0L)
            header[156] = type.code.toByte()
            writeAscii(header, 157, 100, linkName)
            writeAscii(header, 257, 6, "ustar")
            writeAscii(header, 263, 2, "00")
            out.write(header)
            if (data.isNotEmpty()) {
                out.write(data)
                val rem = data.size % 512
                if (rem != 0) out.write(ByteArray(512 - rem))
            }
        }

        fun finish(): ByteArray {
            out.write(ByteArray(1024)) // two zero blocks
            return out.toByteArray()
        }

        private fun writeAscii(buf: ByteArray, offset: Int, len: Int, value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            System.arraycopy(bytes, 0, buf, offset, minOf(bytes.size, len))
        }

        private fun writeOctal(buf: ByteArray, offset: Int, len: Int, value: Long) {
            val str = value.toString(8).padStart(len - 1, '0')
            writeAscii(buf, offset, len - 1, str)
        }
    }

    private fun modeToPosixString(mode: Int): String = buildString {
        val masks = intArrayOf(0x100, 0x80, 0x40, 0x20, 0x10, 0x8, 0x4, 0x2, 0x1)
        val chars = charArrayOf('r', 'w', 'x', 'r', 'w', 'x', 'r', 'w', 'x')
        for (i in masks.indices) {
            append(if (mode and masks[i] != 0) chars[i] else '-')
        }
    }
}
