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

        val installCpuTok = ColabBridge.buildInstallModelCommand("s2", "CPU", "black-forest-labs/FLUX.1-schnell", "hf_abc'123")
        assertFalse(installCpuTok.contains("--gpu"))
        assertTrue(installCpuTok.contains("--env HF_TOKEN='hf_abc'\"'\"'123'"))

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
        )
        assertTrue(genExtra.contains("--env LM_GUIDANCE=0.0"))
        assertTrue(genExtra.contains("--env LM_SEED=42"))
        assertTrue(genExtra.contains("--env HF_TOKEN='hf_secret'"))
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
}
