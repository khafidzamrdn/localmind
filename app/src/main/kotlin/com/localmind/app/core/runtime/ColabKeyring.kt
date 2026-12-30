package com.localmind.app.core.runtime

import com.localmind.app.core.tool.MiniJson
import java.io.File

/**
 * Configures a pure-Python file-backed backend for `keyring` inside the headless
 * Alpine PRoot runtime so `google-colab-cli` can persist its OAuth2 refresh token
 * without D-Bus / GNOME SecretService.
 *
 * The store lives strictly inside app-private `filesDir/runtime/alpine/root/.config/colab-cli/`
 * with mode `0600` on writes.
 */
object ColabKeyring {

    const val KEYRING_MODULE_REL = "root/.local/lib/localmind-keyring/localmind_keyring.py"
    const val KEYRING_CONFIG_REL = "root/.config/python_keyring/keyringrc.cfg"
    const val KEYRING_STORE_REL = "root/.config/colab-cli/localmind_keyring.json"
    const val LEGACY_TOKEN_REL = "root/.config/colab-cli/token.json"
    const val ADC_TOKEN_REL = "root/.config/gcloud/application_default_credentials.json"

    const val KEYRING_ENTRY_KEY = "google-colab-cli\u0000oauth_token"

    val KEYRING_CONFIG_CONTENT: String = """
        [backend]
        default-keyring=localmind_keyring.FileKeyring
        keyring-path=/root/.local/lib/localmind-keyring
    """.trimIndent() + "\n"

    val KEYRING_MODULE_CONTENT: String = """
        import json
        import os
        import tempfile
        from keyring.backend import KeyringBackend
        from keyring.errors import PasswordDeleteError

        _STORE_PATH = "/root/.config/colab-cli/localmind_keyring.json"


        def _key(service, username):
            return f"{service}\0{username}"


        def _load_store():
            try:
                with open(_STORE_PATH, "r", encoding="utf-8") as handle:
                    data = json.load(handle)
                    return data if isinstance(data, dict) else {}
            except FileNotFoundError:
                return {}
            except Exception:
                return {}


        def _save_store(data):
            parent = os.path.dirname(_STORE_PATH)
            os.makedirs(parent, mode=0o700, exist_ok=True)
            fd, tmp_path = tempfile.mkstemp(prefix=".keyring-", dir=parent)
            try:
                os.chmod(tmp_path, 0o600)
                with os.fdopen(fd, "w", encoding="utf-8") as handle:
                    json.dump(data, handle)
                os.chmod(tmp_path, 0o600)
                os.replace(tmp_path, _STORE_PATH)
            except Exception:
                try:
                    os.unlink(tmp_path)
                except OSError:
                    pass
                raise


        class FileKeyring(KeyringBackend):
            priority = 10

            def get_password(self, service, username):
                return _load_store().get(_key(service, username))

            def set_password(self, service, username, password):
                data = _load_store()
                data[_key(service, username)] = password
                _save_store(data)

            def delete_password(self, service, username):
                data = _load_store()
                entry = _key(service, username)
                if entry not in data:
                    raise PasswordDeleteError("Password not found")
                del data[entry]
                _save_store(data)
    """.trimIndent() + "\n"

    /**
     * Idempotently writes the keyring plugin and `keyringrc.cfg` into [alpineDir].
     * Never modifies or overwrites [KEYRING_STORE_REL].
     */
    fun ensureConfigured(alpineDir: File) {
        if (!alpineDir.exists()) return
        writeIfChanged(File(alpineDir, KEYRING_MODULE_REL), KEYRING_MODULE_CONTENT)
        writeIfChanged(File(alpineDir, KEYRING_CONFIG_REL), KEYRING_CONFIG_CONTENT)
    }

    /** True when Colab OAuth2 or ADC credentials appear to be saved inside [alpineDir]. */
    fun hasStoredCredentials(alpineDir: File): Boolean {
        val storeFile = File(alpineDir, KEYRING_STORE_REL)
        if (storeFile.isFile) {
            val raw = runCatching { storeFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val parsed = MiniJson.parseObject(raw)
                val entry = parsed?.get(KEYRING_ENTRY_KEY) as? String
                if (!entry.isNullOrBlank() && (entry.contains("refresh_token") || entry.contains("token"))) {
                    return true
                }
            }
        }

        val legacyFile = File(alpineDir, LEGACY_TOKEN_REL)
        if (legacyFile.isFile) {
            val raw = runCatching { legacyFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank() && (raw.contains("refresh_token") || raw.contains("token"))) {
                return true
            }
        }

        val adcFile = File(alpineDir, ADC_TOKEN_REL)
        if (adcFile.isFile) {
            val raw = runCatching { adcFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank()) {
                return true
            }
        }

        return false
    }

    private fun writeIfChanged(target: File, content: String) {
        target.parentFile?.mkdirs()
        if (target.isFile) {
            val existing = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
            if (existing == content) return
        }
        runCatching { target.writeText(content, Charsets.UTF_8) }
    }
}
