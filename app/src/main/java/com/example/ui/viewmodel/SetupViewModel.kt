package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.EnvoRepository
import com.example.data.remote.HealthResponse
import com.example.security.RdpProfile
import com.example.security.SecureCredentialStore
import com.example.security.ServerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SetupUiState(
    val profileName: String = "Primary RDP",
    val serverUrl: String = "",
    val authToken: String = "",
    val activeProfileId: String = "",
    val savedProfiles: List<RdpProfile> = emptyList(),
    val allowDebugCleartext: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val isTesting: Boolean = false,
    val testSuccessHealth: HealthResponse? = null,
    val testLatencyMs: Long? = null,
    val errorMessage: String? = null,
    val savedBanner: String? = null,
)

class SetupViewModel(
    private val repository: EnvoRepository,
    private val credentialStore: SecureCredentialStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SetupUiState())
    val uiState: StateFlow<SetupUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = repository.loadConfigAsync()
            val profiles = credentialStore.loadProfiles()
            val activeName = profiles.firstOrNull { it.id == saved.activeProfileId }?.name ?: "Primary RDP"
            _uiState.update {
                it.copy(
                    profileName = activeName,
                    serverUrl = saved.serverUrl,
                    authToken = saved.authToken,
                    activeProfileId = saved.activeProfileId,
                    savedProfiles = profiles,
                    allowDebugCleartext = saved.allowDebugCleartext,
                    biometricLockEnabled = saved.biometricLockEnabled,
                )
            }
        }
    }

    fun onProfileNameChanged(value: String) {
        _uiState.update { it.copy(profileName = value, errorMessage = null, savedBanner = null) }
    }

    fun onServerUrlChanged(value: String) {
        _uiState.update { it.copy(serverUrl = value, errorMessage = null, savedBanner = null) }
    }

    fun onAuthTokenChanged(value: String) {
        _uiState.update { it.copy(authToken = value, errorMessage = null, savedBanner = null) }
    }

    fun onToggleDebugCleartext(enabled: Boolean) {
        _uiState.update { it.copy(allowDebugCleartext = BuildConfig.DEBUG && enabled, errorMessage = null) }
    }

    fun onToggleBiometricLock(enabled: Boolean) {
        _uiState.update {
            it.copy(
                biometricLockEnabled = enabled,
                errorMessage = null,
                savedBanner = if (enabled) {
                    "Biometric lock enabled. Agentfone will require unlock when reopened."
                } else {
                    "Biometric lock turned off."
                },
            )
        }
        viewModelScope.launch { persistCurrent() }
    }

    fun onBiometricError(message: String) {
        _uiState.update { it.copy(errorMessage = message, savedBanner = null) }
    }

    fun importPairingText(rawText: String) {
        val parsed = SecureCredentialStore.parsePairingPayload(rawText)
        if (parsed == null) {
            _uiState.update {
                it.copy(errorMessage = "Clipboard didn't contain a valid envo://pair?... URI or {\"url\":...,\"token\":...} bundle.")
            }
            return
        }
        _uiState.update {
            it.copy(
                profileName = parsed.name,
                serverUrl = parsed.serverUrl,
                authToken = parsed.authToken,
                errorMessage = null,
                savedBanner = "Imported '${parsed.name}' pairing credentials. Tap Test Connection to verify.",
            )
        }
    }

    fun selectProfile(profile: RdpProfile) {
        _uiState.update {
            it.copy(
                activeProfileId = profile.id,
                profileName = profile.name,
                serverUrl = profile.serverUrl,
                authToken = profile.authToken,
                allowDebugCleartext = profile.allowDebugCleartext,
                errorMessage = null,
                testSuccessHealth = null,
                savedBanner = "Switched to profile '${profile.name}'.",
            )
        }
        viewModelScope.launch { persistCurrent(saveAsProfile = false) }
    }

    fun deleteProfile(profileId: String) {
        val updated = credentialStore.deleteProfile(profileId)
        _uiState.update { it.copy(savedProfiles = updated) }
    }

    fun testConnection() {
        val state = _uiState.value
        val urlErr = SecureCredentialStore.validateServerUrl(state.serverUrl, state.allowDebugCleartext)
        if (urlErr != null) {
            _uiState.update { it.copy(errorMessage = urlErr, testSuccessHealth = null) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, errorMessage = null, testSuccessHealth = null) }
            val result = repository.testConnection(state.serverUrl, state.authToken, state.allowDebugCleartext)
            result.fold(
                onSuccess = { (health, latency) ->
                    persistCurrent(saveAsProfile = true, shellHint = health.shell)
                    _uiState.update {
                        it.copy(
                            isTesting = false,
                            testSuccessHealth = health,
                            testLatencyMs = latency,
                            savedBanner = "Connected & encrypted profile saved (${latency}ms).",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTesting = false,
                            errorMessage = err.message ?: "Unable to reach RDP server.",
                        )
                    }
                },
            )
        }
    }

    fun saveAndContinue(onSaved: () -> Unit) {
        val state = _uiState.value
        val urlErr = SecureCredentialStore.validateServerUrl(state.serverUrl, state.allowDebugCleartext)
        if (urlErr != null) {
            _uiState.update { it.copy(errorMessage = urlErr) }
            return
        }
        if (state.authToken.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Bearer auth token is required.") }
            return
        }
        viewModelScope.launch {
            persistCurrent(saveAsProfile = true)
            _uiState.update { it.copy(savedBanner = "Encrypted credentials saved to DataStore.") }
            onSaved()
        }
    }

    private suspend fun persistCurrent(saveAsProfile: Boolean = false, shellHint: String = "PowerShell / Bash") {
        val cur = _uiState.value
        val existing = repository.loadConfigAsync()
        var profileId = cur.activeProfileId
        if (saveAsProfile && cur.serverUrl.isNotBlank() && cur.authToken.isNotBlank()) {
            val savedList = credentialStore.saveProfile(
                RdpProfile(
                    id = profileId,
                    name = cur.profileName.ifBlank { "RDP Host" },
                    serverUrl = cur.serverUrl,
                    authToken = cur.authToken,
                    shellHint = shellHint,
                    allowDebugCleartext = cur.allowDebugCleartext,
                ),
            )
            profileId = savedList.lastOrNull {
                it.serverUrl == SecureCredentialStore.normalizeUrl(cur.serverUrl)
            }?.id ?: profileId
            _uiState.update { it.copy(savedProfiles = savedList, activeProfileId = profileId) }
        }
        repository.saveConfigAsync(
            ServerConfig(
                serverUrl = cur.serverUrl,
                authToken = cur.authToken,
                allowDebugCleartext = cur.allowDebugCleartext,
                biometricLockEnabled = cur.biometricLockEnabled,
                lastSessionId = existing.lastSessionId,
                activeProfileId = profileId,
            ),
        )
    }
}
