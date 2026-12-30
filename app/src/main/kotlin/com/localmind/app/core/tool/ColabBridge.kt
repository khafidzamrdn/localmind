package com.localmind.app.core.tool

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.GZIPOutputStream

/** Curated Text-to-Image model entry installable & runnable on Google Colab. */
data class ColabImageModel(
    val id: String,
    val name: String,
    val family: String,
    val styleTag: String,
    val approxSize: String,
    val minGpu: String,
    val defaultSteps: Int,
    val defaultSize: String,
    val defaultGuidance: Double,
    val requiresHfToken: Boolean = false,
    val summary: String,
)

/** One HuggingFace Hub model cache directory found on the remote Colab VM. */
data class ColabCachedModel(
    val id: String,
    val sizeBytes: Long,
)

/** Snapshot of the active remote Colab GPU, loaded pipeline, free disk, and model cache. */
data class ColabRemoteInventory(
    val gpuInfo: String? = null,
    val loadedModelId: String? = null,
    val diskFreeSummary: String? = null,
    val cachedModels: List<ColabCachedModel> = emptyList(),
)

/** Result of probing the remote Colab VM before starting a chunked model upload. */
data class UploadProbeResult(
    val state: String,
    val offsetBytes: Long,
)

/**
 * Builds safe, single-line Micro Runtime commands for driving `google-colab-cli`
 * (`colab new`, `colab exec`, `colab status`, `colab stop`, `colab download`, `colab upload`)
 * to install, upload, warm up, inspect, and run text-to-image models on a remote Colab GPU.
 *
 * Security notes:
 * - All prompt/model/session arguments are single-quote escaped for bash and
 *   passed to Python via `colab exec --env` rather than interpolated into code.
 * - Generated images are saved to `/workspace/images/` inside Micro Runtime
 *   (app-private `filesDir/runtime/workspace/images/`), so no external storage
 *   permission is required to preview or share them.
 */
object ColabBridge {

    const val OUTPUT_DIR = "/workspace/images"
    const val SCRIPT_DIR = "/root/localmind-colab"
    const val SCRIPT_PATH = "/root/localmind-colab/generate.py"
    const val PREPARE_SCRIPT_PATH = "/root/localmind-colab/prepare_model.py"
    const val INSPECT_SCRIPT_PATH = "/root/localmind-colab/inspect_models.py"
    const val CLEAR_CACHE_SCRIPT_PATH = "/root/localmind-colab/clear_cache.py"
    const val UPLOAD_PROBE_SCRIPT_PATH = "/root/localmind-colab/upload_probe.py"
    const val UPLOAD_APPEND_SCRIPT_PATH = "/root/localmind-colab/upload_append.py"
    const val UPLOAD_FINALIZE_SCRIPT_PATH = "/root/localmind-colab/upload_finalize.py"

    const val REMOTE_MODELS_DIR = "/content/localmind_models"
    const val LOCAL_UPLOAD_CHUNK_PATH = "/workspace/upload_chunk.bin"
    const val REMOTE_TEMP_CHUNK_PATH = "/content/localmind_models/.lm_chunk.bin"
    // 4 MiB raw (~5.3 MiB base64 JSON) avoids write timeouts over mobile 4G connections.
    const val UPLOAD_CHUNK_BYTES = 4 * 1024 * 1024

    const val IMAGE_MARKER = "LOCALMIND_IMAGE="
    const val AUTH_URL_MARKER = "LOCALMIND_COLAB_AUTH_URL="
    const val AUTH_OK_MARKER = "LOCALMIND_COLAB_AUTH=OK"
    const val AUTH_EMAIL_MARKER = "LOCALMIND_COLAB_EMAIL="
    const val MODEL_READY_MARKER = "LOCALMIND_MODEL_READY="
    const val GPU_INFO_MARKER = "LOCALMIND_GPU_INFO="
    const val LOADED_MODEL_MARKER = "LOCALMIND_LOADED_MODEL="
    const val DISK_FREE_MARKER = "LOCALMIND_DISK_FREE="
    const val CACHED_MODEL_MARKER = "LOCALMIND_CACHED_MODEL="
    const val CACHE_CLEARED_MARKER = "LOCALMIND_CACHE_CLEARED="
    const val UPLOAD_STATE_MARKER = "LOCALMIND_UPLOAD_STATE="
    const val UPLOAD_OFFSET_MARKER = "LOCALMIND_UPLOAD_OFFSET="
    const val CHUNK_OK_MARKER = "LOCALMIND_CHUNK_OK="
    const val UPLOAD_DONE_MARKER = "LOCALMIND_UPLOAD_DONE="
    const val OAUTH_STATE_PATH = "/tmp/lm_colab_oauth_state.json"

    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

    val GPU_OPTIONS = listOf("T4", "L4", "A100", "CPU")
    val SIZE_OPTIONS = listOf("512x512", "768x768", "1024x1024")
    val STEP_OPTIONS = listOf(0, 4, 12, 20, 25, 30)
    val TIMEOUT_OPTIONS_SECONDS = listOf(120, 240, 360, 600)
    val FAMILY_HINTS = listOf("AUTO", "SD15", "SDXL", "FLUX_GGUF")
    val SUPPORTED_LOCAL_EXTENSIONS = listOf(".safetensors", ".ckpt", ".gguf")

    val MODEL_CATALOG: List<ColabImageModel> = listOf(
        ColabImageModel(
            id = "stabilityai/sdxl-turbo",
            name = "SDXL Turbo",
            family = "SDXL Turbo",
            styleTag = "Fast",
            approxSize = "~6.9 GB",
            minGpu = "T4 (15 GB)",
            defaultSteps = 4,
            defaultSize = "512x512",
            defaultGuidance = 0.0,
            requiresHfToken = false,
            summary = "Ultra-fast 1-4 step generation for quick drafts and previews.",
        ),
        ColabImageModel(
            id = "Lykon/dreamshaper-8",
            name = "DreamShaper 8",
            family = "SD 1.5",
            styleTag = "Photorealistic",
            approxSize = "~2.1 GB",
            minGpu = "T4 (15 GB)",
            defaultSteps = 20,
            defaultSize = "512x512",
            defaultGuidance = 7.5,
            requiresHfToken = false,
            summary = "Small, fast download with strong photorealism and illustration balance.",
        ),
        ColabImageModel(
            id = "stable-diffusion-v1-5/stable-diffusion-v1-5",
            name = "SD 1.5",
            family = "SD 1.5",
            styleTag = "Lightweight",
            approxSize = "~4.2 GB",
            minGpu = "T4 (15 GB)",
            defaultSteps = 20,
            defaultSize = "512x512",
            defaultGuidance = 7.5,
            requiresHfToken = false,
            summary = "Classic versatile Stable Diffusion checkpoint compatible with most prompts.",
        ),
        ColabImageModel(
            id = "cagliostrolc/animagine-xl-3.1",
            name = "Animagine XL 3.1",
            family = "SDXL",
            styleTag = "Anime",
            approxSize = "~6.9 GB",
            minGpu = "T4 (15 GB)",
            defaultSteps = 25,
            defaultSize = "1024x1024",
            defaultGuidance = 7.0,
            requiresHfToken = false,
            summary = "High-resolution anime and stylized character generation on SDXL.",
        ),
        ColabImageModel(
            id = "stabilityai/stable-diffusion-xl-base-1.0",
            name = "SDXL Base 1.0",
            family = "SDXL",
            styleTag = "High Detail",
            approxSize = "~6.9 GB",
            minGpu = "T4 (15 GB)",
            defaultSteps = 25,
            defaultSize = "1024x1024",
            defaultGuidance = 7.5,
            requiresHfToken = false,
            summary = "Official SDXL base model for detailed 1024x1024 compositions.",
        ),
        ColabImageModel(
            id = "black-forest-labs/FLUX.1-schnell",
            name = "FLUX.1-schnell",
            family = "FLUX",
            styleTag = "Next-Gen",
            approxSize = "~23 GB",
            minGpu = "L4 / T4 offload",
            defaultSteps = 4,
            defaultSize = "1024x1024",
            defaultGuidance = 0.0,
            requiresHfToken = true,
            summary = "High-quality 4-step typography & realism. Requires HF_TOKEN and uses CPU offload on T4.",
        ),
    )

    val MODEL_PRESETS: List<Pair<String, String>> = MODEL_CATALOG.map { it.name to it.id }

    fun findCatalogModel(modelId: String): ColabImageModel? {
        val trimmed = modelId.trim()
        return MODEL_CATALOG.firstOrNull { it.id.equals(trimmed, ignoreCase = true) }
    }

    fun defaultStepsFor(modelId: String): Int {
        findCatalogModel(modelId)?.let { return it.defaultSteps }
        val lower = modelId.lowercase()
        return if ("turbo" in lower || "schnell" in lower) 4 else 20
    }

    fun defaultSizeFor(modelId: String): String {
        findCatalogModel(modelId)?.let { return it.defaultSize }
        val lower = modelId.lowercase()
        return if (("xl" in lower && "turbo" !in lower) || "flux" in lower || "sd3" in lower) "1024x1024" else "512x512"
    }

    fun defaultGuidanceFor(modelId: String): Double {
        findCatalogModel(modelId)?.let { return it.defaultGuidance }
        val lower = modelId.lowercase()
        return when {
            "turbo" in lower || "schnell" in lower -> 0.0
            "animagine" in lower -> 7.0
            else -> 7.5
        }
    }

    /** Pure-JVM safe bash single-quote escaping. */
    fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    /** Checks session name format to keep CLI args clean and unambiguous. */
    fun sanitizeSessionName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "-").trim('-')
        return cleaned.ifBlank { "localmind-img" }.take(32)
    }

    /** Parses `WxH` clamped to safe 256..1024 dimensions divisible by 8. */
    fun parseSize(raw: String?): Pair<Int, Int> {
        val match = Regex("""^\s*(\d{3,4})\s*[xX×]\s*(\d{3,4})\s*$""").matchEntire(raw.orEmpty())
            ?: return 512 to 512
        val w = (match.groupValues[1].toIntOrNull() ?: 512).coerceIn(256, 1024)
        val h = (match.groupValues[2].toIntOrNull() ?: 512).coerceIn(256, 1024)
        return (w - (w % 8)) to (h - (h % 8))
    }

    /** Extracts the output image path emitted by `generate.py` / wrapper script. */
    fun parseImagePath(stdout: String): String? {
        return stdout.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith(IMAGE_MARKER) }
            ?.removePrefix(IMAGE_MARKER)
            ?.trim()
            ?.takeIf { it.startsWith("/") && (it.endsWith(".png", true) || it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) || it.endsWith(".webp", true)) }
    }

    /** Extracts a Google OAuth consent URL emitted by [startLoginCommand]. */
    fun parseAuthUrl(stdout: String): String? {
        return stdout.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith(AUTH_URL_MARKER) }
            ?.removePrefix(AUTH_URL_MARKER)
            ?.trim()
            ?.takeIf { it.startsWith("https://accounts.google.com/") }
    }

    /** Extracts an account email from [AUTH_EMAIL_MARKER] or `colab whoami` output. */
    fun parseEmail(output: String): String? {
        val marked = output.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith(AUTH_EMAIL_MARKER) }
            ?.removePrefix(AUTH_EMAIL_MARKER)
            ?.trim()
        if (!marked.isNullOrBlank() && EMAIL_REGEX.matches(marked)) return marked
        return EMAIL_REGEX.find(output)?.value
    }

    /** True when [finishLoginCommand] confirmed token persistence. */
    fun isAuthCompleted(stdout: String): Boolean =
        stdout.lineSequence().any { it.trim() == AUTH_OK_MARKER }

    /** True when [buildInstallModelCommand] confirmed model download & warm-up. */
    fun isModelReady(stdout: String): Boolean =
        stdout.lineSequence().any { it.trim().startsWith(MODEL_READY_MARKER) }

    /** Parses GPU info, loaded model, free disk, and cached HuggingFace models from stdout. */
    fun parseRemoteInventory(stdout: String): ColabRemoteInventory {
        var gpuInfo: String? = null
        var loadedModelId: String? = null
        var diskFreeSummary: String? = null
        val cached = mutableListOf<ColabCachedModel>()
        stdout.lineSequence().map { it.trim() }.forEach { line ->
            when {
                line.startsWith(GPU_INFO_MARKER) -> {
                    gpuInfo = line.removePrefix(GPU_INFO_MARKER).trim().ifBlank { null }
                }
                line.startsWith(LOADED_MODEL_MARKER) -> {
                    val value = line.removePrefix(LOADED_MODEL_MARKER).trim()
                    loadedModelId = if (value.isBlank() || value.equals("none", ignoreCase = true)) null else value
                }
                line.startsWith(DISK_FREE_MARKER) -> {
                    diskFreeSummary = line.removePrefix(DISK_FREE_MARKER).trim().ifBlank { null }
                }
                line.startsWith(CACHED_MODEL_MARKER) -> {
                    val payload = line.removePrefix(CACHED_MODEL_MARKER).trim()
                    val sep = payload.lastIndexOf('|')
                    if (sep > 0) {
                        val id = payload.substring(0, sep).trim()
                        val bytes = payload.substring(sep + 1).trim().toLongOrNull() ?: 0L
                        if (id.isNotEmpty()) {
                            cached += ColabCachedModel(id = id, sizeBytes = bytes.coerceAtLeast(0L))
                        }
                    }
                }
            }
        }
        return ColabRemoteInventory(
            gpuInfo = gpuInfo,
            loadedModelId = loadedModelId,
            diskFreeSummary = diskFreeSummary,
            cachedModels = cached.sortedByDescending { it.sizeBytes },
        )
    }

    /** True if [fileName] has a supported local checkpoint extension. */
    fun isSupportedLocalModelFile(fileName: String): Boolean {
        val lower = fileName.trim().lowercase()
        return SUPPORTED_LOCAL_EXTENSIONS.any { lower.endsWith(it) }
    }

    /** Produces a safe basename preserving the extension and rejecting traversal. */
    fun sanitizeModelFileName(displayName: String): String {
        val raw = displayName.substringAfterLast('/').substringAfterLast('\\').trim()
        val lower = raw.lowercase()
        val ext = SUPPORTED_LOCAL_EXTENSIONS.firstOrNull { lower.endsWith(it) } ?: ".safetensors"
        val stemRaw = if (SUPPORTED_LOCAL_EXTENSIONS.any { lower.endsWith(it) }) {
            raw.dropLast(ext.length)
        } else {
            raw
        }
        val safeStem = stemRaw
            .replace("..", "_")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('.', '-', '_')
            .ifBlank { "model" }
            .take((96 - ext.length).coerceAtLeast(8))
        return safeStem + ext
    }

    fun remoteModelPathFor(displayName: String): String =
        "$REMOTE_MODELS_DIR/${sanitizeModelFileName(displayName)}"

    fun defaultFamilyHintFor(fileName: String, sizeBytes: Long): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".gguf") -> "FLUX_GGUF"
            "xl" in lower || "pony" in lower || "illustrious" in lower || sizeBytes > 4_500_000_000L -> "SDXL"
            else -> "AUTO"
        }
    }

    fun parseUploadProbe(stdout: String): UploadProbeResult? {
        var state: String? = null
        var offset = 0L
        stdout.lineSequence().map { it.trim() }.forEach { line ->
            when {
                line.startsWith(UPLOAD_STATE_MARKER) -> {
                    state = line.removePrefix(UPLOAD_STATE_MARKER).trim().uppercase()
                }
                line.startsWith(UPLOAD_OFFSET_MARKER) -> {
                    offset = line.removePrefix(UPLOAD_OFFSET_MARKER).trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                }
            }
        }
        return state?.takeIf { it in setOf("COMPLETE", "RESUME", "START") }?.let {
            UploadProbeResult(state = it, offsetBytes = offset)
        }
    }

    fun isChunkAppended(stdout: String): Boolean =
        stdout.lineSequence().any { it.trim().startsWith(CHUNK_OK_MARKER) }

    fun isUploadFinalized(stdout: String): Boolean =
        stdout.lineSequence().any { it.trim().startsWith(UPLOAD_DONE_MARKER) }

    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]|\[[0-9;]{1,6}m""")

    /** Strips raw terminal ANSI color codes (including bare `[0;31m` variants) from Colab output. */
    fun stripAnsi(raw: String): String =
        raw.replace(ANSI_ESCAPE_REGEX, "").replace("\r", "")

    /** Cleans ANSI codes and returns the trailing [maxChars] so real errors/status are always visible. */
    fun formatTailLog(raw: String, maxChars: Int = 3_500): String {
        val cleaned = stripAnsi(raw).trim()
        if (cleaned.length <= maxChars) return cleaned
        return "…\n" + cleaned.takeLast(maxChars).trimStart()
    }

    /**
     * Idempotently writes all LocalMind Colab helper scripts into
     * `<alpineDir>/root/localmind-colab/` and ensures `<workspaceDir>/images` exists.
     */
    fun ensureLocalScripts(alpineDir: File, workspaceDir: File? = null) {
        if (alpineDir.exists()) {
            val scriptDir = File(alpineDir, "root/localmind-colab")
            scriptDir.mkdirs()
            writeScriptIfChanged(File(scriptDir, "generate.py"), REMOTE_PYTHON_SCRIPT)
            writeScriptIfChanged(File(scriptDir, "prepare_model.py"), PREPARE_MODEL_PYTHON)
            writeScriptIfChanged(File(scriptDir, "inspect_models.py"), INSPECT_COLAB_MODELS_PYTHON)
            writeScriptIfChanged(File(scriptDir, "clear_cache.py"), CLEAR_COLAB_CACHE_PYTHON)
            writeScriptIfChanged(File(scriptDir, "upload_probe.py"), UPLOAD_PROBE_PYTHON)
            writeScriptIfChanged(File(scriptDir, "upload_append.py"), UPLOAD_APPEND_PYTHON)
            writeScriptIfChanged(File(scriptDir, "upload_finalize.py"), UPLOAD_FINALIZE_PYTHON)
        }
        if (workspaceDir != null) {
            File(workspaceDir, "images").mkdirs()
        }
    }

    private fun writeScriptIfChanged(target: File, content: String) {
        if (target.isFile) {
            val existing = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
            if (existing == content) return
        }
        runCatching { target.writeText(content, Charsets.UTF_8) }
    }

    /**
     * Maps a guest `/workspace/...` image path to its real host path inside
     * `filesDir/runtime/workspace/`, rejecting path traversal segments.
     */
    fun mapGuestPathToHost(guestPath: String, workspaceDir: File): String {
        val trimmed = guestPath.trim()
        if (!trimmed.startsWith("/workspace/")) return trimmed
        val rel = trimmed.removePrefix("/workspace/").trimStart('/')
        if (rel.isEmpty() || rel.split('/').any { it == ".." || it.isEmpty() }) {
            throw SecurityException("Invalid workspace image path: $guestPath")
        }
        val canonicalRoot = workspaceDir.canonicalFile
        val resolved = File(canonicalRoot, rel).canonicalFile
        if (resolved.path != canonicalRoot.path && !resolved.path.startsWith("${canonicalRoot.path}/")) {
            throw SecurityException("Workspace image path escapes root: $guestPath")
        }
        return resolved.absolutePath
    }

    /** Quick health check command run inside Micro Runtime. */
    fun statusCommand(sessionName: String): String {
        val session = shellQuote(sanitizeSessionName(sessionName))
        return "command -v colab && (colab --version 2>&1 || colab version 2>&1); echo '---'; colab status -s $session 2>&1 || true"
    }

    /** Starts a Colab VM session with the chosen accelerator. */
    fun startVmCommand(sessionName: String, gpu: String): String {
        val session = shellQuote(sanitizeSessionName(sessionName))
        val safeGpu = gpu.trim().uppercase().takeIf { it in GPU_OPTIONS } ?: "T4"
        val gpuFlag = if (safeGpu == "CPU") "" else " --gpu $safeGpu"
        return "colab new -s $session$gpuFlag 2>&1"
    }

    /** Lists active Colab backend sessions. */
    fun sessionsCommand(): String = "colab sessions 2>&1"

    /** Displays Colab compute-unit balance and usage rate. */
    fun usageCommand(): String = "colab usage 2>&1"

    /** Displays the currently authenticated Google account and scopes. */
    fun whoamiCommand(): String = "colab whoami 2>&1"

    /** Signs out of Colab CLI and cleans any pending OAuth state file. */
    fun logoutCommand(): String =
        "colab logout 2>&1; rm -f $OAUTH_STATE_PATH; echo 'LOCALMIND_COLAB_LOGOUT=OK'"

    /** Stops the remote Colab VM to prevent burning idle compute units. */
    fun stopCommand(sessionName: String): String {
        val session = shellQuote(sanitizeSessionName(sessionName))
        return "colab stop -s $session"
    }

    /**
     * Step 1 of non-interactive OAuth2 login for `google-colab-cli`.
     * Generates the authorization URL, preserves PKCE `code_verifier` and `state`
     * in [OAUTH_STATE_PATH] (mode `0600`), and prints [AUTH_URL_MARKER].
     */
    fun startLoginCommand(): String {
        val b64 = Base64.getEncoder().encodeToString(START_LOGIN_PYTHON.toByteArray(Charsets.UTF_8))
        return "python3 -c \"import base64; exec(base64.b64decode('$b64').decode('utf-8'))\""
    }

    /**
     * Step 2 of non-interactive OAuth2 login for `google-colab-cli`.
     * Exchanges the pasted authorization code via the saved PKCE state, persists
     * credentials into the headless keyring, deletes [OAUTH_STATE_PATH], and prints
     * [AUTH_OK_MARKER].
     */
    fun finishLoginCommand(authCode: String): String {
        val b64 = Base64.getEncoder().encodeToString(FINISH_LOGIN_PYTHON.toByteArray(Charsets.UTF_8))
        val qCode = shellQuote(authCode.trim())
        return "LM_COLAB_AUTH_CODE=$qCode python3 -c \"import base64; exec(base64.b64decode('$b64').decode('utf-8'))\""
    }

    /**
     * Installs/refreshes `/root/localmind-colab/generate.py` using gzip + base64
     * decoding so quoting cannot corrupt Python indentation and the command stays
     * compact under 4,000 characters.
     */
    fun setupCommand(): String {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(REMOTE_PYTHON_SCRIPT.toByteArray(Charsets.UTF_8)) }
        val b64 = Base64.getEncoder().encodeToString(out.toByteArray())
        return "mkdir -p $SCRIPT_DIR $OUTPUT_DIR && echo '$b64' | base64 -d | gunzip > $SCRIPT_PATH && echo 'LOCALMIND_SETUP=OK'"
    }

    /** Probes remote Colab VM disk for resumable chunked upload state. */
    fun buildUploadProbeCommand(
        sessionName: String,
        gpu: String,
        remotePath: String,
        expectedSizeBytes: Long,
        chunkSizeBytes: Int = UPLOAD_CHUNK_BYTES,
    ): String {
        val session = sanitizeSessionName(sessionName)
        val safeGpu = gpu.trim().uppercase().takeIf { it in GPU_OPTIONS } ?: "T4"
        val gpuFlag = if (safeGpu == "CPU") "" else " --gpu $safeGpu"
        val qSession = shellQuote(session)
        val qRemote = shellQuote(remotePath.trim())
        return buildString {
            append("(colab status -s $qSession >/dev/null 2>&1 || colab new -s $qSession$gpuFlag) && ")
            append("colab exec --timeout 60 -s $qSession -f $UPLOAD_PROBE_SCRIPT_PATH ")
            append("--env LM_REMOTE_PATH=$qRemote ")
            append("--env LM_TOTAL_SIZE=$expectedSizeBytes ")
            append("--env LM_CHUNK_SIZE=$chunkSizeBytes 2>&1")
        }
    }

    /** Uploads `/workspace/upload_chunk.bin` and verifies+appends it to [remotePartPath]. */
    fun buildUploadChunkCommand(
        sessionName: String,
        remotePartPath: String,
        chunkSha256Hex: String,
        expectedOffsetBytes: Long,
    ): String {
        val qSession = shellQuote(sanitizeSessionName(sessionName))
        val qPart = shellQuote(remotePartPath.trim())
        val qSha = shellQuote(chunkSha256Hex.trim().lowercase())
        return buildString {
            append("colab upload -s $qSession $LOCAL_UPLOAD_CHUNK_PATH $REMOTE_TEMP_CHUNK_PATH 2>&1 && ")
            append("colab exec --timeout 120 -s $qSession -f $UPLOAD_APPEND_SCRIPT_PATH ")
            append("--env LM_PART=$qPart ")
            append("--env LM_CHUNK=$REMOTE_TEMP_CHUNK_PATH ")
            append("--env LM_SHA256=$qSha ")
            append("--env LM_OFFSET=$expectedOffsetBytes 2>&1")
        }
    }

    /** Verifies final file size and atomically renames `<remotePath>.part` into [remotePath]. */
    fun buildUploadFinalizeCommand(
        sessionName: String,
        remotePath: String,
        expectedSizeBytes: Long,
    ): String {
        val qSession = shellQuote(sanitizeSessionName(sessionName))
        val qRemote = shellQuote(remotePath.trim())
        return buildString {
            append("colab exec --timeout 60 -s $qSession -f $UPLOAD_FINALIZE_SCRIPT_PATH ")
            append("--env LM_REMOTE_PATH=$qRemote ")
            append("--env LM_TOTAL_SIZE=$expectedSizeBytes 2>&1")
        }
    }

    /** Downloads & warms up [modelId] inside the active Colab session kernel. */
    fun buildInstallModelCommand(
        sessionName: String,
        gpu: String,
        modelId: String,
        hfToken: String? = null,
        familyHint: String? = null,
    ): String {
        val session = sanitizeSessionName(sessionName)
        val safeGpu = gpu.trim().uppercase().takeIf { it in GPU_OPTIONS } ?: "T4"
        val safeModel = modelId.trim().ifBlank { "stabilityai/sdxl-turbo" }
        val gpuFlag = if (safeGpu == "CPU") "" else " --gpu $safeGpu"
        val qSession = shellQuote(session)
        val qModel = shellQuote(safeModel)
        val cleanToken = hfToken?.trim()?.takeIf { it.isNotEmpty() }
        val cleanFamily = familyHint?.trim()?.uppercase()?.takeIf { it in FAMILY_HINTS && it != "AUTO" }

        return buildString {
            append("(colab status -s $qSession >/dev/null 2>&1 || colab new -s $qSession$gpuFlag) && ")
            append("colab exec --timeout 900 -s $qSession -f $PREPARE_SCRIPT_PATH ")
            append("--env LM_MODEL=$qModel")
            if (cleanFamily != null) {
                append(" --env LM_FAMILY=${shellQuote(cleanFamily)}")
            }
            if (cleanToken != null) {
                append(" --env HF_TOKEN=${shellQuote(cleanToken)}")
            }
            append(" 2>&1")
        }
    }

    /** Inspects the active Colab VM GPU, loaded pipeline, free disk, and HF cache. */
    fun buildInspectModelsCommand(sessionName: String): String {
        val qSession = shellQuote(sanitizeSessionName(sessionName))
        return "colab exec --timeout 60 -s $qSession -f $INSPECT_SCRIPT_PATH 2>&1"
    }

    /** Clears one cached model or the entire HuggingFace image model cache on Colab. */
    fun buildClearModelCacheCommand(sessionName: String, modelId: String? = null): String {
        val qSession = shellQuote(sanitizeSessionName(sessionName))
        val target = modelId?.trim()?.takeIf { it.isNotEmpty() }
        return buildString {
            append("colab exec --timeout 60 -s $qSession -f $CLEAR_CACHE_SCRIPT_PATH")
            if (target != null) {
                append(" --env LM_CLEAR_MODEL=${shellQuote(target)}")
            }
            append(" 2>&1")
        }
    }

    /**
     * Builds the single-line command run inside Micro Runtime:
     * 1. Ensures `/workspace/images` and `generate.py` exist.
     * 2. Reuses or creates the named Colab session (`-s <name>`).
     * 3. Executes `generate.py` on Colab with `--env` arguments (pipeline stays cached in kernel RAM).
     * 4. Downloads `/content/lm_out.png` to `/workspace/images/lm_<ts>.png` and prints `LOCALMIND_IMAGE=<path>`.
     */
    fun buildGenerateCommand(
        sessionName: String,
        gpu: String,
        modelId: String,
        prompt: String,
        negativePrompt: String?,
        size: String?,
        steps: Int?,
        timestampMillis: Long = System.currentTimeMillis(),
        hfToken: String? = null,
        guidance: Double? = null,
        seed: Long? = null,
        familyHint: String? = null,
    ): String {
        val session = sanitizeSessionName(sessionName)
        val safeGpu = gpu.trim().uppercase().takeIf { it in GPU_OPTIONS } ?: "T4"
        val safeModel = modelId.trim().ifBlank { "stabilityai/sdxl-turbo" }
        val (w, h) = parseSize(size)
        val safeSteps = (steps ?: defaultStepsFor(safeModel)).coerceIn(1, 50)
        val localOut = "$OUTPUT_DIR/lm_$timestampMillis.png"

        val gpuFlag = if (safeGpu == "CPU") "" else " --gpu $safeGpu"
        val qSession = shellQuote(session)
        val qModel = shellQuote(safeModel)
        val qPrompt = shellQuote(prompt.trim())
        val qNeg = shellQuote(negativePrompt.orEmpty().trim())
        val qOut = shellQuote(localOut)
        val cleanToken = hfToken?.trim()?.takeIf { it.isNotEmpty() }
        val cleanFamily = familyHint?.trim()?.uppercase()?.takeIf { it in FAMILY_HINTS && it != "AUTO" }

        return buildString {
            append("test -f $SCRIPT_PATH || { echo 'Missing $SCRIPT_PATH — tap Setup script in Tools first.' >&2; exit 2; }; ")
            append("mkdir -p $OUTPUT_DIR && ")
            append("(colab status -s $qSession >/dev/null 2>&1 || colab new -s $qSession$gpuFlag) && ")
            append("colab exec -s $qSession -f $SCRIPT_PATH ")
            append("--env LM_MODEL=$qModel ")
            append("--env LM_PROMPT=$qPrompt ")
            append("--env LM_NEG=$qNeg ")
            append("--env LM_WIDTH=$w ")
            append("--env LM_HEIGHT=$h ")
            append("--env LM_STEPS=$safeSteps")
            if (cleanFamily != null) {
                append(" --env LM_FAMILY=${shellQuote(cleanFamily)}")
            }
            if (guidance != null) {
                append(" --env LM_GUIDANCE=$guidance")
            }
            if (seed != null) {
                append(" --env LM_SEED=$seed")
            }
            if (cleanToken != null) {
                append(" --env HF_TOKEN=${shellQuote(cleanToken)}")
            }
            append(" && ")
            append("colab download -s $qSession /content/lm_out.png $qOut && ")
            append("echo '${IMAGE_MARKER}'$qOut")
        }
    }

    /**
     * Python script executed inside the remote Google Colab kernel.
     * Supports SD 1.5, SDXL, SDXL Turbo, Animagine XL, FLUX, SD3, and single-file
     * `.safetensors`/`.ckpt` URLs while keeping the active pipeline cached in RAM.
     */
    val REMOTE_PYTHON_SCRIPT = """
import os, sys, subprocess

model_id = os.environ.get("LM_MODEL", "stabilityai/sdxl-turbo").strip()
family = os.environ.get("LM_FAMILY", "AUTO").strip().upper()
prompt = os.environ.get("LM_PROMPT", "").strip()
neg = os.environ.get("LM_NEG", "").strip() or None
width = int(os.environ.get("LM_WIDTH", "512"))
height = int(os.environ.get("LM_HEIGHT", "512"))
steps = int(os.environ.get("LM_STEPS", "4"))
guidance_env = os.environ.get("LM_GUIDANCE", "").strip()
seed_env = os.environ.get("LM_SEED", "").strip()
hf_token = os.environ.get("HF_TOKEN", "").strip() or None

if not prompt:
    sys.exit("LM_PROMPT is empty")
if model_id.startswith("$REMOTE_MODELS_DIR/") and not os.path.isfile(model_id):
    sys.exit(f"Model file not found on this Colab VM: {model_id}. Tap Upload & Warm Up first.")

lower = model_id.lower()
is_gguf = lower.endswith(".gguf") or family == "FLUX_GGUF"
need_extra = is_gguf or ("flux" in lower or "sd3" in lower)

def _ensure_pkgs():
    missing = []
    for mod, pkg in [
        ("diffusers", "diffusers"),
        ("transformers", "transformers"),
        ("accelerate", "accelerate"),
        ("safetensors", "safetensors"),
        ("PIL", "Pillow"),
    ]:
        try:
            __import__(mod)
        except ImportError:
            missing.append(pkg)
    if need_extra:
        for mod, pkg in [("sentencepiece", "sentencepiece"), ("google.protobuf", "protobuf")]:
            try:
                __import__(mod)
            except ImportError:
                missing.append(pkg)
    if is_gguf:
        try:
            __import__("gguf")
        except ImportError:
            missing.append("gguf")
    if missing:
        print(f"[localmind] Installing {', '.join(missing)}...", flush=True)
        subprocess.check_call([sys.executable, "-m", "pip", "install", "-q", *missing])

_ensure_pkgs()
import torch
from diffusers import AutoPipelineForText2Image

device = "cuda" if torch.cuda.is_available() else "cpu"
if device == "cuda" and need_extra and getattr(torch.cuda, "is_bf16_supported", lambda: False)():
    dtype = torch.bfloat16
elif device == "cuda":
    dtype = torch.float16
else:
    dtype = torch.float32

vram_gb = 0.0
if device == "cuda":
    props = torch.cuda.get_device_properties(0)
    vram_gb = props.total_memory / (1024 ** 3)

def _prefer_xl(target, tl):
    if family == "SDXL":
        return True
    if family == "SD15":
        return False
    if any(k in tl for k in ("xl", "pony", "illustrious")):
        return True
    if os.path.isfile(target):
        try:
            return os.path.getsize(target) > 4_500_000_000
        except OSError:
            pass
    return False

def _load_pipeline(target):
    tl = target.lower()
    token_kw = {"token": hf_token} if hf_token else {}
    if is_gguf:
        from diffusers import FluxPipeline, FluxTransformer2DModel, GGUFQuantizationConfig
        print("[localmind] Loading FLUX GGUF transformer...", flush=True)
        transformer = FluxTransformer2DModel.from_single_file(
            target,
            quantization_config=GGUFQuantizationConfig(compute_dtype=dtype),
            torch_dtype=dtype,
        )
        return FluxPipeline.from_pretrained(
            "black-forest-labs/FLUX.1-schnell",
            transformer=transformer,
            torch_dtype=dtype,
            **token_kw,
        )
    is_single = (
        tl.endswith(".safetensors")
        or tl.endswith(".ckpt")
        or tl.startswith("http://")
        or tl.startswith("https://")
        or os.path.isfile(target)
    )
    if is_single:
        from diffusers import StableDiffusionPipeline, StableDiffusionXLPipeline
        primary = StableDiffusionXLPipeline if _prefer_xl(target, tl) else StableDiffusionPipeline
        fallback = StableDiffusionPipeline if primary is StableDiffusionXLPipeline else StableDiffusionXLPipeline
        try:
            return primary.from_single_file(target, torch_dtype=dtype, **token_kw)
        except Exception as first_err:
            print(f"[localmind] Single-file primary loader failed ({first_err}), retrying fallback...", flush=True)
            return fallback.from_single_file(target, torch_dtype=dtype, **token_kw)
    if device == "cuda" and dtype == torch.float16 and _prefer_xl(target, tl):
        try:
            return AutoPipelineForText2Image.from_pretrained(target, torch_dtype=dtype, variant="fp16", **token_kw)
        except Exception as err:
            if "variant" in str(err).lower() or "fp16" in str(err).lower() or "safetensors" in str(err).lower():
                print("[localmind] No fp16 variant found, retrying default weights...", flush=True)
                return AutoPipelineForText2Image.from_pretrained(target, torch_dtype=dtype, **token_kw)
            raise
    return AutoPipelineForText2Image.from_pretrained(target, torch_dtype=dtype, **token_kw)

cache_key = f"{model_id}|{family}"
cache = globals().setdefault("_LM_PIPE_CACHE", {})
if cache.get("cache_key") != cache_key:
    print(f"[localmind] Loading {model_id} [{family}] on {device} ({dtype}, VRAM {vram_gb:.1f} GB)...", flush=True)
    pipe = _load_pipeline(model_id)
    if device == "cuda" and need_extra and vram_gb < 22.0 and hasattr(pipe, "enable_model_cpu_offload"):
        print("[localmind] Enabling model CPU offload for T4/low-VRAM GPU...", flush=True)
        pipe.enable_model_cpu_offload()
        if hasattr(pipe, "enable_vae_tiling"):
            pipe.enable_vae_tiling()
    else:
        pipe = pipe.to(device)
        if device == "cuda":
            if hasattr(pipe, "enable_attention_slicing"):
                pipe.enable_attention_slicing()
            if hasattr(pipe, "enable_vae_slicing"):
                pipe.enable_vae_slicing()
    cache["model_id"] = model_id
    cache["cache_key"] = cache_key
    cache["pipe"] = pipe
else:
    pipe = cache["pipe"]
    print(f"[localmind] Reusing cached {model_id} on {device}", flush=True)

if guidance_env:
    guidance = float(guidance_env)
elif is_gguf or "flux" in lower or "turbo" in lower or "schnell" in lower:
    guidance = 0.0
elif "animagine" in lower:
    guidance = 7.0
else:
    guidance = 7.5

kwargs = {
    "prompt": prompt,
    "width": width,
    "height": height,
    "num_inference_steps": steps,
    "guidance_scale": guidance,
}
if neg and guidance > 0.0:
    kwargs["negative_prompt"] = neg
if seed_env:
    gen_device = "cuda" if (device == "cuda" and not (need_extra and vram_gb < 22.0)) else "cpu"
    kwargs["generator"] = torch.Generator(device=gen_device).manual_seed(int(seed_env))

print(f"[localmind] Generating {width}x{height}, {steps} steps, cfg={guidance}...", flush=True)
img = pipe(**kwargs).images[0]
img.save("/content/lm_out.png")
print("[localmind] Saved /content/lm_out.png", flush=True)
""".trimIndent() + "\n"

    internal val PREPARE_MODEL_PYTHON = """
import os, sys, subprocess

model_id = os.environ.get("LM_MODEL", "stabilityai/sdxl-turbo").strip()
family = os.environ.get("LM_FAMILY", "AUTO").strip().upper()
hf_token = os.environ.get("HF_TOKEN", "").strip() or None
if not model_id:
    sys.exit("LM_MODEL is empty")
if model_id.startswith("$REMOTE_MODELS_DIR/") and not os.path.isfile(model_id):
    sys.exit(f"Model file not found on this Colab VM: {model_id}. Tap Upload & Warm Up first.")

lower = model_id.lower()
is_gguf = lower.endswith(".gguf") or family == "FLUX_GGUF"
need_extra = is_gguf or ("flux" in lower or "sd3" in lower)

missing = []
for mod, pkg in [
    ("diffusers", "diffusers"),
    ("transformers", "transformers"),
    ("accelerate", "accelerate"),
    ("safetensors", "safetensors"),
    ("PIL", "Pillow"),
]:
    try:
        __import__(mod)
    except ImportError:
        missing.append(pkg)
if need_extra:
    for mod, pkg in [("sentencepiece", "sentencepiece"), ("google.protobuf", "protobuf")]:
        try:
            __import__(mod)
        except ImportError:
            missing.append(pkg)
if is_gguf:
    try:
        __import__("gguf")
    except ImportError:
        missing.append("gguf")
if missing:
    print(f"[localmind] Installing {', '.join(missing)}...", flush=True)
    subprocess.check_call([sys.executable, "-m", "pip", "install", "-q", *missing])

import torch
from diffusers import AutoPipelineForText2Image

device = "cuda" if torch.cuda.is_available() else "cpu"
if device == "cuda" and need_extra and getattr(torch.cuda, "is_bf16_supported", lambda: False)():
    dtype = torch.bfloat16
elif device == "cuda":
    dtype = torch.float16
else:
    dtype = torch.float32

vram_gb = 0.0
gpu_info = "CPU"
if device == "cuda":
    props = torch.cuda.get_device_properties(0)
    vram_gb = props.total_memory / (1024 ** 3)
    gpu_info = f"{props.name} ({vram_gb:.1f} GB)"

def _prefer_xl(target, tl):
    if family == "SDXL":
        return True
    if family == "SD15":
        return False
    if any(k in tl for k in ("xl", "pony", "illustrious")):
        return True
    if os.path.isfile(target):
        try:
            return os.path.getsize(target) > 4_500_000_000
        except OSError:
            pass
    return False

token_kw = {"token": hf_token} if hf_token else {}
is_single = (
    lower.endswith(".safetensors")
    or lower.endswith(".ckpt")
    or lower.startswith("http://")
    or lower.startswith("https://")
    or os.path.isfile(model_id)
)

print(f"[localmind] Loading & warming up {model_id} [{family}] on {gpu_info}...", flush=True)
if is_gguf:
    from diffusers import FluxPipeline, FluxTransformer2DModel, GGUFQuantizationConfig
    transformer = FluxTransformer2DModel.from_single_file(
        model_id,
        quantization_config=GGUFQuantizationConfig(compute_dtype=dtype),
        torch_dtype=dtype,
    )
    pipe = FluxPipeline.from_pretrained(
        "black-forest-labs/FLUX.1-schnell",
        transformer=transformer,
        torch_dtype=dtype,
        **token_kw,
    )
elif is_single:
    from diffusers import StableDiffusionPipeline, StableDiffusionXLPipeline
    primary = StableDiffusionXLPipeline if _prefer_xl(model_id, lower) else StableDiffusionPipeline
    fallback = StableDiffusionPipeline if primary is StableDiffusionXLPipeline else StableDiffusionXLPipeline
    try:
        pipe = primary.from_single_file(model_id, torch_dtype=dtype, **token_kw)
    except Exception as first_err:
        print(f"[localmind] Single-file primary loader failed ({first_err}), retrying fallback...", flush=True)
        pipe = fallback.from_single_file(model_id, torch_dtype=dtype, **token_kw)
elif device == "cuda" and dtype == torch.float16 and _prefer_xl(model_id, lower):
    try:
        pipe = AutoPipelineForText2Image.from_pretrained(model_id, torch_dtype=dtype, variant="fp16", **token_kw)
    except Exception as err:
        if "variant" in str(err).lower() or "fp16" in str(err).lower() or "safetensors" in str(err).lower():
            print("[localmind] No fp16 variant found, retrying default weights...", flush=True)
            pipe = AutoPipelineForText2Image.from_pretrained(model_id, torch_dtype=dtype, **token_kw)
        else:
            raise
else:
    pipe = AutoPipelineForText2Image.from_pretrained(model_id, torch_dtype=dtype, **token_kw)

if device == "cuda" and need_extra and vram_gb < 22.0 and hasattr(pipe, "enable_model_cpu_offload"):
    pipe.enable_model_cpu_offload()
    if hasattr(pipe, "enable_vae_tiling"):
        pipe.enable_vae_tiling()
else:
    pipe = pipe.to(device)
    if device == "cuda":
        if hasattr(pipe, "enable_attention_slicing"):
            pipe.enable_attention_slicing()
        if hasattr(pipe, "enable_vae_slicing"):
            pipe.enable_vae_slicing()

cache = globals().setdefault("_LM_PIPE_CACHE", {})
cache["model_id"] = model_id
cache["cache_key"] = f"{model_id}|{family}"
cache["pipe"] = pipe

print("${GPU_INFO_MARKER}" + gpu_info, flush=True)
print("${LOADED_MODEL_MARKER}" + model_id, flush=True)
print("${MODEL_READY_MARKER}" + model_id, flush=True)
""".trimIndent() + "\n"

    internal val INSPECT_COLAB_MODELS_PYTHON = """
import os, shutil

gpu_info = "CPU"
try:
    import torch
    if torch.cuda.is_available():
        props = torch.cuda.get_device_properties(0)
        vram_gb = props.total_memory / (1024 ** 3)
        gpu_info = f"{props.name} ({vram_gb:.1f} GB)"
except Exception:
    pass

cache = globals().get("_LM_PIPE_CACHE") or {}
loaded = cache.get("model_id") or "none"

target_disk = "/content" if os.path.exists("/content") else "/"
try:
    usage = shutil.disk_usage(target_disk)
    disk_free = f"{usage.free / (1024 ** 3):.1f} GB free / {usage.total / (1024 ** 3):.1f} GB"
except Exception:
    disk_free = "unknown"

hf_home = os.environ.get("HF_HOME") or os.path.expanduser("~/.cache/huggingface")
hub_dir = os.path.join(hf_home, "hub")

print("${GPU_INFO_MARKER}" + gpu_info, flush=True)
print("${LOADED_MODEL_MARKER}" + str(loaded), flush=True)
print("${DISK_FREE_MARKER}" + disk_free, flush=True)

if os.path.isdir(hub_dir):
    for entry in sorted(os.listdir(hub_dir)):
        if not entry.startswith("models--"):
            continue
        full = os.path.join(hub_dir, entry)
        if not os.path.isdir(full):
            continue
        total_bytes = 0
        for root, _, files in os.walk(full):
            for fname in files:
                fpath = os.path.join(root, fname)
                try:
                    if not os.path.islink(fpath):
                        total_bytes += os.path.getsize(fpath)
                except OSError:
                    pass
        repo_id = entry[len("models--"):].replace("--", "/")
        print("${CACHED_MODEL_MARKER}" + f"{repo_id}|{total_bytes}", flush=True)

local_models_dir = "$REMOTE_MODELS_DIR"
if os.path.isdir(local_models_dir):
    for entry in sorted(os.listdir(local_models_dir)):
        if entry.startswith(".") or entry.endswith(".part") or entry.endswith(".meta"):
            continue
        el = entry.lower()
        if not (el.endswith(".safetensors") or el.endswith(".ckpt") or el.endswith(".gguf")):
            continue
        full = os.path.join(local_models_dir, entry)
        if os.path.isfile(full):
            try:
                sz = os.path.getsize(full)
                print("${CACHED_MODEL_MARKER}" + f"{full}|{sz}", flush=True)
            except OSError:
                pass
""".trimIndent() + "\n"

    internal val CLEAR_COLAB_CACHE_PYTHON = """
import gc, os, shutil

target_model = os.environ.get("LM_CLEAR_MODEL", "").strip()
cache = globals().get("_LM_PIPE_CACHE")
if isinstance(cache, dict):
    if not target_model or cache.get("model_id") == target_model:
        cache.clear()
gc.collect()
try:
    import torch
    if torch.cuda.is_available():
        torch.cuda.empty_cache()
except Exception:
    pass

hf_home = os.environ.get("HF_HOME") or os.path.expanduser("~/.cache/huggingface")
hub_dir = os.path.join(hf_home, "hub")
local_models_dir = "$REMOTE_MODELS_DIR"
freed = 0

def _dir_size(path):
    total = 0
    for root, _, files in os.walk(path):
        for fname in files:
            fpath = os.path.join(root, fname)
            try:
                if not os.path.islink(fpath):
                    total += os.path.getsize(fpath)
            except OSError:
                pass
    return total

if target_model.startswith(local_models_dir + "/"):
    real_root = os.path.realpath(local_models_dir)
    real_target = os.path.realpath(target_model)
    if real_target.startswith(real_root + "/") and os.path.isfile(real_target):
        try:
            freed += os.path.getsize(real_target)
            os.remove(real_target)
        except OSError:
            pass
else:
    if os.path.isdir(hub_dir):
        expected = ("models--" + target_model.replace("/", "--")) if target_model else None
        for entry in list(os.listdir(hub_dir)):
            if not entry.startswith("models--"):
                continue
            if expected and entry != expected:
                continue
            full = os.path.join(hub_dir, entry)
            if os.path.isdir(full):
                freed += _dir_size(full)
                shutil.rmtree(full, ignore_errors=True)
    if not target_model and os.path.isdir(local_models_dir):
        for entry in list(os.listdir(local_models_dir)):
            full = os.path.join(local_models_dir, entry)
            if os.path.isfile(full):
                try:
                    freed += os.path.getsize(full)
                    os.remove(full)
                except OSError:
                    pass

print("${CACHE_CLEARED_MARKER}" + str(freed), flush=True)
""".trimIndent() + "\n"

    internal val UPLOAD_PROBE_PYTHON = """
import json, os, sys

remote_path = os.environ.get("LM_REMOTE_PATH", "").strip()
total_size = int(os.environ.get("LM_TOTAL_SIZE", "0"))
chunk_size = int(os.environ.get("LM_CHUNK_SIZE", "16777216"))
if not remote_path or total_size <= 0:
    sys.exit("Invalid LM_REMOTE_PATH or LM_TOTAL_SIZE")

parent = os.path.dirname(remote_path) or "$REMOTE_MODELS_DIR"
os.makedirs(parent, exist_ok=True)
part_path = remote_path + ".part"
meta_path = remote_path + ".meta"

if os.path.isfile(remote_path) and os.path.getsize(remote_path) == total_size:
    print("${UPLOAD_STATE_MARKER}COMPLETE", flush=True)
    print("${UPLOAD_OFFSET_MARKER}" + str(total_size), flush=True)
    sys.exit(0)

if os.path.isfile(part_path) and os.path.isfile(meta_path):
    try:
        with open(meta_path, "r", encoding="utf-8") as handle:
            meta = json.load(handle)
        part_size = os.path.getsize(part_path)
        if (
            meta.get("total_size") == total_size
            and meta.get("chunk_size") == chunk_size
            and 0 < part_size < total_size
            and part_size % chunk_size == 0
        ):
            print("${UPLOAD_STATE_MARKER}RESUME", flush=True)
            print("${UPLOAD_OFFSET_MARKER}" + str(part_size), flush=True)
            sys.exit(0)
    except Exception:
        pass

for stale in (part_path, meta_path):
    if os.path.exists(stale):
        try:
            os.remove(stale)
        except OSError:
            pass

with open(meta_path, "w", encoding="utf-8") as handle:
    json.dump({"total_size": total_size, "chunk_size": chunk_size}, handle)
with open(part_path, "wb"):
    pass

print("${UPLOAD_STATE_MARKER}START", flush=True)
print("${UPLOAD_OFFSET_MARKER}0", flush=True)
""".trimIndent() + "\n"

    internal val UPLOAD_APPEND_PYTHON = """
import hashlib, os, sys

part_path = os.environ.get("LM_PART", "").strip()
chunk_path = os.environ.get("LM_CHUNK", "").strip()
expected_sha = os.environ.get("LM_SHA256", "").strip().lower()
expected_offset = int(os.environ.get("LM_OFFSET", "0"))

if not part_path or not chunk_path or not expected_sha:
    sys.exit("Missing chunk append parameters")
if not os.path.isfile(chunk_path):
    sys.exit(f"Missing uploaded chunk file: {chunk_path}")

try:
    current_size = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
    if current_size != expected_offset:
        sys.exit(f"Offset mismatch: remote has {current_size}, expected {expected_offset}")

    digest = hashlib.sha256()
    with open(chunk_path, "rb") as src:
        while True:
            buf = src.read(1024 * 1024)
            if not buf:
                break
            digest.update(buf)
    actual_sha = digest.hexdigest().lower()
    if actual_sha != expected_sha:
        sys.exit(f"Chunk SHA-256 mismatch: expected {expected_sha}, got {actual_sha}")

    with open(chunk_path, "rb") as src, open(part_path, "ab") as dst:
        while True:
            buf = src.read(1024 * 1024)
            if not buf:
                break
            dst.write(buf)

    new_size = os.path.getsize(part_path)
    print("${CHUNK_OK_MARKER}" + str(new_size), flush=True)
finally:
    if os.path.exists(chunk_path):
        try:
            os.remove(chunk_path)
        except OSError:
            pass
""".trimIndent() + "\n"

    internal val UPLOAD_FINALIZE_PYTHON = """
import os, sys

remote_path = os.environ.get("LM_REMOTE_PATH", "").strip()
total_size = int(os.environ.get("LM_TOTAL_SIZE", "0"))
if not remote_path or total_size <= 0:
    sys.exit("Invalid finalize parameters")

part_path = remote_path + ".part"
meta_path = remote_path + ".meta"
temp_chunk = "$REMOTE_TEMP_CHUNK_PATH"

if not os.path.isfile(part_path):
    sys.exit(f"Missing partial upload: {part_path}")
actual_size = os.path.getsize(part_path)
if actual_size != total_size:
    sys.exit(f"Size mismatch on finalize: expected {total_size}, got {actual_size}")

os.replace(part_path, remote_path)
for leftover in (meta_path, temp_chunk):
    if os.path.exists(leftover):
        try:
            os.remove(leftover)
        except OSError:
            pass

print("${UPLOAD_DONE_MARKER}" + remote_path, flush=True)
""".trimIndent() + "\n"

    internal val START_LOGIN_PYTHON = """
import json
import os
import sys
from importlib import resources

try:
    from colab_cli import auth as colab_auth
    from google_auth_oauthlib.flow import InstalledAppFlow
except ImportError as exc:
    sys.exit(f"google-colab-cli is not installed properly: {exc}")

DEFAULT_SCOPES = [
    "openid",
    "https://www.googleapis.com/auth/userinfo.profile",
    "https://www.googleapis.com/auth/userinfo.email",
    "https://www.googleapis.com/auth/cloud-platform",
    "https://www.googleapis.com/auth/colaboratory",
    "https://www.googleapis.com/auth/drive.file",
]
DEFAULT_REDIRECT = "https://sdk.cloud.google.com/applicationdefaultauthcode.html"
STATE_PATH = "$OAUTH_STATE_PATH"

config_path = os.path.expanduser("~/.colab-cli-oauth-config.json")
client_config = None
if os.path.exists(config_path):
    with open(config_path, "r", encoding="utf-8") as handle:
        client_config = json.load(handle)
else:
    cfg_res = resources.files("colab_cli").joinpath("oauth_config.json")
    if cfg_res.is_file():
        client_config = json.loads(cfg_res.read_text(encoding="utf-8"))

if not client_config:
    sys.exit("Colab CLI OAuth client config not found.")

scopes = list(getattr(colab_auth, "PUBLIC_SCOPES", DEFAULT_SCOPES))
redirect_uri = getattr(colab_auth, "REMOTE_REDIRECT_URI", DEFAULT_REDIRECT)
flow = InstalledAppFlow.from_client_config(client_config, scopes)
flow.redirect_uri = redirect_uri
auth_url, state = flow.authorization_url(prompt="consent", token_usage="remote")

payload = {"code_verifier": getattr(flow, "code_verifier", None), "state": state}
os.makedirs(os.path.dirname(STATE_PATH), exist_ok=True)
fd = os.open(STATE_PATH, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
try:
    os.chmod(STATE_PATH, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        json.dump(payload, handle)
except Exception:
    try:
        os.unlink(STATE_PATH)
    except OSError:
        pass
    raise

print("${AUTH_URL_MARKER}" + auth_url, flush=True)
""".trimIndent() + "\n"

    internal val FINISH_LOGIN_PYTHON = """
import base64
import json
import os
import subprocess
import sys
from importlib import resources

try:
    from colab_cli import auth as colab_auth
    from google_auth_oauthlib.flow import InstalledAppFlow
except ImportError as exc:
    sys.exit(f"google-colab-cli is not installed properly: {exc}")

DEFAULT_SCOPES = [
    "openid",
    "https://www.googleapis.com/auth/userinfo.profile",
    "https://www.googleapis.com/auth/userinfo.email",
    "https://www.googleapis.com/auth/cloud-platform",
    "https://www.googleapis.com/auth/colaboratory",
    "https://www.googleapis.com/auth/drive.file",
]
DEFAULT_REDIRECT = "https://sdk.cloud.google.com/applicationdefaultauthcode.html"
STATE_PATH = "$OAUTH_STATE_PATH"

code = os.environ.get("LM_COLAB_AUTH_CODE", "").strip()
if not code:
    sys.exit("Authorization code is empty.")

try:
    try:
        with open(STATE_PATH, "r", encoding="utf-8") as handle:
            saved_state = json.load(handle)
    except FileNotFoundError:
        sys.exit("Login session expired. Tap Sign in with Google again.")

    config_path = os.path.expanduser("~/.colab-cli-oauth-config.json")
    client_config = None
    if os.path.exists(config_path):
        with open(config_path, "r", encoding="utf-8") as handle:
            client_config = json.load(handle)
    else:
        cfg_res = resources.files("colab_cli").joinpath("oauth_config.json")
        if cfg_res.is_file():
            client_config = json.loads(cfg_res.read_text(encoding="utf-8"))

    if not client_config:
        sys.exit("Colab CLI OAuth client config not found.")

    scopes = list(getattr(colab_auth, "PUBLIC_SCOPES", DEFAULT_SCOPES))
    redirect_uri = getattr(colab_auth, "REMOTE_REDIRECT_URI", DEFAULT_REDIRECT)
    flow = InstalledAppFlow.from_client_config(
        client_config,
        scopes,
        state=saved_state.get("state"),
    )
    flow.redirect_uri = redirect_uri
    code_verifier = saved_state.get("code_verifier")
    if code_verifier:
        flow.code_verifier = code_verifier

    flow.oauth2session.scope = None
    token = flow.fetch_token(code=code)
    flow.oauth2session.scope = token.get("scope")
    creds = flow.credentials
    creds_json = creds.to_json()

    saved_to_keyring = False
    save_fn = getattr(colab_auth, "_save_token_to_keyring", None)
    if callable(save_fn):
        try:
            save_fn(creds_json)
            saved_to_keyring = True
        except Exception as exc:
            print(f"[localmind] Keyring save warning: {exc}", file=sys.stderr, flush=True)

    if saved_to_keyring:
        remove_legacy = getattr(colab_auth, "_remove_legacy_token", None)
        if callable(remove_legacy):
            try:
                remove_legacy()
            except Exception:
                pass
    else:
        legacy_path = getattr(
            colab_auth,
            "LEGACY_TOKEN_PATH",
            os.path.expanduser("~/.config/colab-cli/token.json"),
        )
        os.makedirs(os.path.dirname(legacy_path), mode=0o700, exist_ok=True)
        fd = os.open(legacy_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        os.chmod(legacy_path, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(creds_json)

    email = None
    id_token = token.get("id_token") if isinstance(token, dict) else None
    if isinstance(id_token, str) and id_token.count(".") >= 2:
        try:
            payload_b64 = id_token.split(".")[1]
            payload_b64 += "=" * (-len(payload_b64) % 4)
            claims = json.loads(base64.urlsafe_b64decode(payload_b64).decode("utf-8"))
            candidate = claims.get("email")
            if isinstance(candidate, str) and "@" in candidate:
                email = candidate.strip()
        except Exception:
            pass

    if not email:
        try:
            proc = subprocess.run(
                ["colab", "whoami"],
                capture_output=True,
                text=True,
                timeout=10,
                check=False,
            )
            if proc.returncode == 0 and proc.stdout:
                for line in proc.stdout.splitlines():
                    if "@" in line:
                        for part in line.replace(":", " ").replace(",", " ").split():
                            if "@" in part and "." in part.split("@")[-1]:
                                email = part.strip("<>()\"'")
                                break
                    if email:
                        break
        except Exception:
            pass

    if email:
        print("${AUTH_EMAIL_MARKER}" + email, flush=True)
    print("${AUTH_OK_MARKER}", flush=True)
finally:
    try:
        os.unlink(STATE_PATH)
    except OSError:
        pass
""".trimIndent() + "\n"
}
