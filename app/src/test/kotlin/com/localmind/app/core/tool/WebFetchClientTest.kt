package com.localmind.app.core.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFetchClientTest {

    @Test
    fun allowsPublicHttpAndHttpsUrls() {
        assertTrue(WebFetchClient.isAllowedUrlSyntax("https://example.com"))
        assertTrue(WebFetchClient.isAllowedUrlSyntax("http://docs.python.org/3/library/"))
        assertTrue(WebFetchClient.isAllowedUrlSyntax("https://api.github.com/repos/khafidzamrdn/localmind"))
    }

    @Test
    fun rejectsNonHttpSchemesAndLocalOrPrivateTargets() {
        val blocked = listOf(
            "",
            "   ",
            "file:///etc/passwd",
            "ftp://example.com/file.txt",
            "http://localhost:8080",
            "http://app.local/status",
            "http://sub.localhost/api",
            "http://127.0.0.1/admin",
            "http://0.0.0.0/",
            "http://10.0.0.1/",
            "http://172.16.0.5/",
            "http://172.31.255.1/",
            "http://192.168.1.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]/secret",
            "http://[fe80::1]/",
        )
        blocked.forEach { url ->
            assertFalse("Expected URL to be blocked: $url", WebFetchClient.isAllowedUrlSyntax(url))
        }
    }

    @Test
    fun cleanBodyStripsScriptsStylesTagsAndDecodesEntities() {
        val html = """
            <!doctype html>
            <html>
              <head>
                <style>body { color: red; }</style>
                <script>alert('x');</script>
              </head>
              <body>
                <h1>Hello &amp; Welcome</h1>
                <p>Tom &lt;Jerry&gt; &quot;quoted&quot; &#39;ok&#39;</p>
                <!-- secret comment -->
              </body>
            </html>
        """.trimIndent()
        val cleaned = WebFetchClient.cleanBody(html, "text/html; charset=utf-8")
        assertFalse(cleaned.contains("alert"))
        assertFalse(cleaned.contains("color: red"))
        assertFalse(cleaned.contains("secret comment"))
        assertTrue(cleaned.contains("Hello & Welcome"))
        assertTrue(cleaned.contains("Tom <Jerry> \"quoted\" 'ok'"))
    }

    @Test
    fun cleanBodyPassesPlainTextAndJsonThrough() {
        val json = """{"status": "ok", "count": 42}"""
        assertEquals(json, WebFetchClient.cleanBody(json, "application/json"))
    }

    @Test
    fun parserAcceptsValidWebFetchAndRejectsLocalTarget() {
        val valid = """
            Checking docs now.
            <tool_call>
            {"name": "web_fetch", "arguments": {"url": "https://example.com/guide", "purpose": "read guide"}}
            </tool_call>
        """.trimIndent()
        val parsed = ToolCallParser.split(valid)
        assertNotNull(parsed.call)
        assertEquals(ToolRegistry.WEB_FETCH, parsed.call?.name)
        assertEquals("https://example.com/guide", parsed.call?.url)

        val local = """
            <tool_call>
            {"name": "web_fetch", "arguments": {"url": "http://127.0.0.1/admin", "purpose": "probe local"}}
            </tool_call>
        """.trimIndent()
        val rejected = ToolCallParser.split(local)
        assertTrue(rejected.hasBlock)
        assertNull(rejected.call)
    }

    @Test
    fun buildSystemPromptIncludesWebFetchApprovalRuleWhenEnabled() {
        val prompt = ToolRegistry.buildSystemPrompt(
            termuxEnabled = false,
            workspaceEnabled = false,
            webFetchEnabled = true,
        )
        assertTrue(prompt.contains(""""name":"web_fetch""""))
        assertTrue(prompt.contains("Always requires explicit user approval"))
        assertTrue(prompt.contains("Web_fetch always require user approval."))
        assertFalse(prompt.contains("termux_run"))
    }
}
