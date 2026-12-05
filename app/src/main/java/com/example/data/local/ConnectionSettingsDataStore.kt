package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import com.example.security.SecureCredentialStore
import com.example.security.ServerConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.connectionSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "envo_connection_settings",
)

/**
 * Jetpack Preferences DataStore repository that persists the RDP server connection URL
 * and Android Keystore AES-256-GCM encrypted Bearer authentication token across app restarts.
 */
class ConnectionSettingsDataStore internal constructor(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.connectionSettingsDataStore)

    private val safePreferencesFlow: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) {
            emit(emptyPreferences())
        } else {
            throw exception
        }
    }

    val connectionSettingsFlow: Flow<ServerConfig> = safePreferencesFlow.map { prefs ->
        val serverUrl = prefs[KEY_SERVER_URL].orEmpty()
        val encryptedToken = prefs[KEY_AUTH_TOKEN_ENC].orEmpty()
        val authToken = if (encryptedToken.isNotBlank()) decrypt(encryptedToken) else ""
        ServerConfig(
            serverUrl = serverUrl,
            authToken = authToken,
            allowDebugCleartext = BuildConfig.DEBUG && (prefs[KEY_DEBUG_CLEARTEXT] ?: false),
            biometricLockEnabled = prefs[KEY_BIOMETRIC_LOCK] ?: false,
            lastSessionId = prefs[KEY_LAST_SESSION].orEmpty(),
            activeProfileId = prefs[KEY_ACTIVE_PROFILE].orEmpty(),
        )
    }

    val serverUrlFlow: Flow<String> = connectionSettingsFlow.map { it.serverUrl }

    val authTokenFlow: Flow<String> = connectionSettingsFlow.map { it.authToken }

    suspend fun getConnectionSettings(): ServerConfig = connectionSettingsFlow.first()

    suspend fun saveConnection(serverUrl: String, authToken: String) {
        val normalizedUrl = SecureCredentialStore.normalizeUrl(serverUrl)
        val trimmedToken = authToken.trim()
        val encryptedToken = if (trimmedToken.isNotBlank()) encrypt(trimmedToken) else ""
        dataStore.edit { prefs ->
            prefs[KEY_SERVER_URL] = normalizedUrl
            prefs[KEY_AUTH_TOKEN_ENC] = encryptedToken
        }
    }

    suspend fun saveConfig(config: ServerConfig) {
        val normalizedUrl = SecureCredentialStore.normalizeUrl(config.serverUrl)
        val trimmedToken = config.authToken.trim()
        val encryptedToken = if (trimmedToken.isNotBlank()) encrypt(trimmedToken) else ""
        dataStore.edit { prefs ->
            prefs[KEY_SERVER_URL] = normalizedUrl
            prefs[KEY_AUTH_TOKEN_ENC] = encryptedToken
            prefs[KEY_DEBUG_CLEARTEXT] = BuildConfig.DEBUG && config.allowDebugCleartext
            prefs[KEY_BIOMETRIC_LOCK] = config.biometricLockEnabled
            prefs[KEY_LAST_SESSION] = config.lastSessionId
            prefs[KEY_ACTIVE_PROFILE] = config.activeProfileId
        }
    }

    suspend fun updateLastSession(sessionId: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_SESSION] = sessionId
        }
    }

    suspend fun clearCredentials() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SERVER_URL)
            prefs.remove(KEY_AUTH_TOKEN_ENC)
            prefs.remove(KEY_ACTIVE_PROFILE)
        }
    }

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        } catch (_: Throwable) {
            null
        }
    }

    private fun encrypt(plaintext: String): String {
        val key = getOrCreateKey() ?: return FALLBACK_PREFIX + Base64.encodeToString(
            plaintext.toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP,
        )
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            GCM_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Throwable) {
            FALLBACK_PREFIX + Base64.encodeToString(
                plaintext.toByteArray(StandardCharsets.UTF_8),
                Base64.NO_WRAP,
            )
        }
    }

    private fun decrypt(stored: String): String {
        return try {
            when {
                stored.startsWith(GCM_PREFIX) -> {
                    val key = getOrCreateKey() ?: return ""
                    val raw = Base64.decode(stored.removePrefix(GCM_PREFIX), Base64.NO_WRAP)
                    if (raw.size <= GCM_IV_LENGTH) return ""
                    val iv = raw.copyOfRange(0, GCM_IV_LENGTH)
                    val ciphertext = raw.copyOfRange(GCM_IV_LENGTH, raw.size)
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                    String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
                }
                stored.startsWith(FALLBACK_PREFIX) -> {
                    String(
                        Base64.decode(stored.removePrefix(FALLBACK_PREFIX), Base64.NO_WRAP),
                        StandardCharsets.UTF_8,
                    )
                }
                else -> ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "envo_datastore_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_PREFIX = "gcm:"
        private const val FALLBACK_PREFIX = "b64:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128

        private val KEY_SERVER_URL = stringPreferencesKey("server_url")
        private val KEY_AUTH_TOKEN_ENC = stringPreferencesKey("auth_token_enc")
        private val KEY_DEBUG_CLEARTEXT = booleanPreferencesKey("debug_cleartext")
        private val KEY_BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        private val KEY_LAST_SESSION = stringPreferencesKey("last_session")
        private val KEY_ACTIVE_PROFILE = stringPreferencesKey("active_profile")
    }
}
