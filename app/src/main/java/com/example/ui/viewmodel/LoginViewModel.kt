package com.example.ui.viewmodel

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvoRepository
import com.example.security.SecureCredentialStore
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface LoginAuthState {
    data object Checking : LoginAuthState
    data object Unauthenticated : LoginAuthState
    data class Authenticated(
        val uid: String,
        val displayName: String,
        val email: String,
        val photoUrl: String?,
    ) : LoginAuthState
}

data class LoginUiState(
    val authState: LoginAuthState = LoginAuthState.Checking,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val onboardingCompleted: Boolean = false,
)

class LoginViewModel(
    private val credentialStore: SecureCredentialStore,
    private val repository: EnvoRepository,
    private val auth: FirebaseAuth? = runCatching { Firebase.auth }.getOrNull(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        LoginUiState(
            authState = when {
                auth == null -> LOCAL_SELF_HOSTED_USER
                auth.currentUser != null -> auth.currentUser!!.toAuthenticatedState()
                else -> LoginAuthState.Checking
            },
            onboardingCompleted = credentialStore.loadAccount().onboardingCompleted,
        ),
    )
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private var autoSignInAttempted = false

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val user = firebaseAuth.currentUser
        _uiState.update { current ->
            if (user != null) {
                current.copy(
                    authState = user.toAuthenticatedState(),
                    isLoading = false,
                    errorMessage = null,
                )
            } else {
                val nextAuthState = if (current.authState is LoginAuthState.Checking && !autoSignInAttempted) {
                    LoginAuthState.Checking
                } else {
                    LoginAuthState.Unauthenticated
                }
                current.copy(
                    authState = nextAuthState,
                    isLoading = false,
                )
            }
        }
    }

    init {
        auth?.addAuthStateListener(authStateListener)
    }

    fun completeOnboarding() {
        credentialStore.setOnboardingCompleted(true)
        _uiState.update { it.copy(onboardingCompleted = true, errorMessage = null) }
    }

    fun replayOnboarding() {
        credentialStore.setOnboardingCompleted(false)
        _uiState.update { it.copy(onboardingCompleted = false, errorMessage = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    /**
     * Resolves Firebase's generated default_web_client_id at runtime so open-source builds
     * without app/google-services.json still compile without unresolved R.string references.
     */
    private fun resolveDefaultWebClientId(context: Context): String? {
        val resId = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName,
        )
        if (resId == 0) return null
        return runCatching { context.getString(resId) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Silent startup credential check using GetGoogleIdOption exclusively (one option per request).
     */
    fun attemptAutoSignIn(context: Context) {
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            autoSignInAttempted = true
            _uiState.update { it.copy(authState = LOCAL_SELF_HOSTED_USER, isLoading = false) }
            return
        }
        if (firebaseAuth.currentUser != null) {
            autoSignInAttempted = true
            _uiState.update {
                it.copy(
                    authState = firebaseAuth.currentUser!!.toAuthenticatedState(),
                    isLoading = false,
                )
            }
            return
        }
        if (autoSignInAttempted) {
            _uiState.update {
                if (it.authState is LoginAuthState.Checking) {
                    it.copy(authState = LoginAuthState.Unauthenticated)
                } else {
                    it
                }
            }
            return
        }
        autoSignInAttempted = true

        val clientId = resolveDefaultWebClientId(context)
        if (clientId == null) {
            _uiState.update { it.copy(authState = LoginAuthState.Unauthenticated) }
            return
        }

        val credentialManager = CredentialManager.create(context)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        viewModelScope.launch {
            try {
                val response = credentialManager.getCredential(context, request)
                val cred = response.credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val idToken = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    firebaseAuth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
                } else {
                    _uiState.update { it.copy(authState = LoginAuthState.Unauthenticated) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: NoCredentialException) {
                _uiState.update { it.copy(authState = LoginAuthState.Unauthenticated) }
            } catch (e: Exception) {
                Log.d(TAG, "Silent auto sign-in unavailable: ${e.message}")
                _uiState.update { it.copy(authState = LoginAuthState.Unauthenticated) }
            }
        }
    }

    /**
     * Interactive Google Sign-In flow using GetSignInWithGoogleOption exclusively (one option per request).
     */
    fun signInWithGoogle(activity: Activity) {
        if (_uiState.value.isLoading) return
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            _uiState.update { it.copy(authState = LOCAL_SELF_HOSTED_USER, isLoading = false, errorMessage = null) }
            return
        }

        val clientId = resolveDefaultWebClientId(activity)
        if (clientId == null) {
            _uiState.update {
                it.copy(
                    authState = LoginAuthState.Unauthenticated,
                    isLoading = false,
                    errorMessage = "Google Sign-In configuration missing: add app/google-services.json with a Web OAuth client.",
                )
            }
            return
        }

        val credentialManager = CredentialManager.create(activity)
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        _uiState.update { it.copy(isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            try {
                val response = credentialManager.getCredential(activity, request)
                val cred = response.credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val idToken = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    firebaseAuth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
                } else {
                    _uiState.update {
                        it.copy(
                            authState = LoginAuthState.Unauthenticated,
                            isLoading = false,
                            errorMessage = "Unexpected Google credential type received.",
                        )
                    }
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        authState = LoginAuthState.Unauthenticated,
                        isLoading = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Google Sign-In failed", e)
                _uiState.update {
                    it.copy(
                        authState = LoginAuthState.Unauthenticated,
                        isLoading = false,
                        errorMessage = e.localizedMessage ?: "Google Sign-In failed. Please try again.",
                    )
                }
            }
        }
    }

    /**
     * Disconnects active RDP session, clears Credential Manager state, and signs out of Firebase Auth
     * inside NonCancellable so UI unmount does not interrupt teardown.
     */
    fun signOut(context: Context) {
        val appContext = context.applicationContext
        val credentialManager = CredentialManager.create(appContext)
        viewModelScope.launch {
            withContext(NonCancellable) {
                repository.disconnectSession()
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to clear credential state: ${e.message}")
                } finally {
                    autoSignInAttempted = true
                    auth?.signOut()
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        auth?.removeAuthStateListener(authStateListener)
    }

    private fun FirebaseUser.toAuthenticatedState(): LoginAuthState.Authenticated =
        LoginAuthState.Authenticated(
            uid = uid,
            displayName = displayName?.takeIf { it.isNotBlank() }
                ?: email?.substringBefore("@")
                ?: "Operator",
            email = email.orEmpty(),
            photoUrl = photoUrl?.toString(),
        )

    private companion object {
        const val TAG = "Auth"
        val LOCAL_SELF_HOSTED_USER = LoginAuthState.Authenticated(
            uid = "local_operator",
            displayName = "Operator",
            email = "Self-hosted mode",
            photoUrl = null,
        )
    }
}
