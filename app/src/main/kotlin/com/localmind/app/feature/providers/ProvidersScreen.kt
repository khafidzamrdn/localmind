package com.localmind.app.feature.providers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.ApiProviderPreset
import com.localmind.app.core.domain.model.InferenceSource
import com.localmind.app.core.domain.model.ProviderProtocol
import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t
import com.localmind.app.core.ui.components.ConfirmDialog
import com.localmind.app.core.ui.components.EmptyState
import com.localmind.app.core.ui.components.InfoBanner
import com.localmind.app.core.ui.components.MetaChip
import com.localmind.app.core.ui.components.ScreenSectionTitle
import com.localmind.app.core.ui.components.StatusPill
import com.localmind.app.core.ui.components.TextInputDialog
import com.localmind.app.core.ui.theme.LocalMindExtras

@Composable
fun ProvidersScreen(
    viewModel: ProvidersViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val fetchingIds by viewModel.fetchingProviderIds.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val testState by viewModel.testState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<ApiProvider?>(null) }
    var deletingProvider by remember { mutableStateOf<ApiProvider?>(null) }
    var addModelTarget by remember { mutableStateOf<ApiProvider?>(null) }

    val extras = LocalMindExtras.current

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        modifier = modifier.statusBarsPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = t(UiKey.actionBack),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = t(UiKey.providersTitle),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = t(UiKey.providersSubtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = extras.mutedText,
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            viewModel.resetTestState()
                            showAddDialog = true
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(t(UiKey.providersAdd))
                    }
                }
            }

            item(key = "privacy") {
                InfoBanner(
                    icon = Icons.Outlined.Lock,
                    text = "API keys are encrypted on-device with Android Keystore. Network requests are only sent " +
                        "when you fetch models or chat with a selected remote model.",
                )
            }

            if (settings.inferenceSource == InferenceSource.REMOTE) {
                item(key = "active-remote") {
                    val activeProvider = providers.firstOrNull { it.id == settings.activeProviderId }
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                        shape = MaterialTheme.shapes.large,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = settings.activeRemoteModelId ?: "Remote model",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Active via ${activeProvider?.name ?: "removed provider"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extras.mutedText,
                                )
                            }
                            TextButton(onClick = viewModel::switchToLocal) {
                                Text("Use local")
                            }
                        }
                    }
                }
            }

            if (providers.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Outlined.Key,
                        title = t(UiKey.providersEmptyTitle),
                        body = "Add OpenAI, Gemini, OpenRouter, Anthropic, Groq, DeepSeek, Vikey, or any OpenAI-compatible URL " +
                            "to fetch models and chat using your API key.",
                        modifier = Modifier.padding(vertical = 24.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                viewModel.resetTestState()
                                showAddDialog = true
                            },
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add provider")
                        }
                    }
                }
            } else {
                item(key = "list-title") {
                    ScreenSectionTitle("Configured providers (${providers.size})")
                }
                items(providers, key = { it.id }) { provider ->
                    ProviderCard(
                        provider = provider,
                        isFetching = provider.id in fetchingIds,
                        activeModelId = if (
                            settings.inferenceSource == InferenceSource.REMOTE &&
                            settings.activeProviderId == provider.id
                        ) {
                            settings.activeRemoteModelId
                        } else {
                            null
                        },
                        onSelectModel = { modelId -> viewModel.selectRemoteModel(provider.id, modelId) },
                        onFetchModels = { viewModel.fetchModels(provider) },
                        onAddManualModel = { addModelTarget = provider },
                        onEdit = {
                            viewModel.resetTestState()
                            editingProvider = provider
                        },
                        onDelete = { deletingProvider = provider },
                    )
                }
            }
        }
    }

    if (showAddDialog || editingProvider != null) {
        ProviderEditorDialog(
            initial = editingProvider,
            testState = testState,
            onTest = viewModel::testDraft,
            onSave = { name, baseUrl, apiKey, protocol, models, defaultModelId ->
                viewModel.saveProvider(
                    existingId = editingProvider?.id,
                    name = name,
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    protocol = protocol,
                    models = models,
                    defaultModelId = defaultModelId,
                    activateAfterSave = editingProvider == null,
                )
                showAddDialog = false
                editingProvider = null
            },
            onDismiss = {
                showAddDialog = false
                editingProvider = null
                viewModel.resetTestState()
            },
        )
    }

    deletingProvider?.let { target ->
        ConfirmDialog(
            title = "Remove ${target.name}?",
            message = "This removes the provider configuration and its encrypted API key from this device. " +
                "Your conversations are kept.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = { viewModel.deleteProvider(target) },
            onDismiss = { deletingProvider = null },
        )
    }

    addModelTarget?.let { target ->
        TextInputDialog(
            title = "Add model ID",
            label = "Model ID (e.g. gpt-4.1-mini)",
            initialValue = "",
            confirmLabel = "Add",
            onConfirm = { modelId -> viewModel.addManualModel(target, modelId) },
            onDismiss = { addModelTarget = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderCard(
    provider: ApiProvider,
    isFetching: Boolean,
    activeModelId: String?,
    onSelectModel: (String) -> Unit,
    onFetchModels: () -> Unit,
    onAddManualModel: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val extras = LocalMindExtras.current
    var modelFilter by remember(provider.id) { mutableStateOf("") }
    var showAllModels by remember(provider.id) { mutableStateOf(false) }

    val allModels = provider.selectableModels()
    val filteredModels = remember(allModels, modelFilter) {
        val q = modelFilter.trim()
        if (q.isEmpty()) allModels else allModels.filter { it.contains(q, ignoreCase = true) }
    }
    val visibleModels = if (showAllModels || modelFilter.isNotBlank()) filteredModels else filteredModels.take(8)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(
            width = 1.dp,
            color = if (activeModelId != null) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                extras.border
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = provider.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        StatusPill(
                            text = if (activeModelId != null) "active" else provider.protocol.label,
                            color = if (activeModelId != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                extras.mutedText
                            },
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = provider.normalizedBaseUrl,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = extras.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit provider", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = "Delete provider",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetaChip(
                    text = "Key: ${provider.maskedApiKey()}",
                    tint = if (provider.hasApiKey) MaterialTheme.colorScheme.secondary else extras.warning,
                )
                MetaChip(
                    text = "${allModels.size} models",
                    tint = extras.mutedText,
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onFetchModels,
                    enabled = !isFetching,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(if (isFetching) "Fetching…" else "Fetch models")
                }
                TextButton(onClick = onAddManualModel) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add model ID")
                }
            }

            if (allModels.size > 6) {
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = modelFilter,
                    onValueChange = { modelFilter = it },
                    placeholder = { Text("Filter models…", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (visibleModels.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Tap a model to use it in Chat",
                    style = MaterialTheme.typography.labelSmall,
                    color = extras.mutedText,
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    visibleModels.forEach { modelId ->
                        val selected = modelId == activeModelId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectModel(modelId) },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = {
                                Text(
                                    text = modelId,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                        )
                    }
                }
                if (filteredModels.size > 8 && modelFilter.isBlank()) {
                    TextButton(onClick = { showAllModels = !showAllModels }) {
                        Text(if (showAllModels) "Show fewer" else "Show all ${filteredModels.size} models")
                    }
                }
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (allModels.isEmpty()) {
                        "No models yet. Tap Fetch models or add a model ID manually."
                    } else {
                        "No models match \"$modelFilter\"."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = extras.mutedText,
                )
            }
        }
    }
}

@Composable
private fun ProviderEditorDialog(
    initial: ApiProvider?,
    testState: ProviderTestState,
    onTest: (name: String, baseUrl: String, apiKey: String, protocol: ProviderProtocol) -> Unit,
    onSave: (
        name: String,
        baseUrl: String,
        apiKey: String,
        protocol: ProviderProtocol,
        models: List<String>,
        defaultModelId: String?,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultPreset = ApiProviderPreset.ALL.first()
    var name by remember(initial) { mutableStateOf(initial?.name ?: defaultPreset.name) }
    var baseUrl by remember(initial) { mutableStateOf(initial?.baseUrl ?: defaultPreset.baseUrl) }
    var apiKey by remember(initial) { mutableStateOf(initial?.apiKey ?: "") }
    var protocol by remember(initial) { mutableStateOf(initial?.protocol ?: defaultPreset.protocol) }
    var modelsText by remember(initial) {
        mutableStateOf(
            (initial?.models ?: defaultPreset.suggestedModels).joinToString(", "),
        )
    }
    var defaultModel by remember(initial) {
        mutableStateOf(initial?.defaultModelId ?: defaultPreset.suggestedModels.firstOrNull().orEmpty())
    }
    var keyVisible by remember { mutableStateOf(false) }

    LaunchedEffect(testState.fetchedModels) {
        val fetched = testState.fetchedModels
        if (!fetched.isNullOrEmpty()) {
            modelsText = fetched.joinToString(", ")
            if (defaultModel.isBlank() || defaultModel !in fetched) {
                defaultModel = fetched.first()
            }
        }
    }

    val parsedModels = remember(modelsText, defaultModel) {
        val list = modelsText.split(',', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        val trimmedDefault = defaultModel.trim()
        if (trimmedDefault.isNotEmpty() && trimmedDefault !in list) {
            list.add(0, trimmedDefault)
        }
        list.distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) t(UiKey.providersAddTitle) else t(UiKey.providersEditTitle)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (initial == null) {
                    Text(
                        text = "Preset",
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalMindExtras.current.mutedText,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ApiProviderPreset.ALL.forEach { preset ->
                            FilterChip(
                                selected = baseUrl == preset.baseUrl && protocol == preset.protocol,
                                onClick = {
                                    name = if (preset.id == "custom") "" else preset.name
                                    baseUrl = preset.baseUrl
                                    protocol = preset.protocol
                                    modelsText = preset.suggestedModels.joinToString(", ")
                                    defaultModel = preset.suggestedModels.firstOrNull().orEmpty()
                                },
                                label = { Text(preset.name, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Provider name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProviderProtocol.entries.forEach { option ->
                        FilterChip(
                            selected = protocol == option,
                            onClick = { protocol = option },
                            label = { Text(option.label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API key") },
                    placeholder = { Text("sk-… (optional for local servers)") },
                    singleLine = true,
                    visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { keyVisible = !keyVisible }) {
                            Icon(
                                imageVector = if (keyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (keyVisible) "Hide key" else "Show key",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { onTest(name, baseUrl, apiKey, protocol) },
                    enabled = !testState.testing && baseUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (testState.testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Testing connection…")
                    } else {
                        Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test & fetch models")
                    }
                }

                testState.error?.let { err ->
                    InfoBanner(
                        icon = Icons.Outlined.Cloud,
                        tone = MaterialTheme.colorScheme.error,
                        text = err,
                    )
                }
                testState.fetchedModels?.let { fetched ->
                    InfoBanner(
                        icon = Icons.Outlined.CheckCircle,
                        tone = MaterialTheme.colorScheme.secondary,
                        text = "Connected! Found ${fetched.size} models.",
                    )
                }

                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = { defaultModel = it },
                    label = { Text("Default model ID") },
                    placeholder = { Text("gpt-4.1-mini") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = modelsText,
                    onValueChange = { modelsText = it },
                    label = { Text("Models (comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    onSave(name, baseUrl, apiKey, protocol, parsedModels, defaultModel.ifBlank { null })
                },
                enabled = name.isNotBlank() && baseUrl.isNotBlank(),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
