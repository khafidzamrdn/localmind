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
        assertTrue(cmd.contains("base64 -d > /root/localmind-colab/generate.py"))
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
}
