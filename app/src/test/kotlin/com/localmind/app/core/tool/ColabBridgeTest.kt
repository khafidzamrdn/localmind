package com.localmind.app.core.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColabBridgeTest {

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
        assertEquals(512 to 515 - 3, ColabBridge.parseSize("513x515"))
    }

    @Test
    fun parseImagePathFindsValidMarker() {
        val out = """
            [localmind] Saved /content/lm_out.png
            LOCALMIND_IMAGE=/sdcard/Pictures/LocalMind/lm_12345.png
        """.trimIndent()
        assertEquals("/sdcard/Pictures/LocalMind/lm_12345.png", ColabBridge.parseImagePath(out))
        assertNull(ColabBridge.parseImagePath("LOCALMIND_IMAGE=relative/bad.txt"))
        assertNull(ColabBridge.parseImagePath("no image here"))
    }

    @Test
    fun buildGenerateCommandUsesVerifiedFlagsAndStaysCompact() {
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
        assertTrue(cmd.contains("colab exec -s 'localmind-img' -f ~/localmind-colab/generate.py"))
        assertTrue(cmd.contains("--env LM_MODEL='stabilityai/sdxl-turbo'"))
        assertTrue(cmd.contains("--env LM_WIDTH=768 --env LM_HEIGHT=512 --env LM_STEPS=4"))
        assertTrue(cmd.contains("colab download -s 'localmind-img' /content/lm_out.png '/sdcard/Pictures/LocalMind/lm_123456.png'"))
        assertTrue("Command should stay well under Termux MAX_COMMAND_CHARS", cmd.length < 1_000)
    }

    @Test
    fun setupCommandStaysUnderTermuxLimit() {
        val cmd = ColabBridge.setupCommand()
        assertTrue(cmd.contains("base64 -d > ~/localmind-colab/generate.py"))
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
                imagePath = "/sdcard/Pictures/LocalMind/lm_1.png",
            ),
        )
        val decoded = ToolResultCodec.decode(encoded)
        assertEquals("/sdcard/Pictures/LocalMind/lm_1.png", decoded?.imagePath)
    }

    @Test
    fun systemPromptIncludesImageGenerateApprovalRuleWhenEnabled() {
        val prompt = ToolRegistry.buildSystemPrompt(
            termuxEnabled = false,
            workspaceEnabled = false,
            colabEnabled = true,
            colabGpu = "T4",
            colabModel = "stabilityai/sdxl-turbo",
        )
        assertTrue(prompt.contains(""""name":"image_generate""""))
        assertTrue(prompt.contains("Always requires explicit user approval"))
        assertTrue(prompt.contains("Image_generate always require user approval."))
        assertFalse(prompt.contains("termux_run"))
    }
}
