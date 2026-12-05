package com.example.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.data.EnvoRepository
import com.example.data.local.ConnectionSettingsDataStore
import com.example.data.local.EnvoDatabase
import com.example.security.SecureCredentialStore
import com.example.ui.viewmodel.AuthViewModel
import com.example.ui.viewmodel.ConsoleViewModel
import com.example.ui.viewmodel.LoginViewModel
import com.example.ui.viewmodel.SessionsViewModel
import com.example.ui.viewmodel.SetupViewModel

/**
 * Clean constructor-injection container surviving configuration changes at Application scope.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val credentialStore = SecureCredentialStore(appContext)
    val connectionSettingsDataStore = ConnectionSettingsDataStore(appContext)
    val database = EnvoDatabase.build(appContext)
    val repository = EnvoRepository(appContext, credentialStore, connectionSettingsDataStore, database.envoDao())

    val viewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return when {
                modelClass.isAssignableFrom(LoginViewModel::class.java) -> LoginViewModel(credentialStore, repository) as T
                modelClass.isAssignableFrom(AuthViewModel::class.java) -> AuthViewModel(credentialStore, repository) as T
                modelClass.isAssignableFrom(SetupViewModel::class.java) -> SetupViewModel(repository, credentialStore) as T
                modelClass.isAssignableFrom(SessionsViewModel::class.java) -> SessionsViewModel(repository) as T
                modelClass.isAssignableFrom(ConsoleViewModel::class.java) -> ConsoleViewModel(appContext, repository) as T
                else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
