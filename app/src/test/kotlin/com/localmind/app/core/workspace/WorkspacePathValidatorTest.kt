package com.localmind.app.core.workspace

import com.localmind.app.core.tool.ToolCallParser
import com.localmind.app.core.tool.ToolRegistry
import com.localmind.app.core.tool.ToolResultCodec
import com.localmind.app.core.tool.ToolStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePathValidatorTest {

    @Test
    fun normalizesValidRelativePaths() {
        assertEquals("", WorkspacePathValidator.normalizeRelativePath(null))
        assertEquals("", WorkspacePathValidator.normalizeRelativePath(""))
        assertEquals("", WorkspacePathValidator.normalizeRelativePath("."))
        assertEquals("", WorkspacePathValidator.normalizeRelativePath("./"))
        assertEquals("src/Main.kt", WorkspacePathValidator.normalizeRelativePath("src/./Main.kt"))
        assertEquals("a/b/c.txt", WorkspacePathValidator.normalizeRelativePath("a\\b\\c.txt"))
    }

    @Test
    fun rejectsTraversalAndAbsolutePaths() {
        assertNull(WorkspacePathValidator.normalizeRelativePath(".."))
        assertNull(WorkspacePathValidator.normalizeRelativePath("../secret.txt"))
        assertNull(WorkspacePathValidator.normalizeRelativePath("src/../../etc/passwd"))
        assertNull(WorkspacePathValidator.normalizeRelativePath("/etc/passwd"))
        assertNull(WorkspacePathValidator.normalizeRelativePath("C:/Windows/System32"))
        assertNull(WorkspacePathValidator.normalizeRelativePath("bad\u0000name.txt"))
        assertFalse(WorkspacePathValidator.isSafeFilePath(""))
        assertFalse(WorkspacePathValidator.isSafeFilePath("."))
        assertTrue(WorkspacePathValidator.isSafeFilePath("README.md"))
    }

    @Test
    fun computesParentPath() {
        assertEquals("", WorkspacePathValidator.parentPath("README.md"))
        assertEquals("src", WorkspacePathValidator.parentPath("src/Main.kt"))
        assertEquals("src/app", WorkspacePathValidator.parentPath("src/app/Main.kt"))
    }

    @Test
    fun parsesValidWorkspaceFileToolCallsAndRejectsTraversal() {
        val listCall = ToolCallParser.split(
            """<tool_call>{"name":"file_list","arguments":{"path":"","purpose":"root"}}</tool_call>""",
        ).call
        assertNotNull(listCall)
        assertEquals(ToolRegistry.FILE_LIST, listCall!!.name)
        assertEquals("/", listCall.targetSummary())

        val readCall = ToolCallParser.split(
            """<tool_call>{"name":"file_read","arguments":{"path":"src/App.kt"}}</tool_call>""",
        ).call
        assertNotNull(readCall)
        assertEquals("src/App.kt", readCall!!.path)

        val blockedRead = ToolCallParser.split(
            """<tool_call>{"name":"file_read","arguments":{"path":"../secret"}}</tool_call>""",
        )
        assertNull(blockedRead.call)
        assertTrue(blockedRead.malformed)

        val searchCall = ToolCallParser.split(
            """<tool_call>{"name":"file_search","arguments":{"query":"MainActivity"}}</tool_call>""",
        ).call
        assertNotNull(searchCall)
        assertEquals("MainActivity", searchCall!!.query)

        val writeCall = ToolCallParser.split(
            """<tool_call>{"name":"file_write","arguments":{"path":"notes.md","content":"hello"}}</tool_call>""",
        ).call
        assertNotNull(writeCall)
        assertEquals("hello", writeCall!!.content)

        val deleteCall = ToolCallParser.split(
            """<tool_call>{"name":"file_delete","arguments":{"path":"old.txt"}}</tool_call>""",
        ).call
        assertNotNull(deleteCall)
        assertEquals("old.txt", deleteCall!!.path)
    }

    @Test
    fun buildsDynamicToolSystemPrompt() {
        assertEquals("", ToolRegistry.buildSystemPrompt(termuxEnabled = false, workspaceEnabled = false))
        val wsOnly = ToolRegistry.buildSystemPrompt(termuxEnabled = false, workspaceEnabled = true, workspaceName = "demo")
        assertTrue(wsOnly.contains("file_read"))
        assertTrue(wsOnly.contains("file_write"))
        assertTrue(wsOnly.contains("demo"))
        assertFalse(wsOnly.contains("termux_run"))

        val both = ToolRegistry.buildSystemPrompt(termuxEnabled = true, workspaceEnabled = true, workspaceName = "app")
        assertTrue(both.contains("termux_run"))
        assertTrue(both.contains("file_search"))
    }

    @Test
    fun encodesAndDecodesWorkspaceResultsAndAttachments() {
        val call = ToolCallParser.split(
            """<tool_call>{"name":"file_read","arguments":{"path":"a.txt"}}</tool_call>""",
        ).call!!
        val ok = ToolResultCodec.workspaceOk(call, "line 1\nline 2", note = "2 lines", auto = true)
        val roundTrip = ToolResultCodec.decode(ToolResultCodec.encode(ok))
        assertNotNull(roundTrip)
        assertEquals(ToolStatus.OK, roundTrip!!.status)
        assertEquals("a.txt", roundTrip.command)
        assertTrue(roundTrip.auto)

        val attachment = ChatAttachment(name = "Main.kt", content = "fun main() {}", truncated = false)
        assertTrue(attachment.formatForPrompt().contains("Attached file: Main.kt"))
        assertTrue(attachment.formatForPrompt().contains("fun main() {}"))
    }
}
