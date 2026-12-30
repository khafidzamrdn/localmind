package com.localmind.app.feature.chat.components

import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localmind.app.R
import com.localmind.app.core.domain.model.ChatMessage
import com.localmind.app.core.tool.ToolCall
import com.localmind.app.core.tool.ToolRegistry
import com.localmind.app.core.tool.ToolResultCodec
import com.localmind.app.core.tool.ToolStatus
import com.localmind.app.core.ui.components.StatusPill
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.MonoLogStyle
import kotlinx.coroutines.delay

/** How the card inside an assistant bubble should behave right now. */
enum class ToolCardState {
    /** Newest proposal; waiting for the user to approve or dismiss it. */
    Pending,

    /** Approved; the tool is currently running. */
    Running,

    /** No longer actionable (already handled, or an older message). */
    Settled,
}

@Composable
fun ToolCallCard(
    call: ToolCall?,
    rawBlock: String?,
    malformed: Boolean,
    state: ToolCardState,
    onRun: (() -> Unit)?,
    onDecline: (() -> Unit)?,
    policyNote: String? = null,
    blocked: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val extras = LocalMindExtras.current
    val isFileTool = call != null && ToolRegistry.isFileTool(call.name)
    val iconRes = when {
        call?.name == ToolRegistry.IMAGE_GENERATE -> R.drawable.ic_lm_image
        call?.name == ToolRegistry.WEB_FETCH -> R.drawable.ic_lm_globe
        isFileTool -> R.drawable.ic_lm_folder
        else -> R.drawable.ic_lm_terminal
    }
    val headerTitle = when (call?.name) {
        ToolRegistry.FILE_LIST -> "List workspace folder"
        ToolRegistry.FILE_READ -> "Read workspace file"
        ToolRegistry.FILE_SEARCH -> "Search workspace"
        ToolRegistry.FILE_WRITE -> "Write workspace file"
        ToolRegistry.FILE_DELETE -> "Delete workspace file"
        ToolRegistry.WEB_FETCH -> "Fetch web URL"
        ToolRegistry.IMAGE_GENERATE -> "Generate image (Colab)"
        else -> t(UiKey.chatToolCommand)
    }
    val actionLabel = when (call?.name) {
        ToolRegistry.FILE_WRITE -> "Apply write"
        ToolRegistry.FILE_DELETE -> "Delete file"
        ToolRegistry.WEB_FETCH -> "Allow fetch"
        ToolRegistry.IMAGE_GENERATE -> "Generate"
        ToolRegistry.FILE_READ, ToolRegistry.FILE_LIST, ToolRegistry.FILE_SEARCH -> "Allow"
        else -> t(UiKey.chatToolRun)
    }
    Surface(
        color = extras.glassCard,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, extras.glassBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = if (call?.name == ToolRegistry.FILE_DELETE) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = when {
                        blocked -> t(UiKey.chatToolBlocked)
                        malformed -> t(UiKey.chatToolInvalid)
                        state == ToolCardState.Running -> t(UiKey.chatToolRunning)
                        state == ToolCardState.Pending -> t(UiKey.chatToolApproval)
                        else -> t(UiKey.chatToolProposed)
                    },
                    color = when {
                        blocked || malformed -> MaterialTheme.colorScheme.error
                        state == ToolCardState.Running -> MaterialTheme.colorScheme.primary
                        state == ToolCardState.Pending -> extras.warning
                        else -> extras.mutedText
                    },
                )
            }

            if (call == null) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = t(UiKey.chatToolInvalidExplain),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                rawBlock?.takeIf { it.isNotBlank() }?.let { raw ->
                    Spacer(Modifier.size(6.dp))
                    TerminalBlock(text = raw.take(600), tone = extras.mutedText)
                }
            } else {
                call.purpose?.let { purpose ->
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = purpose,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontStyle = FontStyle.Italic,
                    )
                }
                Spacer(Modifier.size(6.dp))
                TerminalBlock(
                    text = call.targetSummary(),
                    tone = MaterialTheme.colorScheme.onSurface,
                )
                if (call.name == ToolRegistry.FILE_WRITE && call.content != null) {
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = "Preview (${call.content!!.lines().size} lines · ${call.content!!.length} chars)",
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                    )
                    Spacer(Modifier.size(4.dp))
                    TerminalBlock(
                        text = call.content!!.take(1_200) +
                            if (call.content!!.length > 1_200) "\n…(truncated preview)" else "",
                        tone = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                when (state) {
                    ToolCardState.Pending -> {
                        policyNote?.takeIf { it.isNotBlank() }?.let { note ->
                            Spacer(Modifier.size(6.dp))
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (blocked) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    extras.mutedText
                                },
                            )
                        }
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (!blocked) {
                                Button(
                                    onClick = { onRun?.invoke() },
                                    enabled = onRun != null,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(actionLabel)
                                }
                            }
                            TextButton(
                                onClick = { onDecline?.invoke() },
                                enabled = onDecline != null,
                            ) { Text(t(UiKey.actionDismiss)) }
                        }
                        Text(
                            text = if (blocked) {
                                t(UiKey.chatToolBlockedNote)
                            } else {
                                t(UiKey.chatToolApprovalNote)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = extras.mutedText,
                        )
                    }

                    ToolCardState.Running -> {
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = when {
                                    call?.name == ToolRegistry.IMAGE_GENERATE -> "Generating on Colab…"
                                    call?.name == ToolRegistry.WEB_FETCH -> "Fetching URL…"
                                    isFileTool -> "Running in workspace…"
                                    else -> "Running in Micro Runtime…"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    ToolCardState.Settled -> Unit
                }
            }
        }
    }
}

@Composable
fun ToolResultBubble(
    message: ChatMessage,
    modifier: Modifier = Modifier,
) {
    val extras = LocalMindExtras.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    val data = remember(message.content) { ToolResultCodec.decode(message.content) }
    val resultIconRes = when {
        data?.tool == ToolRegistry.IMAGE_GENERATE || !data?.imagePath.isNullOrBlank() -> R.drawable.ic_lm_image
        data?.command?.startsWith("http://", ignoreCase = true) == true ||
            data?.command?.startsWith("https://", ignoreCase = true) == true -> R.drawable.ic_lm_globe
        data?.command?.startsWith("file_", ignoreCase = true) == true -> R.drawable.ic_lm_folder
        else -> R.drawable.ic_lm_terminal
    }
    val pillColor = when (data?.status) {
        ToolStatus.OK -> MaterialTheme.colorScheme.secondary
        ToolStatus.DECLINED -> extras.mutedText
        ToolStatus.BLOCKED -> MaterialTheme.colorScheme.error
        ToolStatus.TIMEOUT, ToolStatus.CANCELLED, ToolStatus.ERROR, null -> extras.warning
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, extras.border.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(resultIconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = t(UiKey.chatToolResult),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        text = when (data?.status) {
                            ToolStatus.OK -> "exit ${data.exitCode ?: 0}"
                            ToolStatus.ERROR -> data.exitCode?.let { "exit $it" } ?: t(UiKey.chatToolFailed)
                            ToolStatus.TIMEOUT -> t(UiKey.chatToolTimeout)
                            ToolStatus.DECLINED -> t(UiKey.chatToolDeclined)
                            ToolStatus.BLOCKED -> t(UiKey.chatToolBlocked)
                            ToolStatus.CANCELLED -> t(UiKey.chatToolCancelled)
                            null -> "result"
                        },
                        color = pillColor,
                    )
                }

                if (data == null) {
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = message.content,
                        style = MonoLogStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    return@Column
                }

                Spacer(Modifier.size(6.dp))
                Text(
                    text = data.command,
                    style = MonoLogStyle,
                    color = extras.mutedText,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )

                if (!data.imagePath.isNullOrBlank()) {
                    Spacer(Modifier.size(8.dp))
                    GeneratedImagePreview(imagePath = data.imagePath)
                }

                val stdout = data.stdout.limitForDisplay()
                if (stdout.isNotBlank()) {
                    Spacer(Modifier.size(6.dp))
                    TerminalBlock(text = stdout, tone = MaterialTheme.colorScheme.onSurface)
                }
                val stderr = data.stderr.limitForDisplay()
                if (stderr.isNotBlank()) {
                    Spacer(Modifier.size(6.dp))
                    TerminalBlock(text = stderr, tone = MaterialTheme.colorScheme.error)
                }
                data.note?.takeIf { it.isNotBlank() }?.let { note ->
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                    )
                }
                if (data.auto) {
                    Spacer(Modifier.size(2.dp))
                    Text(
                        text = t(UiKey.chatToolAutoApproved),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (data.status == ToolStatus.DECLINED) {
                    Spacer(Modifier.size(2.dp))
                    Text(
                        text = t(UiKey.chatToolDeclinedExplain),
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                    )
                }
                if (data.status == ToolStatus.BLOCKED) {
                    Spacer(Modifier.size(2.dp))
                    Text(
                        text = t(UiKey.chatToolBlockedExplain),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                val copyText = listOf(data.stdout, data.stderr)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(copyText.ifBlank { data.note.orEmpty() }))
                            copied = true
                        },
                        enabled = copyText.isNotBlank() || !data.note.isNullOrBlank(),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (copied) t(UiKey.chatToolCopied) else t(UiKey.chatToolCopyOutput))
                    }
                }
            }
        }
    }
}

@Composable
private fun GeneratedImagePreview(imagePath: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val extras = LocalMindExtras.current
    var viewerOpen by remember { mutableStateOf(false) }

    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(initialValue = null, imagePath) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            loadSampledBitmap(imagePath, maxDim = 1024)
        }
    }

    if (bitmap == null) {
        TerminalBlock(
            text = "Image saved to $imagePath\nPreview could not be loaded (file missing or unsupported format).",
            tone = extras.mutedText,
        )
        return
    }

    val imageBitmap = remember(bitmap) { bitmap!!.asImageBitmap() }
    Surface(
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, extras.glassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { viewerOpen = true },
    ) {
        androidx.compose.foundation.Image(
            bitmap = imageBitmap,
            contentDescription = "Generated image",
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp),
        )
    }

    if (viewerOpen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { viewerOpen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.94f),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    androidx.compose.foundation.Image(
                        bitmap = imageBitmap,
                        contentDescription = "Generated image preview",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    ) {
                        Button(
                            onClick = {
                                runCatching {
                                    val file = java.io.File(imagePath)
                                    val uri = androidx.core.content.FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file,
                                    )
                                    val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        android.content.Intent.createChooser(shareIntent, "Share generated image"),
                                    )
                                }
                            },
                        ) {
                            Text("Share")
                        }
                        TextButton(onClick = { viewerOpen = false }) {
                            Text("Close", color = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                }
            }
        }
    }
}

private fun loadSampledBitmap(path: String, maxDim: Int): android.graphics.Bitmap? = runCatching {
    val file = java.io.File(path)
    if (!file.exists() || !file.canRead()) return@runCatching null
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
        sample *= 2
    }
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    android.graphics.BitmapFactory.decodeFile(path, opts)
}.getOrNull()

@Composable
private fun TerminalBlock(text: String, tone: androidx.compose.ui.graphics.Color) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = MonoLogStyle,
                color = tone,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            )
        }
    }
}

private fun String.limitForDisplay(): String =
    if (length <= MAX_DISPLAY_CHARS) this else take(MAX_DISPLAY_CHARS)

private const val MAX_DISPLAY_CHARS = 8_000
