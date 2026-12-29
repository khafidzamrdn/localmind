package com.localmind.app.feature.projects

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.workspace.WorkspaceEntry
import com.localmind.app.core.workspace.WorkspaceFileManager
import com.localmind.app.core.workspace.WorkspaceGrant
import com.localmind.app.core.workspace.WorkspacePathValidator
import com.localmind.app.core.workspace.WorkspaceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FilePreview(
    val entry: WorkspaceEntry,
    val content: String,
    val truncated: Boolean,
)

class ProjectsViewModel(
    private val workspaceRepository: WorkspaceRepository,
    private val fileManager: WorkspaceFileManager,
) : ViewModel() {

    val grant: StateFlow<WorkspaceGrant?> = workspaceRepository.grant
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _currentPath = MutableStateFlow("")
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    private val _entries = MutableStateFlow<List<WorkspaceEntry>>(emptyList())
    val entries: StateFlow<List<WorkspaceEntry>> = _entries.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _preview = MutableStateFlow<FilePreview?>(null)
    val preview: StateFlow<FilePreview?> = _preview.asStateFlow()

    private val _filter = MutableStateFlow("")
    val filter: StateFlow<String> = _filter.asStateFlow()

    init {
        viewModelScope.launch {
            workspaceRepository.grant.collect { currentGrant ->
                if (currentGrant == null) {
                    _entries.value = emptyList()
                    _currentPath.value = ""
                    _error.value = null
                } else {
                    loadDirectory(currentGrant.treeUri, _currentPath.value)
                }
            }
        }
    }

    fun onFolderPicked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            fileManager.takePersistableGrant(uri)
            val name = fileManager.resolveFolderName(uri)
            _currentPath.value = ""
            _filter.value = ""
            workspaceRepository.setGrant(uri.toString(), name)
            _message.value = "Connected workspace: $name"
        }
    }

    fun setFileToolsEnabled(enabled: Boolean) {
        viewModelScope.launch { workspaceRepository.setFileToolsEnabled(enabled) }
    }

    fun removeGrant() {
        viewModelScope.launch {
            val current = workspaceRepository.current()
            if (current != null) {
                fileManager.releasePersistableGrant(current.treeUri)
            }
            workspaceRepository.clear()
            _preview.value = null
            _filter.value = ""
            _message.value = "Workspace access removed. No files were deleted."
        }
    }

    fun refresh() {
        val currentGrant = grant.value ?: return
        loadDirectory(currentGrant.treeUri, _currentPath.value)
    }

    fun openFolder(relativePath: String) {
        val currentGrant = grant.value ?: return
        val normalized = WorkspacePathValidator.normalizeRelativePath(relativePath) ?: return
        _filter.value = ""
        _currentPath.value = normalized
        loadDirectory(currentGrant.treeUri, normalized)
    }

    fun navigateUp() {
        if (_currentPath.value.isEmpty()) return
        openFolder(WorkspacePathValidator.parentPath(_currentPath.value))
    }

    fun onFilterChange(value: String) {
        _filter.value = value
    }

    fun openFilePreview(entry: WorkspaceEntry) {
        val currentGrant = grant.value ?: return
        viewModelScope.launch {
            _loading.value = true
            val result = fileManager.readTextFile(currentGrant.treeUri, entry.relativePath)
            _loading.value = false
            result.fold(
                onSuccess = { (content, truncated) ->
                    _preview.value = FilePreview(entry = entry, content = content, truncated = truncated)
                },
                onFailure = { err ->
                    _message.value = err.message ?: "Could not read ${entry.name}."
                },
            )
        }
    }

    fun dismissPreview() {
        _preview.value = null
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun loadDirectory(treeUri: String, relativePath: String) {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            val result = fileManager.listDirectory(treeUri, relativePath)
            _loading.value = false
            result.fold(
                onSuccess = { list -> _entries.value = list },
                onFailure = { err ->
                    _entries.value = emptyList()
                    _error.value = err.message ?: "The folder could not be opened."
                },
            )
        }
    }
}
