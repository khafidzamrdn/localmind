package com.localmind.app.core.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ColabKeyringTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun ensureConfiguredWritesPluginAndConfigIdempotentlyWithoutTouchingStore() {
        val alpineDir = tempFolder.newFolder("alpine")
        val storeFile = File(alpineDir, ColabKeyring.KEYRING_STORE_REL)
        storeFile.parentFile?.mkdirs()
        storeFile.writeText("""{"google-colab-cli\u0000oauth_token":"{\"refresh_token\":\"r1\"}"}""")

        ColabKeyring.ensureConfigured(alpineDir)
        val moduleFile = File(alpineDir, ColabKeyring.KEYRING_MODULE_REL)
        val configFile = File(alpineDir, ColabKeyring.KEYRING_CONFIG_REL)
        assertTrue(moduleFile.isFile)
        assertTrue(configFile.isFile)
        assertEquals(ColabKeyring.KEYRING_CONFIG_CONTENT, configFile.readText())
        assertEquals(ColabKeyring.KEYRING_MODULE_CONTENT, moduleFile.readText())

        // Calling again must leave the existing token store untouched.
        val beforeStore = storeFile.readText()
        ColabKeyring.ensureConfigured(alpineDir)
        assertEquals(beforeStore, storeFile.readText())
    }

    @Test
    fun hasStoredCredentialsDetectsValidKeyringAndLegacyTokens() {
        val alpineDir = tempFolder.newFolder("alpine-creds")
        assertFalse(ColabKeyring.hasStoredCredentials(alpineDir))

        val storeFile = File(alpineDir, ColabKeyring.KEYRING_STORE_REL)
        storeFile.parentFile?.mkdirs()
        storeFile.writeText("""{"google-colab-cli\u0000oauth_token":"   "}""")
        assertFalse(ColabKeyring.hasStoredCredentials(alpineDir))

        storeFile.writeText("""{"google-colab-cli\u0000oauth_token":"{\"refresh_token\":\"abc\"}"}""")
        assertTrue(ColabKeyring.hasStoredCredentials(alpineDir))

        storeFile.delete()
        assertFalse(ColabKeyring.hasStoredCredentials(alpineDir))

        val legacyFile = File(alpineDir, ColabKeyring.LEGACY_TOKEN_REL)
        legacyFile.parentFile?.mkdirs()
        legacyFile.writeText("""{"token":"xyz","refresh_token":"r2"}""")
        assertTrue(ColabKeyring.hasStoredCredentials(alpineDir))
    }
}
