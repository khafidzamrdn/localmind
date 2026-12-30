package com.localmind.app.core.tool

import com.localmind.app.core.workspace.WorkspacePathValidator

/** One validated tool invocation proposed by the model. */
data class ToolCall(
    val name: String,
    val arguments: Map<String, Any?>,
) {
    val command: String? get() = arguments["command"] as? String
    val path: String? get() = arguments["path"] as? String
    val content: String? get() = arguments["content"] as? String
    val query: String? get() = arguments["query"] as? String
    val url: String? get() = arguments["url"] as? String
    val prompt: String? get() = arguments["prompt"] as? String
    val negativePrompt: String? get() = arguments["negative_prompt"] as? String
    val imageSize: String? get() = arguments["size"] as? String
    val steps: Int? get() = (arguments["steps"] as? Number)?.toInt()
    val purpose: String? get() = (arguments["purpose"] as? String)?.trim()?.takeIf { it.isNotEmpty() }

    /** Short display label describing the target (command, path, query, URL, or prompt). */
    fun targetSummary(): String = when (name) {
        ToolRegistry.SHELL_RUN -> command.orEmpty()
        ToolRegistry.FILE_SEARCH -> query.orEmpty()
        ToolRegistry.FILE_LIST -> path?.takeIf { it.isNotBlank() } ?: "/"
        ToolRegistry.WEB_FETCH -> url.orEmpty()
        ToolRegistry.IMAGE_GENERATE -> prompt.orEmpty()
        else -> path.orEmpty()
    }
}

/**
 * Splits an assistant reply into the part to show and, when present, the
 * `<tool_call>…</tool_call>` block the model emitted.
 *
 * [malformed] is true when a block exists but does not contain a usable call
 * (for example, truncated output). Malformed blocks are still hidden from the
 * Markdown answer so raw protocol tags never leak into the chat.
 */
data class ToolCallSplit(
    val visibleText: String,
    val call: ToolCall?,
    val rawBlock: String?,
    val malformed: Boolean = false,
    val incomplete: Boolean = false,
) {
    val hasBlock: Boolean get() = rawBlock != null || incomplete
}

object ToolCallParser {

    const val OPEN_TAG = "<tool_call>"
    const val CLOSE_TAG = "</tool_call>"

    /** Maximum accepted command length before the user is asked to run it. */
    const val MAX_COMMAND_LENGTH = 4_000

    /** Maximum content length accepted in a single file_write call. */
    const val MAX_WRITE_CHARS = 64_000

    private enum class BlockKind {
        JSON_TOOL_CALL,
        DSML,
    }

    private val DSML_OPEN_REGEX = Regex(
        """<\s*[|｜]\s*DSML\s*[|｜]\s*(?:function_calls|calls)\s*>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val DSML_CLOSE_REGEX = Regex(
        """<\s*/\s*[|｜]\s*DSML\s*[|｜]\s*(?:function_calls|calls)\s*>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val DSML_INVOKE_REGEX = Regex(
        """<\s*[|｜]\s*DSML\s*[|｜]\s*invoke\b([^>]*)>(.*?)<\s*/\s*[|｜]\s*DSML\s*[|｜]\s*invoke\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val DSML_INVOKE_OPEN_REGEX = Regex(
        """<\s*[|｜]\s*DSML\s*[|｜]\s*invoke\b([^>]*)>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val DSML_PARAM_REGEX = Regex(
        """<\s*[|｜]\s*DSML\s*[|｜]\s*parameter\b([^>]*)>(.*?)<\s*/\s*[|｜]\s*DSML\s*[|｜]\s*parameter\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val XML_NAME_ATTR_REGEX = Regex(
        """\bname\s*=\s*["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val XML_STRING_ATTR_REGEX = Regex(
        """\bstring\s*=\s*["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val INT_LITERAL_REGEX = Regex("""^-?\d+$""")
    private val DECIMAL_LITERAL_REGEX = Regex("""^-?\d+\.\d+$""")

    fun split(text: String): ToolCallSplit {
        data class Block(val start: Int, val end: Int, val fenced: Boolean, val kind: BlockKind)

        val blocks = mutableListOf<Block>()
        val incompleteStarts = mutableListOf<Int>()

        // 1. Standard <tool_call>{JSON}</tool_call> blocks.
        var searchFrom = 0
        while (true) {
            val open = text.indexOf(OPEN_TAG, searchFrom, ignoreCase = true)
            if (open < 0) break
            val fenced = isInsideCodeFence(text, open)
            val close = text.indexOf(CLOSE_TAG, open + OPEN_TAG.length, ignoreCase = true)
            if (close < 0) {
                // Streaming or truncated output: hide the unfinished protocol block.
                if (!fenced) incompleteStarts += open
                break
            }
            blocks += Block(open, close + CLOSE_TAG.length, fenced, BlockKind.JSON_TOOL_CALL)
            searchFrom = close + CLOSE_TAG.length
        }

        // 2. DeepSeek DSML blocks: < | DSML | calls>…</ | DSML | calls> and full-width <｜DSML｜calls>…</｜DSML｜calls>.
        var dsmlFrom = 0
        while (dsmlFrom < text.length) {
            val openMatch = DSML_OPEN_REGEX.find(text, dsmlFrom) ?: break
            val open = openMatch.range.first
            val fenced = isInsideCodeFence(text, open)
            val closeMatch = DSML_CLOSE_REGEX.find(text, openMatch.range.last + 1)
            if (closeMatch == null) {
                if (!fenced) incompleteStarts += open
                break
            }
            blocks += Block(open, closeMatch.range.last + 1, fenced, BlockKind.DSML)
            dsmlFrom = closeMatch.range.last + 1
        }

        val sortedBlocks = blocks.sortedBy { it.start }
        // Fenced examples are documentation, not calls: keep them visible and
        // never offer them for execution.
        val protocolBlocks = sortedBlocks.filterNot { it.fenced }
        val incompleteAt = incompleteStarts.minOrNull() ?: -1

        val removals = buildList {
            protocolBlocks.forEach { add(it.start to it.end) }
            if (incompleteAt >= 0) add(incompleteAt to text.length)
        }.sortedBy { it.first }

        val visible = buildString {
            var cursor = 0
            removals.forEach { (start, end) ->
                if (start >= cursor) {
                    append(text, cursor, start)
                    cursor = end
                }
            }
            if (cursor < text.length) append(text, cursor, text.length)
        }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

        // If an unfinished block appears after the last completed block, treat it as incomplete.
        val lastBlock = protocolBlocks.lastOrNull()
        if (lastBlock == null || (incompleteAt >= 0 && incompleteAt > lastBlock.start)) {
            return ToolCallSplit(
                visibleText = visible,
                call = null,
                rawBlock = if (incompleteAt >= 0) text.substring(incompleteAt) else null,
                malformed = incompleteAt >= 0,
                incomplete = incompleteAt >= 0,
            )
        }

        val raw = text.substring(lastBlock.start, lastBlock.end)
        val call = when (lastBlock.kind) {
            BlockKind.JSON_TOOL_CALL -> parseJsonBlock(raw)
            BlockKind.DSML -> parseDsmlBlock(raw)
        }

        return ToolCallSplit(
            visibleText = visible,
            call = call,
            rawBlock = raw,
            malformed = call == null,
        )
    }

    /** True when [position] sits between an odd number of triple-backtick fences. */
    private fun isInsideCodeFence(text: String, position: Int): Boolean {
        var fences = 0
        var index = 0
        while (true) {
            val tick = text.indexOf("```", index)
            if (tick < 0 || tick >= position) break
            fences++
            index = tick + 3
        }
        return fences % 2 == 1
    }

    private fun parseJsonBlock(block: String): ToolCall? {
        // Read between the tags without assuming the exact tag casing.
        val innerStart = block.indexOf('>').let { if (it >= 0) it + 1 else 0 }
        val innerEnd = block.lastIndexOf('<').let { if (it >= innerStart) it else block.length }
        val inner = block.substring(innerStart, innerEnd).trim()

        val json = extractJsonObject(inner) ?: return null
        val obj = MiniJson.parseObject(json) ?: return null
        val callObj = if (obj["name"] == null && obj["function"] is Map<*, *>) {
            @Suppress("UNCHECKED_CAST")
            (obj["function"] as Map<*, *>).entries.associate { (k, v) -> k.toString() to v }
        } else {
            obj
        }

        val rawArgs = callObj["arguments"]
        val map: Map<String, Any?> = when (rawArgs) {
            is Map<*, *> -> rawArgs.entries.associate { (key, value) -> key.toString() to value }
            is String -> MiniJson.parseObject(rawArgs) ?: return null
            null -> callObj.filterKeys { it != "name" && it != "type" }
            else -> return null
        }

        val name = (callObj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: inferToolNameFromParameters(map)
            ?: return null

        return validateAndBuild(name, map)
    }

    private fun parseDsmlBlock(block: String): ToolCall? {
        val openMatch = DSML_OPEN_REGEX.find(block) ?: return null
        val closeMatch = DSML_CLOSE_REGEX.findAll(block).lastOrNull() ?: return null
        if (closeMatch.range.first <= openMatch.range.last) return null
        val inner = block.substring(openMatch.range.last + 1, closeMatch.range.first)

        val openInvoke = DSML_INVOKE_OPEN_REGEX.findAll(inner).lastOrNull()
        val closedInvoke = DSML_INVOKE_REGEX.findAll(inner).lastOrNull()
        val invokeAttrs: String
        val invokeBody: String
        if (openInvoke == null) {
            // Some DeepSeek deployments omit the opening < | DSML | invoke name="..."> tag
            // and emit < | DSML | parameter ...> directly inside < | DSML | calls>.
            invokeAttrs = ""
            invokeBody = inner
        } else if (closedInvoke != null && closedInvoke.range.first >= openInvoke.range.first) {
            invokeAttrs = closedInvoke.groupValues[1]
            invokeBody = closedInvoke.groupValues[2]
        } else {
            // Some DeepSeek deployments omit </ | DSML | invoke> and go straight to </ | DSML | calls>.
            invokeAttrs = openInvoke.groupValues[1]
            invokeBody = inner.substring(openInvoke.range.last + 1)
        }

        val map = linkedMapOf<String, Any?>()
        DSML_PARAM_REGEX.findAll(invokeBody).forEach { paramMatch ->
            val attrs = paramMatch.groupValues[1]
            val rawValue = paramMatch.groupValues[2]
            val paramName = XML_NAME_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim()
                ?.takeIf { it.isNotEmpty() } ?: return@forEach
            val stringAttr = XML_STRING_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim()
            map[paramName] = decodeDsmlValue(paramName, rawValue, stringAttr)
        }

        val name = XML_NAME_ATTR_REGEX.find(invokeAttrs)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: inferToolNameFromParameters(map)
            ?: return null

        return validateAndBuild(name, map)
    }

    /**
     * Recovers a tool name only when the parameter set unambiguously identifies
     * one tool. Never guesses between file_list, file_read, and file_delete when
     * only `path` is present.
     */
    private fun inferToolNameFromParameters(map: Map<String, Any?>): String? = when {
        (map["command"] as? String)?.isNotBlank() == true -> ToolRegistry.SHELL_RUN
        (map["url"] as? String)?.isNotBlank() == true -> ToolRegistry.WEB_FETCH
        (map["query"] as? String)?.isNotBlank() == true -> ToolRegistry.FILE_SEARCH
        (map["prompt"] as? String)?.isNotBlank() == true -> ToolRegistry.IMAGE_GENERATE
        (map["path"] as? String)?.isNotBlank() == true && map["content"] is String -> ToolRegistry.FILE_WRITE
        else -> null
    }

    private fun decodeDsmlValue(name: String, rawValue: String, stringAttr: String?): Any? {
        val forceTyped = stringAttr.equals("false", ignoreCase = true)
        val coerceNumeric = forceTyped || (stringAttr == null && name == "steps")
        if (!coerceNumeric) return rawValue

        val trimmed = rawValue.trim()
        return when {
            forceTyped && trimmed.equals("true", ignoreCase = true) -> true
            forceTyped && trimmed.equals("false", ignoreCase = true) -> false
            forceTyped && trimmed.equals("null", ignoreCase = true) -> null
            INT_LITERAL_REGEX.matches(trimmed) -> trimmed.toLongOrNull() ?: rawValue
            DECIMAL_LITERAL_REGEX.matches(trimmed) -> trimmed.toDoubleOrNull() ?: rawValue
            else -> rawValue
        }
    }

    private fun validateAndBuild(rawName: String, map: Map<String, Any?>): ToolCall? {
        val name = if (rawName == "termux_run") ToolRegistry.SHELL_RUN else rawName
        when (name) {
            ToolRegistry.SHELL_RUN -> {
                val command = (map["command"] as? String)?.trim()
                if (command.isNullOrEmpty()) return null
                if (command.length > MAX_COMMAND_LENGTH) return null
            }
            ToolRegistry.FILE_LIST -> {
                val path = map["path"] as? String
                if (!WorkspacePathValidator.isSafeRelativePath(path)) return null
            }
            ToolRegistry.FILE_READ, ToolRegistry.FILE_DELETE -> {
                val path = map["path"] as? String
                if (!WorkspacePathValidator.isSafeFilePath(path)) return null
            }
            ToolRegistry.FILE_SEARCH -> {
                val query = (map["query"] as? String)?.trim()
                if (query.isNullOrEmpty()) return null
            }
            ToolRegistry.FILE_WRITE -> {
                val path = map["path"] as? String
                val content = map["content"] as? String
                if (!WorkspacePathValidator.isSafeFilePath(path) || content == null) return null
                if (content.length > MAX_WRITE_CHARS) return null
            }
            ToolRegistry.WEB_FETCH -> {
                val url = map["url"] as? String
                if (!WebFetchClient.isAllowedUrlSyntax(url)) return null
            }
            ToolRegistry.IMAGE_GENERATE -> {
                val prompt = (map["prompt"] as? String)?.trim()
                if (prompt.isNullOrEmpty() || prompt.length > 1_000) return null
            }
        }

        return ToolCall(name = name, arguments = map)
    }

    /** Finds the outermost JSON object even if the model added stray prose. */
    private fun extractJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, index + 1)
                    }
                }
            }
        }
        return null
    }

    /** Removes every tool block so copied text contains only the answer. */
    fun strip(text: String): String = split(text).visibleText
}
