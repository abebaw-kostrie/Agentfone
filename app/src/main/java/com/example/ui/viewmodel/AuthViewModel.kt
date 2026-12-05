package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.example.data.EnvoRepository
import com.example.security.OperatorAccount
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AuthStage {
    ONBOARDING,
    SIGN_IN,
    UNLOCKED,
}

data class AuthUiState(
    val stage: AuthStage = AuthStage.ONBOARDING,
    val account: OperatorAccount = OperatorAccount(),
    val displayNameInput: String = "",
    val emailInput: String = "",
    val pinInput: String = "",
    val confirmPinInput: String = "",
    val errorMessage: String? = null,
    val biometricEnabled: Boolean = false,
)

class AuthViewModel(
    private val credentialStore: SecureCredentialStore,
    private val repository: EnvoRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    init {
        refreshFromStore()
    }

    fun refreshFromStore() {
        val account = credentialStore.loadAccount()
        val cfg = credentialStore.load()
        val stage = when {
            !account.onboardingCompleted -> AuthStage.ONBOARDING
            !account.signedIn -> AuthStage.SIGN_IN
            else -> AuthStage.UNLOCKED
        }
        _uiState.update {
            it.copy(
                stage = stage,
                account = account,
                displayNameInput = account.displayName,
                emailInput = account.email,
                biometricEnabled = cfg.biometricLockEnabled,
                pinInput = "",
                confirmPinInput = "",
                errorMessage = null,
            )
        }
    }

    fun completeOnboarding() {
        credentialStore.setOnboardingCompleted(true)
        _uiState.update { it.copy(stage = AuthStage.SIGN_IN, errorMessage = null) }
    }

    fun replayOnboarding() {
        credentialStore.setOnboardingCompleted(false)
        _uiState.update { it.copy(stage = AuthStage.ONBOARDING, errorMessage = null) }
    }

    fun onNameChanged(value: String) = _uiState.update { it.copy(displayNameInput = value, errorMessage = null) }
    fun onEmailChanged(value: String) = _uiState.update { it.copy(emailInput = value, errorMessage = null) }
    fun onPinChanged(value: String) {
        if (value.length <= 6 && value.all { it.isDigit() }) {
            _uiState.update { it.copy(pinInput = value, errorMessage = null) }
        }
    }

    fun onConfirmPinChanged(value: String) {
        if (value.length <= 6 && value.all { it.isDigit() }) {
            _uiState.update { it.copy(confirmPinInput = value, errorMessage = null) }
        }
    }

    fun submitCreateOperator() {
        val s = _uiState.value
        val name = s.displayNameInput.trim()
        val email = s.emailInput.trim()
        if (name.length < 2) {
            _uiState.update { it.copy(errorMessage = "Enter your operator display name (at least 2 characters).") }
            return
        }
        if (email.isNotBlank() && (!email.contains("@") || !email.contains("."))) {
            _uiState.update { it.copy(errorMessage = "Enter a valid email address or leave blank.") }
            return
        }
        if (s.pinInput.length < 4) {
            _uiState.update { it.copy(errorMessage = "Choose a 4–6 digit security PIN.") }
            return
        }
        if (s.pinInput != s.confirmPinInput) {
            _uiState.update { it.copy(errorMessage = "PINs do not match.") }
            return
        }
        credentialStore.registerOrUpdateAccount(name, email, s.pinInput)
        refreshFromStore()
    }

    fun submitPinSignIn() {
        val s = _uiState.value
        if (s.pinInput.length < 4) {
            _uiState.update { it.copy(errorMessage = "Enter your security PIN.") }
            return
        }
        if (credentialStore.verifyPin(s.pinInput)) {
            credentialStore.setSignedIn(true)
            refreshFromStore()
        } else {
            _uiState.update { it.copy(pinInput = "", errorMessage = "Incorrect PIN. Try again or use biometrics.") }
        }
    }

    fun onBiometricSuccess() {
        credentialStore.setSignedIn(true)
        refreshFromStore()
    }

    fun signOut() {
        repository.disconnectSession()
        credentialStore.signOutAndLock()
        refreshFromStore()
    }

    fun resetOperatorAccount() {
        repository.disconnectSession()
        credentialStore.resetAccount()
        refreshFromStore()
    }
}
