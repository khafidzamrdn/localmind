package com.localmind.app.core.tool

/**
 * Tools LocalMind may offer to the model.
 *
 * Supports opt-in tool groups:
 * - Internal Micro Runtime shell (`shell_run`) when enabled and Alpine + PRoot is ready.
 * - Workspace file tools (`file_list`, `file_read`, `file_search`, `file_write`,
 *   `file_delete`) when the user has granted a project folder via SAF.
 * - Web fetch (`web_fetch`) when enabled (SSRF-guarded, approval required).
 * - Colab text-to-image (`image_generate`) when enabled via `colab` CLI in Micro Runtime.
 *
 * Read-only tools may run automatically in smart mode; writes, deletes, package installs,
 * network commands, and image generation always wait for an explicit tap.
 */
object ToolRegistry {

    const val SHELL_RUN = "shell_run"
    const val FILE_LIST = "file_list"
    const val FILE_READ = "file_read"
    const val FILE_SEARCH = "file_search"
    const val FILE_WRITE = "file_write"
    const val FILE_DELETE = "file_delete"
    const val WEB_FETCH = "web_fetch"
    const val IMAGE_GENERATE = "image_generate"

    val FILE_TOOLS: Set<String> = setOf(
        FILE_LIST,
        FILE_READ,
        FILE_SEARCH,
        FILE_WRITE,
        FILE_DELETE,
    )

    val READ_ONLY_FILE_TOOLS: Set<String> = setOf(
        FILE_LIST,
        FILE_READ,
        FILE_SEARCH,
    )

    fun isFileTool(name: String): Boolean = name in FILE_TOOLS
    fun isReadOnlyFileTool(name: String): Boolean = name in READ_ONLY_FILE_TOOLS

    /** Backwards-compatible shell-only system prompt. */
    val SYSTEM_PROMPT: String get() = buildSystemPrompt(
        shellEnabled = true,
        workspaceEnabled = false,
        workspaceName = null,
        webFetchEnabled = false,
        colabEnabled = false,
    )

    fun buildSystemPrompt(
        shellEnabled: Boolean,
        workspaceEnabled: Boolean,
        workspaceName: String? = null,
        webFetchEnabled: Boolean = false,
        colabEnabled: Boolean = false,
        colabGpu: String = "T4",
        colabModel: String = "stabilityai/sdxl-turbo",
        installedTools: List<String> = emptyList(),
        colabCliInstalled: Boolean = false,
        colabSignedIn: Boolean = false,
    ): String {
        if (!shellEnabled && !workspaceEnabled && !webFetchEnabled && !colabEnabled) return ""
        val schemas = buildList {
            if (shellEnabled) {
                add(
                    """{"type":"function","function":{"name":"shell_run","description":"Run one Linux shell command inside LocalMind Micro Runtime (isolated Alpine Linux ARM64 headless sandbox, cwd /workspace, BusyBox/Bash, apk package manager). Read-only commands may run automatically; writes, installs, and network commands need approval.","parameters":{"type":"object","properties":{"command":{"type":"string","description":"The shell command to run inside /workspace."},"purpose":{"type":"string","description":"One short sentence describing why this command helps."}},"required":["command"]}}}""",
                )
            }
            if (workspaceEnabled) {
                val label = workspaceName?.takeIf { it.isNotBlank() } ?: "workspace"
                add(
                    """{"type":"function","function":{"name":"file_list","description":"List files and folders inside the granted project workspace '$label'.","parameters":{"type":"object","properties":{"path":{"type":"string","description":"Relative folder path (empty string for root)."},"purpose":{"type":"string","description":"Short reason."}}}}}""",
                )
                add(
                    """{"type":"function","function":{"name":"file_read","description":"Read a UTF-8 text file inside the granted project workspace '$label'.","parameters":{"type":"object","properties":{"path":{"type":"string","description":"Relative file path inside the workspace."},"purpose":{"type":"string","description":"Short reason."}},"required":["path"]}}}""",
                )
                add(
                    """{"type":"function","function":{"name":"file_search","description":"Search filenames and text content inside the granted project workspace '$label'.","parameters":{"type":"object","properties":{"query":{"type":"string","description":"Substring to search for."},"purpose":{"type":"string","description":"Short reason."}},"required":["query"]}}}""",
                )
                add(
                    """{"type":"function","function":{"name":"file_write","description":"Create or overwrite a UTF-8 text file inside the granted project workspace '$label'. Always requires user approval.","parameters":{"type":"object","properties":{"path":{"type":"string","description":"Relative file path inside the workspace."},"content":{"type":"string","description":"Full text content to write."},"purpose":{"type":"string","description":"Short reason."}},"required":["path","content"]}}}""",
                )
                add(
                    """{"type":"function","function":{"name":"file_delete","description":"Delete a file inside the granted project workspace '$label'. Always requires user approval.","parameters":{"type":"object","properties":{"path":{"type":"string","description":"Relative file path inside the workspace."},"purpose":{"type":"string","description":"Short reason."}},"required":["path"]}}}""",
                )
            }
            if (webFetchEnabled) {
                add(
                    """{"type":"function","function":{"name":"web_fetch","description":"Fetch a public HTTP/HTTPS web page or documentation URL and return cleaned plain text (max 4000 chars). Always requires explicit user approval.","parameters":{"type":"object","properties":{"url":{"type":"string","description":"Public http:// or https:// URL to read."},"purpose":{"type":"string","description":"One short sentence describing why this URL is needed."}},"required":["url"]}}}""",
                )
            }
            if (colabEnabled) {
                add(
                    """{"type":"function","function":{"name":"image_generate","description":"Generate a PNG image on the user's Google Colab GPU ($colabGpu) using Diffusers model '$colabModel' via LocalMind Micro Runtime colab CLI. Always requires explicit user approval.","parameters":{"type":"object","properties":{"prompt":{"type":"string","description":"Detailed image prompt in English."},"negative_prompt":{"type":"string","description":"Optional things to avoid."},"size":{"type":"string","description":"Optional WxH size like 512x512, 768x768, or 1024x1024."},"steps":{"type":"integer","description":"Optional inference steps (1-50)."},"purpose":{"type":"string","description":"Short reason."}},"required":["prompt"]}}}""",
                )
            }
        }

        val example = when {
            workspaceEnabled -> """{"name": "file_list", "arguments": {"path": "", "purpose": "list files in the project root"}}"""
            shellEnabled -> """{"name": "shell_run", "arguments": {"command": "ls -la /workspace", "purpose": "list files in the runtime workspace"}}"""
            colabEnabled -> """{"name": "image_generate", "arguments": {"prompt": "minimalist dark developer desk at night, soft blue light", "size": "512x512", "purpose": "generate requested image"}}"""
            else -> """{"name": "web_fetch", "arguments": {"url": "https://example.com", "purpose": "read documentation"}}"""
        }

        return buildString {
            appendLine("# Tools")
            appendLine()
            appendLine("You are an on-device agent. The user gives you a goal; you can call one tool per reply and observe its result before choosing the next step.")
            if (workspaceEnabled) {
                appendLine("A project workspace folder (${workspaceName ?: "workspace"}) is granted. Use relative paths only; never use '..' or absolute paths.")
            }
            if (shellEnabled) {
                val toolsSuffix = if (installedTools.isNotEmpty()) {
                    ", installed tools: ${installedTools.joinToString(", ")}"
                } else {
                    ""
                }
                appendLine("LocalMind Micro Runtime is available (Alpine Linux ARM64, cwd /workspace, apk available$toolsSuffix).")
                if (colabCliInstalled) {
                    if (colabSignedIn) {
                        appendLine(
                            "Google Colab CLI (`colab`) is installed and signed in. " +
                                "Safe read-only commands: `colab sessions`, `colab status -s NAME`, `colab usage`, `colab whoami`, `colab ls -s NAME`. " +
                                "Non-interactive commands (require approval): `colab new -s NAME --gpu T4`, `colab exec -s NAME -f FILE`, `colab run --gpu T4 FILE`, `colab upload`, `colab download`, `colab stop -s NAME`. " +
                                "Never run interactive commands (`colab repl` without piped stdin, `colab console`, `colab auth`, `colab drivemount`).",
                        )
                    } else {
                        appendLine(
                            "Google Colab CLI (`colab`) is installed but NOT signed in yet. " +
                                "Do NOT attempt interactive OAuth login via shell_run. Direct the user to Tools -> Google Colab CLI -> Sign in with Google.",
                        )
                    }
                }
            }
            if (webFetchEnabled) {
                appendLine("web_fetch is available for reading public HTTP/HTTPS pages after user approval.")
            }
            if (colabEnabled) {
                appendLine("image_generate is available via Google Colab CLI ($colabGpu · $colabModel) inside Micro Runtime and always requires user approval.")
            }
            appendLine("You are provided with function signatures within <tools></tools> XML tags:")
            appendLine("<tools>")
            schemas.forEach { appendLine(it) }
            appendLine("</tools>")
            appendLine()
            appendLine("For each function call, return a json object with function name and arguments within <tool_call></tool_call> XML tags:")
            appendLine("<tool_call>")
            appendLine(example)
            appendLine("</tool_call>")
            appendLine()
            appendLine("Rules:")
            val readOnlyDesc = buildList {
                if (workspaceEnabled) add("file_list, file_read, file_search")
                if (shellEnabled) add("read-only shell_run commands")
            }
            if (readOnlyDesc.isNotEmpty()) {
                appendLine("- Read-only tools (${readOnlyDesc.joinToString(", and ")}) may run automatically.")
            }
            val writeDesc = buildList {
                if (workspaceEnabled) add("file_write, file_delete")
                if (webFetchEnabled) add("web_fetch")
                if (colabEnabled) add("image_generate")
                if (shellEnabled) add("commands that modify files, install packages, or access the network")
            }
            if (writeDesc.isNotEmpty()) {
                appendLine("- ${writeDesc.joinToString(", and ").replaceFirstChar { it.uppercase() }} always require user approval.")
            }
            if (shellEnabled) {
                appendLine("- Blocked commands never run. If a call is blocked or declined, accept it and adapt.")
            }
            appendLine("- Never repeat a failing call. After two consecutive failures, stop and explain what you need.")
            appendLine("- At most 6 tool steps per user request. Summarize the result when done.")
            appendLine("- Never claim a tool ran or invent output. Wait for the tool result.")
            appendLine("- If no tool is needed, answer normally in Markdown with no tool block.")
            appendLine("- Return at most one tool call per reply, at the end, with nothing after </tool_call>.")
        }
    }

    /** Short description used by the tools and settings screens. */
    const val SHELL_RUN_SUMMARY =
        "Let the model plan and run Linux commands inside LocalMind Micro Runtime (Alpine ARM64, /workspace). " +
            "Read-only steps can run automatically; writes, package installs, and network commands wait for approval."
}
