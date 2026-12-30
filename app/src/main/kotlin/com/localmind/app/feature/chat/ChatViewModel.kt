package com.localmind.app.feature.chat

import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.model.ChatMessage
import com.localmind.app.core.domain.model.Conversation
import com.localmind.app.core.domain.model.InferenceSource
import com.localmind.app.core.domain.model.LocalModel
import com.localmind.app.core.domain.model.MessageRole
import com.localmind.app.core.domain.model.MessageStatus
import com.localmind.app.core.inference.InferenceEngine
import com.localmind.app.core.inference.InferenceConfig
import com.localmind.app.core.inference.InferenceEvent
import com.localmind.app.core.inference.InferenceRequest
import com.localmind.app.core.inference.LocalInferenceController
import com.localmind.app.core.inference.ModelRuntimeState
import com.localmind.app.core.inference.remote.RemoteProviderClient
import com.localmind.app.core.domain.repository.ConversationRepository
import com.localmind.app.core.domain.repository.ModelRepository
import com.localmind.app.core.domain.repository.ProviderRepository
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.runtime.RuntimeExecResult
import com.localmind.app.core.tool.CommandPolicy
import com.localmind.app.core.tool.ToolCallParser
import com.localmind.app.core.tool.ToolRegistry
import com.localmind.app.core.tool.ToolResultCodec
import com.localmind.app.core.tool.ToolStatus
import com.localmind.app.core.util.deriveConversationTitle
import com.localmind.app.core.workspace.ChatAttachment
import com.localmind.app.core.workspace.WorkspaceFileManager
import com.localmind.app.core.workspace.WorkspaceGrant
import com.localmind.app.core.workspace.WorkspaceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Observable agent/engine status shown in the chat header. */
enum class ChatStatus {
    Idle,
    LoadingModel,
    Thinking,
    Generating,
    RunningTool,
    Error,
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val conversationRepository: ConversationRepository,
    private val modelRepository: ModelRepository,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceFileManager: WorkspaceFileManager,
    private val engine: InferenceEngine,
    private val remoteClient: RemoteProviderClient,
    private val controller: LocalInferenceController,
    private val microRuntimeManager: MicroRuntimeManager,
    private val liveActivityHub: com.localmind.app.core.ui.components.LiveActivityHub? = null,
) : ViewModel() {

    private val currentConversationId = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private val _draft = MutableStateFlow("")
    private val _attachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    private val _streamingText = MutableStateFlow<String?>(null)
    private val _isGenerating = MutableStateFlow(false)
    private val _toolRunning = MutableStateFlow(false)
    private val _status = MutableStateFlow(ChatStatus.Idle)
    private val _error = MutableStateFlow<String?>(null)
    private val _agentStep = MutableStateFlow(0)

    val draft: StateFlow<String> = _draft.asStateFlow()
    val attachments: StateFlow<List<ChatAttachment>> = _attachments.asStateFlow()
    val workspaceGrant: StateFlow<WorkspaceGrant?> = workspaceRepository.grant
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val streamingText: StateFlow<String?> = _streamingText.asStateFlow()
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()
    val toolRunning: StateFlow<Boolean> = _toolRunning.asStateFlow()
    val status: StateFlow<ChatStatus> = _status.asStateFlow()
    val error: StateFlow<String?> = _error.asStateFlow()
    val agentStep: StateFlow<Int> = _agentStep.asStateFlow()
    val agentMaxSteps: Int = MAX_AGENT_STEPS

    val activeConversationId: StateFlow<String?> = currentConversationId.asStateFlow()

    val conversations: StateFlow<List<Conversation>> = searchQuery
        .flatMapLatest { query -> conversationRepository.observeConversations(query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeConversation: StateFlow<Conversation?> = currentConversationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else conversationRepository.observeConversation(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val messages: StateFlow<List<ChatMessage>> = currentConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else conversationRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val models: StateFlow<List<LocalModel>> = modelRepository.observeModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val providers: StateFlow<List<ApiProvider>> = providerRepository.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val search: StateFlow<String> = searchQuery.asStateFlow()

    val engineDisplayName: String = engine.displayName
    val isDemoEngine: Boolean = engine.isDemo
    val runtimeState: StateFlow<ModelRuntimeState> = controller.state

    private var generationJob: Job? = null
    private var streamingBuffer = StringBuilder()
    private var completedNormally = false

    // Agent-loop budget for the current user turn.
    private var agentSteps = 0
    private var consecutiveFailures = 0
    private val executedCommands = mutableSetOf<String>()
    private var agentTurnRunning = false

    init {
        if (liveActivityHub != null) {
            viewModelScope.launch {
                kotlinx.coroutines.flow.combine(
                    _status,
                    settings,
                    models,
                    providers,
                    _agentStep,
                ) { st, cfg, modelList, providerList, step ->
                    val isRemote = cfg.inferenceSource == InferenceSource.REMOTE
                    val modelName = if (isRemote) {
                        cfg.activeRemoteModelId
                            ?: providerList.firstOrNull { it.id == cfg.activeProviderId }?.name
                            ?: "API provider"
                    } else {
                        modelList.firstOrNull { it.id == cfg.activeModelId }?.displayName
                            ?: engine.displayName
                    }
                    val stepSuffix = if (step > 0) " · step $step/$MAX_AGENT_STEPS" else ""
                    when (st) {
                        ChatStatus.Generating -> com.localmind.app.core.ui.components.LiveActivityState(
                            title = modelName,
                            badge = "streaming$stepSuffix",
                            detail = if (isRemote) "Streaming response from remote API" else "Generating locally on CPU",
                            targetRoute = "chat",
                            actionLabel = "Stop",
                            isSpinner = true,
                            onStop = ::stopGeneration,
                        )
                        ChatStatus.Thinking -> com.localmind.app.core.ui.components.LiveActivityState(
                            title = modelName,
                            badge = "thinking$stepSuffix",
                            detail = "Reasoning before answering in Chat",
                            targetRoute = "chat",
                            actionLabel = "Stop",
                            isSpinner = true,
                            onStop = ::stopGeneration,
                        )
                        ChatStatus.LoadingModel -> com.localmind.app.core.ui.components.LiveActivityState(
                            title = modelName,
                            badge = "loading model",
                            detail = "Preparing weights for local inference",
                            targetRoute = "models",
                            actionLabel = "Cancel",
                            isSpinner = true,
                            onStop = ::stopGeneration,
                        )
                        ChatStatus.RunningTool -> com.localmind.app.core.ui.components.LiveActivityState(
                            title = "Agent tool",
                            badge = "running$stepSuffix",
                            detail = "Executing tool call in background",
                            targetRoute = "activity",
                            actionLabel = "Stop",
                            isWarning = true,
                            isSpinner = true,
                            onStop = ::stopGeneration,
                        )
                        ChatStatus.Idle, ChatStatus.Error -> null
                    }
                }.collect { activity ->
                    liveActivityHub.update(activity)
                }
            }
        }
    }

    private fun resetAgentTurn() {
        agentSteps = 0
        consecutiveFailures = 0
        executedCommands.clear()
        _agentStep.value = 0
    }

    private fun busy(): Boolean = _isGenerating.value || _toolRunning.value || agentTurnRunning

    fun onDraftChange(value: String) {
        _draft.value = value
    }

    fun setSearchQuery(value: String) {
        searchQuery.value = value
    }

    fun selectConversation(conversationId: String) {
        if (conversationId == currentConversationId.value) return
        cancelGeneration()
        resetAgentTurn()
        currentConversationId.value = conversationId
        _streamingText.value = null
        _error.value = null
        _status.value = ChatStatus.Idle
    }

    fun newChat() {
        cancelGeneration()
        resetAgentTurn()
        currentConversationId.value = null
        _draft.value = ""
        _streamingText.value = null
        _error.value = null
        _status.value = ChatStatus.Idle
    }

    fun clearError() {
        _error.value = null
        if (!_isGenerating.value && !_toolRunning.value) _status.value = ChatStatus.Idle
    }

    fun attachUri(uri: android.net.Uri) {
        viewModelScope.launch {
            workspaceFileManager.readAttachment(uri).fold(
                onSuccess = { attachment ->
                    _attachments.value = _attachments.value + attachment
                },
                onFailure = { error ->
                    _error.value = error.message ?: "Could not read attached file."
                },
            )
        }
    }

    fun removeAttachment(index: Int) {
        _attachments.value = _attachments.value.filterIndexed { i, _ -> i != index }
    }

    fun sendDraft() {
        val text = _draft.value.trim()
        val attached = _attachments.value
        if ((text.isEmpty() && attached.isEmpty()) || busy()) return
        val combined = buildString {
            attached.forEach { file ->
                append(file.formatForPrompt())
                append("\n\n")
            }
            if (text.isNotEmpty()) append(text)
        }.trim()
        _draft.value = ""
        _attachments.value = emptyList()
        startUserTurn(combined)
    }

    /** Sends [text] immediately; used by the empty-state suggestions. */
    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || busy()) return
        _draft.value = ""
        startUserTurn(trimmed)
    }

    /** Regenerates the latest assistant reply for the active conversation. */
    fun regenerate() {
        val conversationId = currentConversationId.value ?: return
        if (busy()) return
        resetAgentTurn()
        generationJob = viewModelScope.launch {
            agentTurnRunning = true
            try {
                val all = conversationRepository.getMessages(conversationId)
                val lastUserIndex = all.indexOfLast { it.role == MessageRole.USER }
                val lastAssistantIndex = all.indexOfLast { it.role == MessageRole.ASSISTANT }
                if (lastUserIndex < 0) return@launch
                if (lastAssistantIndex > lastUserIndex) {
                    val assistant = all[lastAssistantIndex]
                    // A tool result may follow the proposal; drop the whole branch
                    // so a regenerated call is not paired with an old result.
                    conversationRepository.deleteMessagesAfter(conversationId, assistant.id)
                    conversationRepository.deleteMessage(assistant.id)
                }
                runAgentTurn(conversationId)
            } finally {
                agentTurnRunning = false
            }
        }
    }

    /**
     * Edits a user message in place, drops every later message and regenerates.
     * Editing an older message intentionally discards the branch that followed.
     */
    fun editUserMessage(messageId: Long, newContent: String) {
        val trimmed = newContent.trim()
        val conversationId = currentConversationId.value ?: return
        if (trimmed.isEmpty() || busy()) return
        resetAgentTurn()
        generationJob = viewModelScope.launch {
            agentTurnRunning = true
            try {
                conversationRepository.updateMessage(messageId, trimmed, MessageStatus.COMPLETE)
                conversationRepository.deleteMessagesAfter(conversationId, messageId)
                val remaining = conversationRepository.getMessages(conversationId)
                if (remaining.firstOrNull()?.id == messageId) {
                    conversationRepository.touchConversation(
                        conversationId,
                        deriveConversationTitle(trimmed),
                    )
                } else {
                    conversationRepository.touchConversation(conversationId)
                }
                runAgentTurn(conversationId)
            } finally {
                agentTurnRunning = false
            }
        }
    }

    fun stopGeneration() {
        if (_toolRunning.value) {
            microRuntimeManager.stopCurrent()
        }
        cancelGeneration()
    }

    fun renameConversation(conversationId: String, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch { conversationRepository.renameConversation(conversationId, title) }
    }

    fun togglePinned(conversation: Conversation) {
        viewModelScope.launch {
            conversationRepository.setPinned(conversation.id, !conversation.pinned)
        }
    }

    fun deleteConversation(conversationId: String) {
        generationJob?.cancel()
        resetAgentTurn()
        viewModelScope.launch {
            conversationRepository.deleteConversation(conversationId)
            if (currentConversationId.value == conversationId) {
                currentConversationId.value = null
                _streamingText.value = null
                _status.value = ChatStatus.Idle
            }
        }
    }

    fun setActiveModel(modelId: String?) {
        viewModelScope.launch {
            settingsRepository.setActiveModel(modelId)
            settingsRepository.setInferenceSource(InferenceSource.LOCAL)
        }
    }

    fun setActiveRemoteModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            settingsRepository.setActiveRemoteModel(providerId, modelId)
            settingsRepository.setInferenceSource(InferenceSource.REMOTE)
        }
    }

    /** Toggles reasoning for the selected local or remote model from the chat header. */
    fun setThinkingEnabled(enabled: Boolean) {
        val currentSettings = settings.value
        if (currentSettings.inferenceSource == InferenceSource.REMOTE) {
            viewModelScope.launch { settingsRepository.setRemoteThinkingEnabled(enabled) }
            return
        }
        val modelId = currentSettings.activeModelId ?: return
        viewModelScope.launch {
            val model = modelRepository.getModel(modelId) ?: return@launch
            modelRepository.updateModel(model.copy(isThinkingEnabled = enabled))
        }
    }

    /**
     * Runs the tool call proposed by [messageId] after the user tapped Run.
     * Only the newest message can carry a pending call, and only one tool may
     * run at a time. After the result, read-only steps may continue on their
     * own until the step budget or a command that needs approval is reached.
     */
    fun runToolCall(messageId: Long) {
        val conversationId = currentConversationId.value ?: return
        if (busy()) return
        generationJob = viewModelScope.launch {
            agentTurnRunning = true
            try {
                if (!performToolCall(conversationId, messageId, auto = false)) return@launch
                runAgentTurn(conversationId)
            } finally {
                agentTurnRunning = false
            }
        }
    }

    /** Generates a reply, then auto-runs safe read-only steps until the budget ends. */
    private suspend fun runAgentTurn(conversationId: String) {
        while (true) {
            generate(conversationId)
            if (_status.value == ChatStatus.Error) return
            val next = pendingAutoToolMessageId(conversationId) ?: return
            if (!performToolCall(conversationId, next, auto = true)) return
        }
    }

    /**
     * Finds the newest assistant tool proposal when smart mode is active.
     * The risk decision itself lives in [performToolCall].
     */
    private suspend fun pendingAutoToolMessageId(conversationId: String): Long? {
        val config = settingsRepository.current()
        if (!config.agentAutoReadOnly) return null
        val all = conversationRepository.getMessages(conversationId)
        val last = all.lastOrNull() ?: return null
        if (last.role != MessageRole.ASSISTANT) return null
        val call = ToolCallParser.split(last.content).call ?: return null
        return when {
            call.name == ToolRegistry.SHELL_RUN -> {
                if (!config.toolsEnabled || !microRuntimeManager.status().ready) return null
                if (call.command.isNullOrBlank()) return null
                last.id
            }
            ToolRegistry.isReadOnlyFileTool(call.name) -> {
                val grant = workspaceRepository.current() ?: return null
                if (!grant.fileToolsEnabled) return null
                last.id
            }
            else -> null
        }
    }

    /**
     * Executes (or refuses) one proposal. Returns false when the call cannot be
     * handled in this mode, which leaves the card waiting for the user.
     */
    private suspend fun performToolCall(
        conversationId: String,
        messageId: Long,
        auto: Boolean,
    ): Boolean {
        if (conversationRepository.getConversation(conversationId) == null) return false
        val all = conversationRepository.getMessages(conversationId)
        val message = all.firstOrNull { it.id == messageId && it.role == MessageRole.ASSISTANT }
            ?: return false
        if (all.lastOrNull()?.id != messageId) return false
        val call = ToolCallParser.split(message.content).call ?: return false

        val config = settingsRepository.current()
        if (ToolRegistry.isFileTool(call.name)) {
            return performWorkspaceToolCall(conversationId, call, config, auto)
        }
        if (call.name == ToolRegistry.WEB_FETCH) {
            if (auto) return false
            return performWebFetchCall(conversationId, call, config)
        }
        if (call.name == ToolRegistry.IMAGE_GENERATE) {
            if (auto) return false
            return performImageGenerateCall(conversationId, call, config)
        }

        if (call.name != ToolRegistry.SHELL_RUN) return false
        val command = call.command?.takeIf { it.isNotBlank() } ?: return false
        if (!config.toolsEnabled || !microRuntimeManager.status().ready) return false

        val assessment = CommandPolicy.assess(command)
        if (assessment.blocked) {
            if (!auto) return false
            if (!canAutoContinue()) return false
            agentSteps++
            _agentStep.value = agentSteps.coerceAtMost(MAX_AGENT_STEPS)
            val blocked = ToolResultCodec.encode(ToolResultCodec.blocked(call, assessment.reason))
            addToolResult(conversationId, blocked, MessageStatus.COMPLETE, config.activeModelId)
            return true
        }

        if (auto) {
            if (!config.agentAutoReadOnly) return false
            if (!canAutoContinue()) return false
            if (!assessment.canAutoRun) return false
            if (normalizeCommand(command) in executedCommands) return false
        }

        agentSteps++
        _agentStep.value = agentSteps.coerceAtMost(MAX_AGENT_STEPS)
        executedCommands += normalizeCommand(command)

        val modelId = config.activeModelId
        _toolRunning.value = true
        _error.value = null
        _status.value = ChatStatus.RunningTool

        try {
            val content = try {
                val result = microRuntimeManager.run(
                    command = command,
                    timeoutMs = SHELL_TOOL_TIMEOUT_MS,
                    label = call.purpose ?: command,
                )
                ToolResultCodec.encode(ToolResultCodec.fromRun(call, result, auto = auto))
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    if (conversationRepository.getConversation(conversationId) != null) {
                        val partial = ToolResultCodec.encode(ToolResultCodec.cancelled(call))
                        conversationRepository.addMessage(
                            conversationId = conversationId,
                            role = MessageRole.TOOL,
                            content = partial,
                            status = MessageStatus.STOPPED,
                            modelId = modelId,
                            tokenCount = com.localmind.app.core.inference.estimateTokens(partial),
                        )
                        conversationRepository.touchConversation(conversationId)
                    }
                }
                throw cancelled
            }

            if (conversationRepository.getConversation(conversationId) == null) return false

            val decoded = ToolResultCodec.decode(content)
            consecutiveFailures = if (decoded?.status == ToolStatus.OK) 0 else consecutiveFailures + 1
            addToolResult(conversationId, content, MessageStatus.COMPLETE, modelId)
            return true
        } finally {
            _toolRunning.value = false
            if (_status.value != ChatStatus.Error) _status.value = ChatStatus.Idle
        }
    }

    private suspend fun performWorkspaceToolCall(
        conversationId: String,
        call: com.localmind.app.core.tool.ToolCall,
        config: AppSettings,
        auto: Boolean,
    ): Boolean {
        val grant = workspaceRepository.current() ?: return false
        if (!grant.fileToolsEnabled) return false

        val isReadOnly = ToolRegistry.isReadOnlyFileTool(call.name)
        val dedupeKey = "${call.name}:${call.targetSummary()}"
        if (auto) {
            if (!isReadOnly) return false
            if (!config.agentAutoReadOnly) return false
            if (!canAutoContinue()) return false
            if (dedupeKey in executedCommands) return false
        }

        agentSteps++
        _agentStep.value = agentSteps.coerceAtMost(MAX_AGENT_STEPS)
        executedCommands += dedupeKey

        _toolRunning.value = true
        _error.value = null
        _status.value = ChatStatus.RunningTool

        try {
            val resultObj = when (call.name) {
                ToolRegistry.FILE_LIST -> {
                    val path = call.path.orEmpty()
                    workspaceFileManager.listDirectory(grant.treeUri, path).fold(
                        onSuccess = { entries ->
                            val text = if (entries.isEmpty()) {
                                "(empty folder)"
                            } else {
                                entries.joinToString("\n") { entry ->
                                    if (entry.isDirectory) "[DIR]  ${entry.name}/"
                                    else "[FILE] ${entry.name} (${entry.sizeBytes} B)"
                                }
                            }
                            ToolResultCodec.workspaceOk(call, text, "${entries.size} entries", auto = auto)
                        },
                        onFailure = { err ->
                            ToolResultCodec.workspaceError(call, err.message ?: "Could not list folder.", auto = auto)
                        },
                    )
                }

                ToolRegistry.FILE_READ -> {
                    val path = call.path.orEmpty()
                    workspaceFileManager.readTextFile(grant.treeUri, path).fold(
                        onSuccess = { (text, truncated) ->
                            val note = if (truncated) "truncated to ${WorkspaceFileManager.MAX_READ_CHARS} chars" else null
                            ToolResultCodec.workspaceOk(call, text, note, auto = auto)
                        },
                        onFailure = { err ->
                            ToolResultCodec.workspaceError(call, err.message ?: "Could not read file.", auto = auto)
                        },
                    )
                }

                ToolRegistry.FILE_SEARCH -> {
                    val query = call.query.orEmpty()
                    workspaceFileManager.searchWorkspace(grant.treeUri, query).fold(
                        onSuccess = { matches ->
                            val text = if (matches.isEmpty()) {
                                "No matches found for \"$query\"."
                            } else {
                                matches.joinToString("\n") { m ->
                                    if (m.lineNumber != null) "${m.relativePath}:${m.lineNumber}: ${m.preview}"
                                    else "${m.relativePath} (${m.preview})"
                                }
                            }
                            ToolResultCodec.workspaceOk(call, text, "${matches.size} matches", auto = auto)
                        },
                        onFailure = { err ->
                            ToolResultCodec.workspaceError(call, err.message ?: "Search failed.", auto = auto)
                        },
                    )
                }

                ToolRegistry.FILE_WRITE -> {
                    val path = call.path.orEmpty()
                    val content = call.content.orEmpty()
                    workspaceFileManager.writeTextFile(grant.treeUri, path, content).fold(
                        onSuccess = { action ->
                            ToolResultCodec.workspaceOk(
                                call,
                                "File $action: $path (${content.length} chars)",
                                note = action,
                                auto = false,
                            )
                        },
                        onFailure = { err ->
                            ToolResultCodec.workspaceError(call, err.message ?: "Write failed.", auto = false)
                        },
                    )
                }

                ToolRegistry.FILE_DELETE -> {
                    val path = call.path.orEmpty()
                    workspaceFileManager.deleteEntry(grant.treeUri, path).fold(
                        onSuccess = {
                            ToolResultCodec.workspaceOk(call, "Deleted: $path", auto = false)
                        },
                        onFailure = { err ->
                            ToolResultCodec.workspaceError(call, err.message ?: "Delete failed.", auto = false)
                        },
                    )
                }

                else -> ToolResultCodec.workspaceError(call, "Unknown tool: ${call.name}", auto = auto)
            }

            if (conversationRepository.getConversation(conversationId) == null) return false
            consecutiveFailures = if (resultObj.status == ToolStatus.OK) 0 else consecutiveFailures + 1
            addToolResult(
                conversationId = conversationId,
                content = ToolResultCodec.encode(resultObj),
                status = MessageStatus.COMPLETE,
                modelId = config.activeModelId,
            )
            return true
        } finally {
            _toolRunning.value = false
            if (_status.value != ChatStatus.Error) _status.value = ChatStatus.Idle
        }
    }

    private suspend fun performWebFetchCall(
        conversationId: String,
        call: com.localmind.app.core.tool.ToolCall,
        config: AppSettings,
    ): Boolean {
        if (!config.webFetchEnabled) return false
        val url = call.url?.trim()?.takeIf { it.isNotEmpty() } ?: return false

        agentSteps++
        _agentStep.value = agentSteps.coerceAtMost(MAX_AGENT_STEPS)
        _toolRunning.value = true
        _error.value = null
        _status.value = ChatStatus.RunningTool

        try {
            val resultObj = com.localmind.app.core.tool.WebFetchClient.fetch(url).fold(
                onSuccess = { (text, truncated) ->
                    val note = if (truncated) {
                        "truncated to ${com.localmind.app.core.tool.WebFetchClient.MAX_OUTPUT_CHARS} chars"
                    } else {
                        null
                    }
                    ToolResultCodec.workspaceOk(call, text, note = note, auto = false)
                },
                onFailure = { err ->
                    ToolResultCodec.workspaceError(call, err.message ?: "Failed to fetch URL.", auto = false)
                },
            )
            if (conversationRepository.getConversation(conversationId) == null) return false
            consecutiveFailures = if (resultObj.status == ToolStatus.OK) 0 else consecutiveFailures + 1
            addToolResult(
                conversationId = conversationId,
                content = ToolResultCodec.encode(resultObj),
                status = MessageStatus.COMPLETE,
                modelId = config.activeModelId,
            )
            return true
        } finally {
            _toolRunning.value = false
            if (_status.value != ChatStatus.Error) _status.value = ChatStatus.Idle
        }
    }

    private suspend fun performImageGenerateCall(
        conversationId: String,
        call: com.localmind.app.core.tool.ToolCall,
        config: AppSettings,
    ): Boolean {
        val colab = config.colab
        if (!colab.enabled || !microRuntimeManager.status().ready) return false
        val prompt = call.prompt?.trim()?.takeIf { it.isNotEmpty() } ?: return false

        val hfToken = settingsRepository.getColabHfToken().takeIf { it.isNotBlank() }
        val command = com.localmind.app.core.tool.ColabBridge.buildGenerateCommand(
            sessionName = colab.sessionName,
            gpu = colab.gpu,
            modelId = colab.modelId,
            prompt = prompt,
            negativePrompt = call.negativePrompt,
            size = call.imageSize ?: colab.defaultSize,
            steps = call.steps ?: colab.defaultSteps.takeIf { it > 0 },
            hfToken = hfToken,
            familyHint = colab.modelFamilyHint.takeIf { it != "AUTO" },
        )
        val timeoutMs = colab.timeoutSeconds.coerceIn(60, 600) * 1_000L

        agentSteps++
        _agentStep.value = agentSteps.coerceAtMost(MAX_AGENT_STEPS)
        _toolRunning.value = true
        _error.value = null
        _status.value = ChatStatus.RunningTool

        try {
            val runResult = microRuntimeManager.run(
                command = command,
                timeoutMs = timeoutMs,
                label = "Colab Image (${colab.gpu})",
                activityTitle = "Colab Image Bridge",
                activityBadge = "generating",
            )
            if (conversationRepository.getConversation(conversationId) == null) return false
            val base = ToolResultCodec.fromRun(call, runResult, auto = false)
            val guestImagePath = if (runResult is RuntimeExecResult.Completed && runResult.exitCode == 0) {
                com.localmind.app.core.tool.ColabBridge.parseImagePath(runResult.stdout)
            } else {
                null
            }
            val imagePath = guestImagePath?.let { path ->
                runCatching {
                    com.localmind.app.core.tool.ColabBridge.mapGuestPathToHost(path, microRuntimeManager.workspaceDir)
                }.getOrNull()
            }
            val resultObj = base.copy(
                command = prompt,
                imagePath = imagePath,
                note = when {
                    imagePath != null -> "Saved via Colab ${colab.gpu} (${colab.modelId}) → $guestImagePath"
                    base.note != null -> base.note
                    else -> null
                },
            )
            consecutiveFailures = if (resultObj.status == ToolStatus.OK) 0 else consecutiveFailures + 1
            addToolResult(
                conversationId = conversationId,
                content = ToolResultCodec.encode(resultObj),
                status = MessageStatus.COMPLETE,
                modelId = config.activeModelId,
            )
            return true
        } finally {
            _toolRunning.value = false
            if (_status.value != ChatStatus.Error) _status.value = ChatStatus.Idle
        }
    }

    private fun canAutoContinue(): Boolean =
        agentSteps < MAX_AGENT_STEPS && consecutiveFailures < MAX_CONSECUTIVE_FAILURES

    private suspend fun addToolResult(
        conversationId: String,
        content: String,
        status: MessageStatus,
        modelId: String?,
    ) {
        conversationRepository.addMessage(
            conversationId = conversationId,
            role = MessageRole.TOOL,
            content = content,
            status = status,
            modelId = modelId,
            tokenCount = com.localmind.app.core.inference.estimateTokens(content),
        )
        conversationRepository.touchConversation(conversationId)
    }

    private fun normalizeCommand(command: String): String =
        command.trim().replace(Regex("\\s+"), " ")

    /** Records that the user declined the proposal so the card stops asking. */
    fun declineToolCall(messageId: Long) {
        val conversationId = currentConversationId.value ?: return
        if (busy()) return
        viewModelScope.launch {
            val all = conversationRepository.getMessages(conversationId)
            val message = all.firstOrNull { it.id == messageId && it.role == MessageRole.ASSISTANT }
                ?: return@launch
            if (all.lastOrNull()?.id != messageId) return@launch
            val call = ToolCallParser.split(message.content).call ?: return@launch
            val content = ToolResultCodec.encode(ToolResultCodec.declined(call))
            conversationRepository.addMessage(
                conversationId = conversationId,
                role = MessageRole.TOOL,
                content = content,
                status = MessageStatus.COMPLETE,
                modelId = settingsRepository.current().activeModelId,
                tokenCount = com.localmind.app.core.inference.estimateTokens(content),
            )
            conversationRepository.touchConversation(conversationId)
        }
    }

    private fun startUserTurn(prompt: String) {
        resetAgentTurn()
        generationJob = viewModelScope.launch {
            agentTurnRunning = true
            try {
                val existingId = currentConversationId.value
                val conversationId = existingId ?: run {
                    val created = conversationRepository.createConversation(
                        title = deriveConversationTitle(prompt),
                        modelId = settingsRepository.current().activeModelId,
                    )
                    currentConversationId.value = created.id
                    created.id
                }

                conversationRepository.addMessage(
                    conversationId = conversationId,
                    role = MessageRole.USER,
                    content = prompt,
                )
                conversationRepository.touchConversation(conversationId)
                runAgentTurn(conversationId)
            } finally {
                agentTurnRunning = false
            }
        }
    }

    private suspend fun generate(conversationId: String) {
        if (conversationRepository.getConversation(conversationId) == null) return
        _streamingText.value = ""
        _error.value = null
        _isGenerating.value = true
        _status.value = ChatStatus.LoadingModel
        completedNormally = false
        streamingBuffer = StringBuilder()

        val config = settingsRepository.current()
        val isRemote = config.inferenceSource == InferenceSource.REMOTE
        val model = if (!isRemote) config.activeModelId?.let { modelRepository.getModel(it) } else null
        val remoteProvider = if (isRemote) {
            config.activeProviderId?.let { providerRepository.getProvider(it) }
        } else {
            null
        }
        val remoteModelId = if (isRemote) config.activeRemoteModelId?.takeIf { it.isNotBlank() } else null
        val persistedModelId = if (isRemote) {
            remoteModelId?.let { id -> "${remoteProvider?.name ?: "api"}:$id" }
        } else {
            model?.id
        }

        if (isRemote) {
            if (remoteProvider == null) {
                _error.value = "Selected API provider no longer exists. Open Manage providers to choose one."
                _status.value = ChatStatus.Error
                _isGenerating.value = false
                _streamingText.value = null
                return
            }
            if (remoteModelId == null) {
                _error.value = "Select a model for ${remoteProvider.name} first."
                _status.value = ChatStatus.Error
                _isGenerating.value = false
                _streamingText.value = null
                return
            }
        } else {
            if (model == null && !engine.isDemo) {
                _error.value = t(UiKey.chatErrorNoModel)
                _status.value = ChatStatus.Error
                _isGenerating.value = false
                _streamingText.value = null
                return
            }

            if (model != null) {
                val loadResult = controller.ensureLoaded(model.id)
                if (loadResult.isFailure) {
                    _error.value = loadResult.exceptionOrNull()?.message ?: t(UiKey.chatErrorLoadFailed)
                    _status.value = ChatStatus.Error
                    _isGenerating.value = false
                    _streamingText.value = null
                    return
                }
            }
        }

        _status.value = ChatStatus.Thinking
        val history = conversationRepository.getMessages(conversationId)
        val microStatus = microRuntimeManager.status()
        val shellActive = config.toolsEnabled && microStatus.ready
        val colabActive = config.colab.enabled && microStatus.ready
        val grant = workspaceRepository.current()
        val workspaceActive = grant != null && grant.fileToolsEnabled
        val toolPrompt = ToolRegistry.buildSystemPrompt(
            shellEnabled = shellActive,
            workspaceEnabled = workspaceActive,
            workspaceName = grant?.displayName,
            webFetchEnabled = config.webFetchEnabled,
            colabEnabled = colabActive,
            colabGpu = config.colab.gpu,
            colabModel = config.colab.modelId,
            installedTools = microStatus.installedToolLabels,
            colabCliInstalled = microStatus.colabCliInstalled,
            colabSignedIn = microStatus.colabSignedIn,
        )
        val systemPrompt = if (toolPrompt.isNotBlank()) {
            config.systemPrompt.trimEnd() + "\n\n" + toolPrompt.trim()
        } else {
            config.systemPrompt
        }
        val request = InferenceRequest(
            messages = history,
            systemPrompt = systemPrompt,
            params = config.generation,
            model = model,
            config = model?.let { InferenceConfig.from(it) } ?: InferenceConfig(),
            thinkingEnabled = if (isRemote) config.remoteThinkingEnabled else model?.isThinkingEnabled == true,
        )

        var lastFlush = 0L
        var usageTokens: Int? = null
        var failedMessage: String? = null

        try {
            val eventFlow = if (isRemote && remoteProvider != null && remoteModelId != null) {
                remoteClient.streamChat(
                    request = request,
                    provider = remoteProvider,
                    modelId = remoteModelId,
                )
            } else {
                engine.generate(request)
            }
            eventFlow.collect { event ->
                when (event) {
                    is InferenceEvent.Token -> {
                        _status.value = ChatStatus.Generating
                        streamingBuffer.append(event.text)
                        val now = System.currentTimeMillis()
                        // Throttle UI updates so Markdown re-parsing does not run per token.
                        if (now - lastFlush >= 45 || streamingBuffer.length <= 8) {
                            _streamingText.value = streamingBuffer.toString()
                            lastFlush = now
                        }
                    }

                    is InferenceEvent.Completed -> {
                        usageTokens = event.usage.generatedTokens
                    }

                    is InferenceEvent.Failed -> {
                        failedMessage = event.message
                        _status.value = ChatStatus.Error
                    }
                }
            }

            val content = streamingBuffer.toString().trimEnd()
            if (content.isNotEmpty()) {
                conversationRepository.addMessage(
                    conversationId = conversationId,
                    role = MessageRole.ASSISTANT,
                    content = content,
                    status = if (failedMessage != null) MessageStatus.ERROR else MessageStatus.COMPLETE,
                    modelId = persistedModelId,
                    tokenCount = usageTokens,
                )
            }
            completedNormally = true
            if (failedMessage != null) {
                _error.value = failedMessage
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _status.value = ChatStatus.Error
            _error.value = error.message ?: t(UiKey.chatErrorGeneration)
        } finally {
            if (!completedNormally) {
                withContext(NonCancellable) {
                    val conversationStillExists = conversationRepository.getConversation(conversationId) != null
                    val partial = streamingBuffer.toString().trimEnd()
                    if (conversationStillExists && partial.isNotEmpty()) {
                        conversationRepository.addMessage(
                            conversationId = conversationId,
                            role = MessageRole.ASSISTANT,
                            content = partial,
                            status = MessageStatus.STOPPED,
                            modelId = persistedModelId,
                            tokenCount = com.localmind.app.core.inference.estimateTokens(partial),
                        )
                    }
                    if (conversationStillExists) {
                        conversationRepository.touchConversation(conversationId)
                    }
                }
            }
            _streamingText.value = null
            _isGenerating.value = false
            if (_status.value != ChatStatus.Error) {
                _status.value = ChatStatus.Idle
            }
        }
    }

    private fun cancelGeneration() {
        generationJob?.cancel()
        generationJob = null
        agentTurnRunning = false
        _isGenerating.value = false
        _toolRunning.value = false
        _streamingText.value = null
        if (_status.value != ChatStatus.Error) {
            _status.value = ChatStatus.Idle
        }
    }

    override fun onCleared() {
        generationJob?.cancel()
        super.onCleared()
    }

    companion object {
        const val SHELL_TOOL_TIMEOUT_MS = 60_000L
        const val MAX_AGENT_STEPS = 6
        const val MAX_CONSECUTIVE_FAILURES = 2
    }
}
