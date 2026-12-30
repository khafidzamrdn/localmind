package com.localmind.app.core.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallParserTest {

    @Test
    fun `parses a qwen style call and hides the block`() {
        val text = """
            I will inspect the home directory.

            <tool_call>
            {"name": "termux_run", "arguments": {"command": "ls -la ~", "purpose": "list files"}}
            </tool_call>
        """.trimIndent()

        val split = ToolCallParser.split(text)

        assertEquals("I will inspect the home directory.", split.visibleText)
        assertEquals("termux_run", split.call?.name)
        assertEquals("ls -la ~", split.call?.command)
        assertEquals("list files", split.call?.purpose)
        assertFalse(split.malformed)
        assertFalse(split.incomplete)
    }

    @Test
    fun `decodes escaped characters in the command`() {
        val text = """
            <tool_call>
            {"name":"termux_run","arguments":{"command":"printf \"a\nb\"","purpose":"test"}}
            </tool_call>
        """.trimIndent()

        val call = ToolCallParser.split(text).call

        assertEquals("printf \"a\nb\"", call?.command)
    }

    @Test
    fun `keeps prose after the block`() {
        val text = "Before\n<tool_call>\n" +
            "{\"name\":\"termux_run\",\"arguments\":{\"command\":\"pwd\"}}\n" +
            "</tool_call>\nAfter"

        val split = ToolCallParser.split(text)

        assertEquals("Before\n\nAfter", split.visibleText)
        assertEquals("pwd", split.call?.command)
    }

    @Test
    fun `rejects a call without a command`() {
        val split = ToolCallParser.split(
            "<tool_call>\n{\"name\":\"termux_run\",\"arguments\":{}}\n</tool_call>",
        )

        assertNull(split.call)
        assertTrue(split.malformed)
        assertTrue(split.visibleText.isEmpty())
    }

    @Test
    fun `marks an unfinished block as incomplete`() {
        val split = ToolCallParser.split(
            "Checking.\n<tool_call>\n{\"name\":\"termux_run\",\"arguments\":{\"command\":\"ls\"}",
        )

        assertNull(split.call)
        assertTrue(split.incomplete)
        assertEquals("Checking.", split.visibleText)
    }

    @Test
    fun `ignores a tool block inside text when there is no valid call`() {
        val split = ToolCallParser.split("no call here")

        assertNull(split.call)
        assertFalse(split.hasBlock)
        assertEquals("no call here", split.visibleText)
    }

    @Test
    fun `strips every block and uses the last call`() {
        val text = "A<tool_call>{\"name\":\"termux_run\",\"arguments\":{\"command\":\"pwd\"}}</tool_call>" +
            "B<tool_call>{\"name\":\"termux_run\",\"arguments\":{\"command\":\"ls\"}}</tool_call>C"

        val split = ToolCallParser.split(text)

        assertEquals("ABC", split.visibleText)
        assertEquals("ls", split.call?.command)
    }

    @Test
    fun `does not execute an example inside a code fence`() {
        val text = """
            Here is the format:

            ```text
            <tool_call>
            {"name": "termux_run", "arguments": {"command": "rm -rf ~"}}
            </tool_call>
            ```

            I can use it when you ask.
        """.trimIndent()

        val split = ToolCallParser.split(text)

        assertNull(split.call)
        assertFalse(split.hasBlock)
        assertTrue(split.visibleText.contains("rm -rf ~"))
    }

    @Test
    fun `parses spaced ASCII DeepSeek DSML termux_run call`() {
        val text = "Cek dulu ya.\n" +
            "< | DSML | calls> < | DSML | invoke name=\"termux_run\"> " +
            "< | DSML | parameter name=\"command\" string=\"true\">" +
            "command -v colab && colab --version 2>&1 | head -5 || echo \"colab CLI tidak ditemukan di PATH\"" +
            "</ | DSML | parameter> " +
            "< | DSML | parameter name=\"purpose\" string=\"true\">" +
            "Memeriksa apakah colab CLI terpasang dan versinya" +
            "</ | DSML | parameter> </ | DSML | invoke> </ | DSML | calls>"

        val split = ToolCallParser.split(text)

        assertEquals("Cek dulu ya.", split.visibleText)
        assertFalse(split.malformed)
        assertFalse(split.incomplete)
        assertEquals("termux_run", split.call?.name)
        assertEquals(
            "command -v colab && colab --version 2>&1 | head -5 || echo \"colab CLI tidak ditemukan di PATH\"",
            split.call?.command,
        )
        assertEquals(
            "Memeriksa apakah colab CLI terpasang dan versinya",
            split.call?.purpose,
        )
    }

    @Test
    fun `parses full-width DeepSeek DSML image_generate with numeric steps`() {
        val text = """
            Membuat gambar.
            <｜DSML｜calls>
            <｜DSML｜invoke name="image_generate">
            <｜DSML｜parameter name="prompt" string="true">a minimalist desk setup</｜DSML｜parameter>
            <｜DSML｜parameter name="steps" string="false">20</｜DSML｜parameter>
            <｜DSML｜parameter name="size" string="true">1024x1024</｜DSML｜parameter>
            </｜DSML｜invoke>
            </｜DSML｜calls>
        """.trimIndent()

        val split = ToolCallParser.split(text)

        assertEquals("Membuat gambar.", split.visibleText)
        assertFalse(split.malformed)
        assertEquals("image_generate", split.call?.name)
        assertEquals("a minimalist desk setup", split.call?.prompt)
        assertEquals(20, split.call?.steps)
        assertEquals("1024x1024", split.call?.imageSize)
    }

    @Test
    fun `hides incomplete streaming DeepSeek DSML block`() {
        val text = "Sebentar...\n< | DSML | calls> < | DSML | invoke name=\"termux_run\"> " +
            "< | DSML | parameter name=\"command\" string=\"true\">ls"

        val split = ToolCallParser.split(text)

        assertNull(split.call)
        assertTrue(split.incomplete)
        assertTrue(split.malformed)
        assertEquals("Sebentar...", split.visibleText)
    }

    @Test
    fun `does not execute fenced DeepSeek DSML example`() {
        val text = """
            Contoh format DSML:

            ```xml
            < | DSML | calls>
            < | DSML | invoke name="termux_run">
            < | DSML | parameter name="command" string="true">rm -rf ~</ | DSML | parameter>
            </ | DSML | invoke>
            </ | DSML | calls>
            ```
        """.trimIndent()

        val split = ToolCallParser.split(text)

        assertNull(split.call)
        assertFalse(split.hasBlock)
        assertTrue(split.visibleText.contains("rm -rf ~"))
    }

    @Test
    fun `rejects DeepSeek DSML web_fetch to localhost`() {
        val text = "<｜DSML｜calls><｜DSML｜invoke name=\"web_fetch\">" +
            "<｜DSML｜parameter name=\"url\" string=\"true\">http://127.0.0.1/secret</｜DSML｜parameter>" +
            "</｜DSML｜invoke></｜DSML｜calls>"

        val split = ToolCallParser.split(text)

        assertNull(split.call)
        assertTrue(split.malformed)
        assertTrue(split.visibleText.isEmpty())
    }

    @Test
    fun `parses DeepSeek DSML block when closing invoke tag is omitted`() {
        val text = """
            Baik, saya coba lagi.
            < | DSML |  calls>
            < | DSML |  invoke name="termux_run">
            < | DSML |  parameter name="command" string="true">colab new -s localmind --gpu T4 2>&1 | tail -20</ | DSML |  parameter>
            < | DSML |  parameter name="purpose" string="true">Membuat sesi Colab baru bernama localmind dengan GPU T4</ | DSML |  parameter>
            </ | DSML |  calls>
        """.trimIndent()

        val split = ToolCallParser.split(text)

        assertEquals("Baik, saya coba lagi.", split.visibleText)
        assertFalse(split.malformed)
        assertFalse(split.incomplete)
        assertEquals("termux_run", split.call?.name)
        assertEquals("colab new -s localmind --gpu T4 2>&1 | tail -20", split.call?.command)
        assertEquals("Membuat sesi Colab baru bernama localmind dengan GPU T4", split.call?.purpose)
    }

    @Test
    fun `parses multiple DSML invokes without closing tags using the last one`() {
        val text = """
            < | DSML | calls>
            < | DSML | invoke name="termux_run">
            < | DSML | parameter name="command" string="true">pwd</ | DSML | parameter>
            < | DSML | invoke name="termux_run">
            < | DSML | parameter name="command" string="true">colab status</ | DSML | parameter>
            </ | DSML | calls>
        """.trimIndent()

        val split = ToolCallParser.split(text)

        assertFalse(split.malformed)
        assertEquals("termux_run", split.call?.name)
        assertEquals("colab status", split.call?.command)
    }
}
