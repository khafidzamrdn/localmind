package com.localmind.app.core.tool

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ColabBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun shellQuoteEscapesSingleQuotesSafely() {
        assertEquals("'hello world'", ColabBridge.shellQuote("hello world"))
        assertEquals("'it'\"'\"'s a cat'", ColabBridge.shellQuote("it's a cat"))
    }

    @Test
    fun sanitizeSessionNameStripsInvalidChars() {
        assertEquals("localmind-img", ColabBridge.sanitizeSessionName("  "))
        assertEquals("my_gpu-1", ColabBridge.sanitizeSessionName("my_gpu 1!"))
    }

    @Test
    fun parseSizeClampsAndRoundsToMultipleOf8() {
        assertEquals(512 to 512, ColabBridge.parseSize(null))
        assertEquals(768 to 512, ColabBridge.parseSize("768x512"))
        assertEquals(1024 to 256, ColabBridge.parseSize("2048x100"))
        assertEquals(512 to 512, ColabBridge.parseSize("513x515"))
    }

    @Test
    fun parseImagePathFindsValidMarker() {
        val out = """
            [localmind] Saved /content/lm_out.png
            LOCALMIND_IMAGE=/workspace/images/lm_12345.png
        """.trimIndent()
        assertEquals("/workspace/images/lm_12345.png", ColabBridge.parseImagePath(out))
        assertNull(ColabBridge.parseImagePath("LOCALMIND_IMAGE=relative/bad.txt"))
        assertNull(ColabBridge.parseImagePath("no image here"))
    }

    @Test
    fun mapGuestPathToHostResolvesWorkspaceSafelyAndRejectsTraversal() {
        val ws = tempFolder.newFolder("workspace")
        val mapped = ColabBridge.mapGuestPathToHost("/workspace/images/lm_1.png", ws)
        assertEquals(File(ws.canonicalFile, "images/lm_1.png").absolutePath, mapped)
    }

    @Test(expected = SecurityException::class)
    fun mapGuestPathToHostRejectsTraversal() {
        val ws = tempFolder.newFolder("workspace-safe")
        ColabBridge.mapGuestPathToHost("/workspace/../secret.png", ws)
    }

    @Test
    fun buildGenerateCommandUsesMicroRuntimePathsAndStaysCompact() {
        val cmd = ColabBridge.buildGenerateCommand(
            sessionName = "localmind-img",
            gpu = "T4",
            modelId = "stabilityai/sdxl-turbo",
            prompt = "minimalist developer desk, user's phone",
            negativePrompt = "blurry",
            size = "768x512",
            steps = 4,
            timestampMillis = 123456L,
        )
        assertTrue(cmd.contains("colab new -s 'localmind-img' --gpu T4"))
        assertTrue(cmd.contains("colab exec -s 'localmind-img' -f /root/localmind-colab/generate.py"))
        assertTrue(cmd.contains("--env LM_MODEL='stabilityai/sdxl-turbo'"))
        assertTrue(cmd.contains("--env LM_WIDTH=768 --env LM_HEIGHT=512 --env LM_STEPS=4"))
        assertTrue(cmd.contains("colab download -s 'localmind-img' /content/lm_out.png '/workspace/images/lm_123456.png'"))
        assertTrue("Command should stay compact", cmd.length < 1_000)
    }

    @Test
    fun setupCommandWritesIntoRootColabDir() {
        val cmd = ColabBridge.setupCommand()
        assertTrue(cmd.contains("base64 -d | gunzip > /root/localmind-colab/generate.py"))
        assertTrue(cmd.contains("mkdir -p /root/localmind-colab /workspace/images"))
        assertTrue("Setup command was ${cmd.length} chars", cmd.length <= 4_000)
    }

    @Test
    fun parserValidatesImageGenerateAndCodecRoundTripsImagePath() {
        val raw = """
            <tool_call>
            {"name": "image_generate", "arguments": {"prompt": "dark mountain under stars", "size": "512x512", "steps": 4}}
            </tool_call>
        """.trimIndent()
        val parsed = ToolCallParser.split(raw)
        assertNotNull(parsed.call)
        assertEquals(ToolRegistry.IMAGE_GENERATE, parsed.call?.name)
        assertEquals("dark mountain under stars", parsed.call?.prompt)

        val empty = """
            <tool_call>
            {"name": "image_generate", "arguments": {"prompt": "   "}}
            </tool_call>
        """.trimIndent()
        assertNull(ToolCallParser.split(empty).call)

        val encoded = ToolResultCodec.encode(
            ToolResultContent(
                tool = ToolRegistry.IMAGE_GENERATE,
                status = ToolStatus.OK,
                exitCode = 0,
                command = "dark mountain under stars",
                imagePath = "/data/user/0/com.localmind.app/files/runtime/workspace/images/lm_1.png",
            ),
        )
        val decoded = ToolResultCodec.decode(encoded)
        assertEquals("/data/user/0/com.localmind.app/files/runtime/workspace/images/lm_1.png", decoded?.imagePath)
    }

    @Test
    fun systemPromptIncludesImageGenerateApprovalRuleWhenEnabled() {
        val prompt = ToolRegistry.buildSystemPrompt(
            shellEnabled = false,
            workspaceEnabled = false,
            colabEnabled = true,
            colabGpu = "T4",
            colabModel = "stabilityai/sdxl-turbo",
        )
        assertTrue(prompt.contains(""""name":"image_generate""""))
        assertTrue(prompt.contains("Always requires explicit user approval"))
        assertTrue(prompt.contains("Image_generate always require user approval."))
        assertFalse(prompt.contains("shell_run"))
        assertFalse(prompt.contains("termux_run"))
    }

    @Test
    fun loginCommandsUseBase64AndNeverExposeRawAuthCodeInCommandLogic() {
        val startCmd = ColabBridge.startLoginCommand()
        assertTrue(startCmd.contains("python3 -c"))
        assertTrue(startCmd.contains("base64.b64decode"))

        val finishCmd = ColabBridge.finishLoginCommand("4/0Atest'code")
        assertTrue(finishCmd.startsWith("LM_COLAB_AUTH_CODE='4/0Atest'\"'\"'code' python3 -c"))
        assertTrue(finishCmd.contains("base64.b64decode"))
    }

    @Test
    fun authUrlEmailAndCompletionParsersValidateOutputs() {
        val validUrl = "https://accounts.google.com/o/oauth2/auth?client_id=123&redirect_uri=https://sdk.cloud.google.com/applicationdefaultauthcode.html"
        assertEquals(validUrl, ColabBridge.parseAuthUrl("noise\n${ColabBridge.AUTH_URL_MARKER}$validUrl\n"))
        assertNull(ColabBridge.parseAuthUrl("${ColabBridge.AUTH_URL_MARKER}https://evil.example.com/auth"))
        assertNull(ColabBridge.parseAuthUrl("no url here"))

        assertEquals(
            "dev@example.com",
            ColabBridge.parseEmail("${ColabBridge.AUTH_EMAIL_MARKER}dev@example.com"),
        )
        assertEquals(
            "user@gmail.com",
            ColabBridge.parseEmail("Account: user@gmail.com\nScopes: openid"),
        )
        assertTrue(ColabBridge.isAuthCompleted("ok\n${ColabBridge.AUTH_OK_MARKER}\n"))
        assertFalse(ColabBridge.isAuthCompleted("failed"))
    }

    @Test
    fun directCliCommandsSanitizeSessionAndHandleCpu() {
        assertEquals("colab new -s 'my-gpu' --gpu L4 2>&1", ColabBridge.startVmCommand("my gpu!", "l4"))
        assertEquals("colab new -s 'cpu-box' 2>&1", ColabBridge.startVmCommand("cpu-box", "CPU"))
        assertEquals("colab sessions 2>&1", ColabBridge.sessionsCommand())
        assertEquals("colab usage 2>&1", ColabBridge.usageCommand())
        assertEquals("colab whoami 2>&1", ColabBridge.whoamiCommand())
        assertTrue(ColabBridge.logoutCommand().contains("colab logout"))
        assertTrue(ColabBridge.logoutCommand().contains(ColabBridge.OAUTH_STATE_PATH))
    }

    @Test
    fun systemPromptAdaptsToColabCliSignInState() {
        val signedOut = ToolRegistry.buildSystemPrompt(
            shellEnabled = true,
            workspaceEnabled = false,
            colabCliInstalled = true,
            colabSignedIn = false,
        )
        assertTrue(signedOut.contains("NOT signed in yet"))
        assertTrue(signedOut.contains("Tools -> Google Colab CLI -> Sign in with Google"))

        val signedIn = ToolRegistry.buildSystemPrompt(
            shellEnabled = true,
            workspaceEnabled = false,
            colabCliInstalled = true,
            colabSignedIn = true,
        )
        assertTrue(signedIn.contains("installed and signed in"))
        assertTrue(signedIn.contains("colab sessions"))
        assertTrue(signedIn.contains("Never run interactive commands"))
    }

    @Test
    fun modelCatalogHasUniqueIdsAndSmartDefaults() {
        assertEquals(6, ColabBridge.MODEL_CATALOG.size)
        assertEquals(
            ColabBridge.MODEL_CATALOG.size,
            ColabBridge.MODEL_CATALOG.map { it.id }.toSet().size,
        )
        assertEquals("Animagine XL 3.1", ColabBridge.findCatalogModel("cagliostrolc/animagine-xl-3.1")?.name)
        assertTrue(ColabBridge.findCatalogModel("black-forest-labs/FLUX.1-schnell")?.requiresHfToken == true)
        assertEquals(4, ColabBridge.defaultStepsFor("stabilityai/sdxl-turbo"))
        assertEquals(25, ColabBridge.defaultStepsFor("cagliostrolc/animagine-xl-3.1"))
        assertEquals("1024x1024", ColabBridge.defaultSizeFor("stabilityai/stable-diffusion-xl-base-1.0"))
        assertEquals("512x512", ColabBridge.defaultSizeFor("Lykon/dreamshaper-8"))
        assertEquals(0.0, ColabBridge.defaultGuidanceFor("black-forest-labs/FLUX.1-schnell"), 0.001)
        assertEquals(7.0, ColabBridge.defaultGuidanceFor("cagliostrolc/animagine-xl-3.1"), 0.001)
        assertEquals(7.5, ColabBridge.defaultGuidanceFor("custom/my-sd-model"), 0.001)
    }

    @Test
    fun ensureLocalScriptsWritesAllHelperScriptsAndImagesDirIdempotently() {
        val alpineDir = tempFolder.newFolder("alpine-scripts")
        val workspaceDir = tempFolder.newFolder("workspace-scripts")

        ColabBridge.ensureLocalScripts(alpineDir, workspaceDir)
        val scriptDir = File(alpineDir, "root/localmind-colab")
        assertTrue(File(scriptDir, "generate.py").isFile)
        assertTrue(File(scriptDir, "prepare_model.py").isFile)
        assertTrue(File(scriptDir, "inspect_models.py").isFile)
        assertTrue(File(scriptDir, "clear_cache.py").isFile)
        assertTrue(File(scriptDir, "upload_probe.py").isFile)
        assertTrue(File(scriptDir, "upload_append.py").isFile)
        assertTrue(File(scriptDir, "upload_finalize.py").isFile)
        assertTrue(File(workspaceDir, "images").isDirectory)

        val genModified = File(scriptDir, "generate.py").lastModified()
        ColabBridge.ensureLocalScripts(alpineDir, workspaceDir)
        assertEquals(genModified, File(scriptDir, "generate.py").lastModified())
    }

    @Test
    fun installInspectClearAndOptionalGenerateCommandsWorkProperly() {
        val installNoTok = ColabBridge.buildInstallModelCommand("s1", "L4", "Lykon/dreamshaper-8")
        assertTrue(installNoTok.contains("colab new -s 's1' --gpu L4"))
        assertTrue(installNoTok.contains("--timeout 900 -s 's1' -f /root/localmind-colab/prepare_model.py"))
        assertFalse(installNoTok.contains("HF_TOKEN"))
        assertFalse(installNoTok.contains("LM_FAMILY"))

        val installCpuTok = ColabBridge.buildInstallModelCommand("s2", "CPU", "black-forest-labs/FLUX.1-schnell", "hf_abc'123", familyHint = "AUTO")
        assertFalse(installCpuTok.contains("--gpu"))
        assertTrue(installCpuTok.contains("--env HF_TOKEN='hf_abc'\"'\"'123'"))
        assertFalse(installCpuTok.contains("LM_FAMILY"))

        val installFamily = ColabBridge.buildInstallModelCommand(
            sessionName = "s3",
            gpu = "T4",
            modelId = "/content/localmind_models/flux1-dev-Q4_K_S.gguf",
            familyHint = "FLUX_GGUF",
        )
        assertTrue(installFamily.contains("--env LM_FAMILY='FLUX_GGUF'"))

        val inspect = ColabBridge.buildInspectModelsCommand("s1")
        assertTrue(inspect.contains("-f /root/localmind-colab/inspect_models.py"))

        val clearAll = ColabBridge.buildClearModelCacheCommand("s1")
        assertTrue(clearAll.contains("-f /root/localmind-colab/clear_cache.py"))
        assertFalse(clearAll.contains("LM_CLEAR_MODEL"))

        val clearOne = ColabBridge.buildClearModelCacheCommand("s1", "Lykon/dreamshaper-8")
        assertTrue(clearOne.contains("--env LM_CLEAR_MODEL='Lykon/dreamshaper-8'"))

        val genExtra = ColabBridge.buildGenerateCommand(
            sessionName = "s1",
            gpu = "T4",
            modelId = "black-forest-labs/FLUX.1-schnell",
            prompt = "clean UI",
            negativePrompt = "",
            size = "1024x1024",
            steps = 4,
            timestampMillis = 999L,
            hfToken = "hf_secret",
            guidance = 0.0,
            seed = 42L,
            familyHint = "SDXL",
        )
        assertTrue(genExtra.contains("--env LM_GUIDANCE=0.0"))
        assertTrue(genExtra.contains("--env LM_SEED=42"))
        assertTrue(genExtra.contains("--env HF_TOKEN='hf_secret'"))
        assertTrue(genExtra.contains("--env LM_FAMILY='SDXL'"))

        val genAuto = ColabBridge.buildGenerateCommand(
            sessionName = "s1",
            gpu = "T4",
            modelId = "Lykon/dreamshaper-8",
            prompt = "clean UI",
            negativePrompt = "",
            size = "512x512",
            steps = 4,
            timestampMillis = 1000L,
            familyHint = "AUTO",
        )
        assertFalse(genAuto.contains("LM_FAMILY"))
    }

    @Test
    fun parseRemoteInventoryAndModelReadyExtractStructuredInfo() {
        val out = """
            ${ColabBridge.GPU_INFO_MARKER}Tesla T4 (14.7 GB)
            ${ColabBridge.LOADED_MODEL_MARKER}Lykon/dreamshaper-8
            ${ColabBridge.DISK_FREE_MARKER}62.4 GB free / 107.7 GB
            ${ColabBridge.CACHED_MODEL_MARKER}stabilityai/sdxl-turbo|7400000000
            ${ColabBridge.CACHED_MODEL_MARKER}Lykon/dreamshaper-8|2100000000
            ${ColabBridge.MODEL_READY_MARKER}Lykon/dreamshaper-8
        """.trimIndent()

        assertTrue(ColabBridge.isModelReady(out))
        val inv = ColabBridge.parseRemoteInventory(out)
        assertEquals("Tesla T4 (14.7 GB)", inv.gpuInfo)
        assertEquals("Lykon/dreamshaper-8", inv.loadedModelId)
        assertEquals("62.4 GB free / 107.7 GB", inv.diskFreeSummary)
        assertEquals(2, inv.cachedModels.size)
        assertEquals("stabilityai/sdxl-turbo", inv.cachedModels[0].id)
        assertEquals(7_400_000_000L, inv.cachedModels[0].sizeBytes)
        assertEquals("Lykon/dreamshaper-8", inv.cachedModels[1].id)
    }

    @Test
    fun localModelFileValidationSanitizationAndFamilyDefaultsWork() {
        assertTrue(ColabBridge.isSupportedLocalModelFile("ponyDiffusionV6XL.safetensors"))
        assertTrue(ColabBridge.isSupportedLocalModelFile("MODEL.CKPT"))
        assertTrue(ColabBridge.isSupportedLocalModelFile("flux1-schnell-Q4_K_S.gguf"))
        assertFalse(ColabBridge.isSupportedLocalModelFile("notes.txt"))
        assertFalse(ColabBridge.isSupportedLocalModelFile("weights.bin"))

        assertEquals(
            "my_model_v1.safetensors",
            ColabBridge.sanitizeModelFileName("../../dir/my model v1!.safetensors"),
        )
        assertEquals(
            "flux_q4.gguf",
            ColabBridge.sanitizeModelFileName("C:\\Downloads\\flux q4.GGUF"),
        )
        assertEquals(
            "model.ckpt",
            ColabBridge.sanitizeModelFileName("... .ckpt"),
        )
        assertEquals(
            "${ColabBridge.REMOTE_MODELS_DIR}/animagine_xl.safetensors",
            ColabBridge.remoteModelPathFor("animagine xl.safetensors"),
        )

        assertEquals("FLUX_GGUF", ColabBridge.defaultFamilyHintFor("flux1-dev-Q4.gguf", 6_000_000_000L))
        assertEquals("SDXL", ColabBridge.defaultFamilyHintFor("pony_v6.safetensors", 6_500_000_000L))
        assertEquals("SDXL", ColabBridge.defaultFamilyHintFor("custom_xl.safetensors", 2_000_000_000L))
        assertEquals("AUTO", ColabBridge.defaultFamilyHintFor("dreamshaper_8.safetensors", 2_100_000_000L))
    }

    @Test
    fun uploadCommandsAndResponseParsersWorkSafely() {
        val remotePath = "${ColabBridge.REMOTE_MODELS_DIR}/test_model.safetensors"
        val probe = ColabBridge.buildUploadProbeCommand("s1", "T4", remotePath, 4096L, 1024)
        assertTrue(probe.contains("colab new -s 's1' --gpu T4"))
        assertTrue(probe.contains("-f /root/localmind-colab/upload_probe.py"))
        assertTrue(probe.contains("--env LM_REMOTE_PATH='$remotePath'"))
        assertTrue(probe.contains("--env LM_TOTAL_SIZE=4096"))
        assertTrue(probe.contains("--env LM_CHUNK_SIZE=1024"))

        val probeCpu = ColabBridge.buildUploadProbeCommand("s1", "CPU", remotePath, 4096L)
        assertFalse(probeCpu.contains("--gpu"))

        val chunk = ColabBridge.buildUploadChunkCommand("s1", "$remotePath.part", "ABCDEF01", 1024L)
        assertTrue(chunk.contains("colab upload -s 's1' ${ColabBridge.LOCAL_UPLOAD_CHUNK_PATH} ${ColabBridge.REMOTE_TEMP_CHUNK_PATH}"))
        assertTrue(chunk.contains("-f /root/localmind-colab/upload_append.py"))
        assertTrue(chunk.contains("--env LM_PART='$remotePath.part'"))
        assertTrue(chunk.contains("--env LM_SHA256='abcdef01'"))
        assertTrue(chunk.contains("--env LM_OFFSET=1024"))

        val finalize = ColabBridge.buildUploadFinalizeCommand("s1", remotePath, 4096L)
        assertTrue(finalize.contains("-f /root/localmind-colab/upload_finalize.py"))
        assertTrue(finalize.contains("--env LM_REMOTE_PATH='$remotePath'"))
        assertTrue(finalize.contains("--env LM_TOTAL_SIZE=4096"))

        assertEquals(
            UploadProbeResult("COMPLETE", 4096L),
            ColabBridge.parseUploadProbe("${ColabBridge.UPLOAD_STATE_MARKER}COMPLETE\n${ColabBridge.UPLOAD_OFFSET_MARKER}4096"),
        )
        assertEquals(
            UploadProbeResult("RESUME", 16_777_216L),
            ColabBridge.parseUploadProbe("${ColabBridge.UPLOAD_STATE_MARKER}resume\n${ColabBridge.UPLOAD_OFFSET_MARKER}16777216"),
        )
        assertEquals(
            UploadProbeResult("START", 0L),
            ColabBridge.parseUploadProbe("${ColabBridge.UPLOAD_STATE_MARKER}START\n${ColabBridge.UPLOAD_OFFSET_MARKER}-5"),
        )
        assertNull(ColabBridge.parseUploadProbe("${ColabBridge.UPLOAD_STATE_MARKER}UNKNOWN"))
        assertNull(ColabBridge.parseUploadProbe("no markers"))

        assertTrue(ColabBridge.isChunkAppended("ok\n${ColabBridge.CHUNK_OK_MARKER}16777216\n"))
        assertFalse(ColabBridge.isChunkAppended("error"))
        assertTrue(ColabBridge.isUploadFinalized("done\n${ColabBridge.UPLOAD_DONE_MARKER}$remotePath\n"))
        assertFalse(ColabBridge.isUploadFinalized("error"))
    }

    @Test
    fun chunkSizeIsMobileFriendlyAndAnsiTailLogCleansOutput() {
        assertEquals(4 * 1024 * 1024, ColabBridge.UPLOAD_CHUNK_BYTES)

        val colored = "\u001B[0;31mError\u001B[0m [0;32mline\r\n"
        assertEquals("Error line\n", ColabBridge.stripAnsi(colored))

        val longLog = "warning ".repeat(100) + "[0;31mREAL_ERROR_HERE[0m"
        val tail = ColabBridge.formatTailLog(longLog, maxChars = 60)
        assertTrue(tail.startsWith("…\n"))
        assertTrue(tail.endsWith("REAL_ERROR_HERE"))
        assertFalse(tail.contains("[0;31m"))
    }
}
