package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvoRepository
import com.example.data.local.SessionEntity
import com.example.data.remote.FolderDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SessionsUiState(
    val sessions: List<SessionEntity> = emptyList(),
    val searchQuery: String = "",
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val isConfigured: Boolean = false,
    val showCreateDialog: Boolean = false,
    val browseCurrentPath: String = ".",
    val browseFolders: List<FolderDto> = emptyList(),
    val isBrowsing: Boolean = false,
    val isCreatingFolder: Boolean = false,
    val folderError: String? = null,
)

class SessionsViewModel(private val repository: EnvoRepository) : ViewModel() {

    private val _search = MutableStateFlow("")
    private val _meta = MutableStateFlow(SessionsUiState())

    val uiState: StateFlow<SessionsUiState> = combine(
        repository.observeCachedSessions(),
        repository.serverConfigFlow,
        _search,
        _meta,
    ) { cached, config, query, meta ->
        val q = query.trim().lowercase()
        val filtered = if (q.isBlank()) {
            cached
        } else {
            cached.filter {
                it.title.lowercase().contains(q) ||
                    it.workspaceSubdir.lowercase().contains(q) ||
                    it.model.lowercase().contains(q)
            }
        }
        meta.copy(
            sessions = filtered,
            searchQuery = query,
            isConfigured = config.serverUrl.isNotBlank(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SessionsUiState(),
    )

    fun onSearchChanged(query: String) {
        _search.value = query
    }

    fun refreshSessions() {
        viewModelScope.launch {
            if (repository.loadConfigAsync().serverUrl.isBlank()) {
                _meta.update { it.copy(errorMessage = "Configure your RDP server URL & token in Setup first.") }
                return@launch
            }
            _meta.update { it.copy(isRefreshing = true, errorMessage = null) }
            repository.syncSessions().fold(
                onSuccess = { _meta.update { it.copy(isRefreshing = false) } },
                onFailure = { err ->
                    _meta.update {
                        it.copy(
                            isRefreshing = false,
                            errorMessage = err.message ?: "Offline — showing cached sessions.",
                        )
                    }
                },
            )
        }
    }

    fun openCreateDialog() {
        _meta.update {
            it.copy(
                showCreateDialog = true,
                browseCurrentPath = ".",
                errorMessage = null,
                folderError = null,
            )
        }
        browseFolder(".")
    }

    fun dismissCreateDialog() {
        _meta.update { it.copy(showCreateDialog = false, folderError = null) }
    }

    fun browseFolder(path: String) {
        viewModelScope.launch {
            _meta.update { it.copy(isBrowsing = true, folderError = null) }
            repository.browseWorkspaceFolders(path).fold(
                onSuccess = { resp ->
                    _meta.update {
                        it.copy(
                            isBrowsing = false,
                            browseCurrentPath = resp.current,
                            browseFolders = resp.folders,
                        )
                    }
                },
                onFailure = {
                    _meta.update { it.copy(isBrowsing = false, browseFolders = emptyList()) }
                },
            )
        }
    }

    fun createWorkspaceFolder(
        parentPath: String,
        folderName: String,
        onCreated: (String) -> Unit = {},
    ) {
        val cleaned = folderName.trim()
        if (cleaned.isEmpty()) {
            _meta.update { it.copy(folderError = "Enter a folder name.") }
            return
        }
        viewModelScope.launch {
            _meta.update { it.copy(isCreatingFolder = true, folderError = null) }
            repository.createWorkspaceFolder(parentPath, cleaned).fold(
                onSuccess = { resp ->
                    _meta.update { it.copy(isCreatingFolder = false, folderError = null) }
                    browseFolder(resp.path.ifBlank { parentPath })
                    onCreated(resp.path.ifBlank { cleaned })
                },
                onFailure = { err ->
                    _meta.update {
                        it.copy(
                            isCreatingFolder = false,
                            folderError = err.message ?: "Failed to create folder on RDP.",
                        )
                    }
                },
            )
        }
    }

    fun createSession(title: String, workspaceSubdir: String, permissionMode: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            _meta.update { it.copy(isRefreshing = true, errorMessage = null) }
            repository.createSession(title, workspaceSubdir, permissionMode).fold(
                onSuccess = { session ->
                    _meta.update { it.copy(isRefreshing = false, showCreateDialog = false) }
                    onCreated(session.id)
                },
                onFailure = { err ->
                    _meta.update {
                        it.copy(
                            isRefreshing = false,
                            errorMessage = err.message ?: "Failed to create session.",
                        )
                    }
                },
            )
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            repository.deleteSession(sessionId).onFailure { err ->
                _meta.update { it.copy(errorMessage = err.message ?: "Failed to delete session.") }
            }
        }
    }
}
