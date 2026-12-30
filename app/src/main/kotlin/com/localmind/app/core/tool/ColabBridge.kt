package com.localmind.app.core.tool

import java.io.File
import java.util.Base64

/**
 * Builds safe, single-line Micro Runtime commands for driving `google-colab-cli`
 * (`colab new`, `colab exec`, `colab status`, `colab stop`, `colab download`)
 * to generate text-to-image assets on a remote Colab GPU.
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
    const val IMAGE_MARKER = "LOCALMIND_IMAGE="

    val GPU_OPTIONS = listOf("T4", "L4", "A100", "CPU")
    val MODEL_PRESETS = listOf(
        "SDXL Turbo" to "stabilityai/sdxl-turbo",
        "SD 1.5" to "stable-diffusion-v1-5/stable-diffusion-v1-5",
        "SDXL Base" to "stabilityai/stable-diffusion-xl-base-1.0",
        "FLUX.1-schnell" to "black-forest-labs/FLUX.1-schnell",
    )
    val TIMEOUT_OPTIONS_SECONDS = listOf(120, 240, 360, 600)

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
        return "command -v colab && colab --version; echo '---'; colab status -s $session 2>&1 || true"
    }

    /** Stops the remote Colab VM to prevent burning idle compute units. */
    fun stopCommand(sessionName: String): String {
        val session = shellQuote(sanitizeSessionName(sessionName))
        return "colab stop -s $session"
    }

    /**
     * Installs/refreshes `/root/localmind-colab/generate.py` using base64 decoding
     * so quoting cannot corrupt Python indentation or escapes.
     */
    fun setupCommand(): String {
        val b64 = Base64.getEncoder().encodeToString(REMOTE_PYTHON_SCRIPT.toByteArray(Charsets.UTF_8))
        return "mkdir -p $SCRIPT_DIR $OUTPUT_DIR && echo '$b64' | base64 -d > $SCRIPT_PATH && echo 'LOCALMIND_SETUP=OK'"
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
    ): String {
        val session = sanitizeSessionName(sessionName)
        val safeGpu = gpu.trim().uppercase().takeIf { it in GPU_OPTIONS } ?: "T4"
        val safeModel = modelId.trim().ifBlank { "stabilityai/sdxl-turbo" }
        val (w, h) = parseSize(size)
        val safeSteps = (steps ?: if (safeModel.contains("turbo", true) || safeModel.contains("schnell", true)) 4 else 20)
            .coerceIn(1, 50)
        val localOut = "$OUTPUT_DIR/lm_$timestampMillis.png"

        val gpuFlag = if (safeGpu == "CPU") "" else " --gpu $safeGpu"
        val qSession = shellQuote(session)
        val qModel = shellQuote(safeModel)
        val qPrompt = shellQuote(prompt.trim())
        val qNeg = shellQuote(negativePrompt.orEmpty().trim())
        val qOut = shellQuote(localOut)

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
            append("--env LM_STEPS=$safeSteps && ")
            append("colab download -s $qSession /content/lm_out.png $qOut && ")
            append("echo '${IMAGE_MARKER}'$qOut")
        }
    }

    /**
     * Python script executed inside the remote Google Colab kernel.
     * Caches the loaded Diffusers pipeline in module globals so subsequent images
     * on the same session skip model download & loading.
     */
    val REMOTE_PYTHON_SCRIPT = """
import os, sys, subprocess

def _ensure_pkgs():
    try:
        import diffusers, transformers, accelerate, torch  # noqa
    except ImportError:
        print("[localmind] Installing diffusers/transformers/accelerate...", flush=True)
        subprocess.check_call([sys.executable, "-m", "pip", "install", "-q", "diffusers", "transformers", "accelerate", "safetensors", "Pillow"])

_ensure_pkgs()
import torch
from diffusers import AutoPipelineForText2Image

model_id = os.environ.get("LM_MODEL", "stabilityai/sdxl-turbo")
prompt = os.environ.get("LM_PROMPT", "").strip()
neg = os.environ.get("LM_NEG", "").strip() or None
width = int(os.environ.get("LM_WIDTH", "512"))
height = int(os.environ.get("LM_HEIGHT", "512"))
steps = int(os.environ.get("LM_STEPS", "4"))

if not prompt:
    sys.exit("LM_PROMPT is empty")

device = "cuda" if torch.cuda.is_available() else "cpu"
dtype = torch.float16 if device == "cuda" else torch.float32

cache = globals().setdefault("_LM_PIPE_CACHE", {})
if cache.get("model_id") != model_id:
    print(f"[localmind] Loading {model_id} on {device} ({dtype})...", flush=True)
    pipe = AutoPipelineForText2Image.from_pretrained(model_id, torch_dtype=dtype, variant="fp16" if dtype == torch.float16 else None) if "xl" in model_id.lower() else AutoPipelineForText2Image.from_pretrained(model_id, torch_dtype=dtype)
    pipe = pipe.to(device)
    if device == "cuda" and hasattr(pipe, "enable_attention_slicing"):
        pipe.enable_attention_slicing()
    cache["model_id"] = model_id
    cache["pipe"] = pipe
else:
    pipe = cache["pipe"]
    print(f"[localmind] Reusing cached {model_id} on {device}", flush=True)

kwargs = {"prompt": prompt, "width": width, "height": height, "num_inference_steps": steps}
if "turbo" in model_id.lower() or "schnell" in model_id.lower():
    kwargs["guidance_scale"] = 0.0
elif neg:
    kwargs["negative_prompt"] = neg

print(f"[localmind] Generating {width}x{height}, {steps} steps...", flush=True)
img = pipe(**kwargs).images[0]
img.save("/content/lm_out.png")
print("[localmind] Saved /content/lm_out.png", flush=True)
""".trimIndent() + "\n"
}
