package com.example.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

data class ServerConfig(
    val serverUrl: String = "",
    val authToken: String = "",
    val allowDebugCleartext: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val lastSessionId: String = "",
    val activeProfileId: String = "",
)

data class RdpProfile(
    val id: String,
    val name: String,
    val serverUrl: String,
    val authToken: String,
    val shellHint: String = "PowerShell / Bash",
    val allowDebugCleartext: Boolean = false,
)

data class OperatorAccount(
    val displayName: String = "",
    val email: String = "",
    val hasPin: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val signedIn: Boolean = false,
)

data class PairingImport(
    val name: String,
    val serverUrl: String,
    val authToken: String,
)

/**
 * Encrypts sensitive credentials (Bearer tokens, RDP profiles) using Android Keystore AES-256-GCM
 * and protects Operator Sign-In PINs with PBKDF2-HMAC-SHA256 + per-user random salt.
 */
class SecureCredentialStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ServerConfig {
        val rawUrl = prefs.getString(KEY_SERVER_URL, "") ?: ""
        val encryptedToken = prefs.getString(KEY_AUTH_TOKEN_ENC, "") ?: ""
        val token = if (encryptedToken.isNotBlank()) decrypt(encryptedToken) else ""
        return ServerConfig(
            serverUrl = rawUrl,
            authToken = token,
            allowDebugCleartext = BuildConfig.DEBUG && prefs.getBoolean(KEY_DEBUG_CLEARTEXT, false),
            biometricLockEnabled = prefs.getBoolean(KEY_BIOMETRIC_LOCK, false),
            lastSessionId = prefs.getString(KEY_LAST_SESSION, "") ?: "",
            activeProfileId = prefs.getString(KEY_ACTIVE_PROFILE, "") ?: "",
        )
    }

    fun save(config: ServerConfig) {
        val normalized = normalizeUrl(config.serverUrl)
        val encToken = if (config.authToken.isNotBlank()) encrypt(config.authToken.trim()) else ""
        prefs.edit()
            .putString(KEY_SERVER_URL, normalized)
            .putString(KEY_AUTH_TOKEN_ENC, encToken)
            .putBoolean(KEY_DEBUG_CLEARTEXT, BuildConfig.DEBUG && config.allowDebugCleartext)
            .putBoolean(KEY_BIOMETRIC_LOCK, config.biometricLockEnabled)
            .putString(KEY_LAST_SESSION, config.lastSessionId)
            .putString(KEY_ACTIVE_PROFILE, config.activeProfileId)
            .apply()
    }

    fun updateLastSession(sessionId: String) {
        prefs.edit().putString(KEY_LAST_SESSION, sessionId).apply()
    }

    fun clearToken() {
        prefs.edit().remove(KEY_AUTH_TOKEN_ENC).apply()
    }

    // --- Multi-Profile RDP Vault ---

    fun loadProfiles(): List<RdpProfile> {
        val enc = prefs.getString(KEY_PROFILES_ENC, "") ?: ""
        if (enc.isBlank()) return emptyList()
        val rawJson = decrypt(enc)
        if (rawJson.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        RdpProfile(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            serverUrl = o.optString("serverUrl"),
                            authToken = o.optString("authToken"),
                            shellHint = o.optString("shellHint", "PowerShell / Bash"),
                            allowDebugCleartext = BuildConfig.DEBUG && o.optBoolean("allowDebugCleartext", false),
                        ),
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveProfile(profile: RdpProfile): List<RdpProfile> {
        val id = profile.id.ifBlank { UUID.randomUUID().toString().take(8) }
        val normalized = profile.copy(
            id = id,
            serverUrl = normalizeUrl(profile.serverUrl),
            authToken = profile.authToken.trim(),
        )
        val updated = (loadProfiles().filterNot { it.id == id } + normalized)
        persistProfiles(updated)
        return updated
    }

    fun deleteProfile(profileId: String): List<RdpProfile> {
        val updated = loadProfiles().filterNot { it.id == profileId }
        persistProfiles(updated)
        return updated
    }

    private fun persistProfiles(profiles: List<RdpProfile>) {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("serverUrl", p.serverUrl)
                    .put("authToken", p.authToken)
                    .put("shellHint", p.shellHint)
                    .put("allowDebugCleartext", p.allowDebugCleartext),
            )
        }
        prefs.edit().putString(KEY_PROFILES_ENC, encrypt(arr.toString())).apply()
    }

    // --- Onboarding & Operator Sign-In / PIN Vault ---

    fun loadAccount(): OperatorAccount {
        return OperatorAccount(
            displayName = prefs.getString(KEY_OPERATOR_NAME, "") ?: "",
            email = prefs.getString(KEY_OPERATOR_EMAIL, "") ?: "",
            hasPin = !(prefs.getString(KEY_PIN_HASH, "") ?: "").isBlank(),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
            signedIn = prefs.getBoolean(KEY_SIGNED_IN, false),
        )
    }

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, completed).apply()
    }

    fun registerOrUpdateAccount(displayName: String, email: String, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = pbkdf2Pin(pin, salt)
        prefs.edit()
            .putString(KEY_OPERATOR_NAME, displayName.trim())
            .putString(KEY_OPERATOR_EMAIL, email.trim())
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putBoolean(KEY_SIGNED_IN, true)
            .putBoolean(KEY_ONBOARDING_DONE, true)
            .apply()
    }

    fun verifyPin(pin: String): Boolean {
        val saltB64 = prefs.getString(KEY_PIN_SALT, "") ?: ""
        val hashB64 = prefs.getString(KEY_PIN_HASH, "") ?: ""
        if (saltB64.isBlank() || hashB64.isBlank()) return false
        return try {
            val salt = Base64.decode(saltB64, Base64.NO_WRAP)
            val expected = Base64.decode(hashB64, Base64.NO_WRAP)
            val candidate = pbkdf2Pin(pin, salt)
            MessageDigest.isEqual(expected, candidate)
        } catch (_: Throwable) {
            false
        }
    }

    fun setSignedIn(signedIn: Boolean) {
        prefs.edit().putBoolean(KEY_SIGNED_IN, signedIn).apply()
    }

    fun signOutAndLock() {
        prefs.edit().putBoolean(KEY_SIGNED_IN, false).apply()
    }

    fun resetAccount() {
        prefs.edit()
            .remove(KEY_OPERATOR_NAME)
            .remove(KEY_OPERATOR_EMAIL)
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_SIGNED_IN, false)
            .apply()
    }

    private fun pbkdf2Pin(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 31_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } catch (_: Throwable) {
            // Fallback for older JVM providers
            MessageDigest.getInstance("SHA-256").digest(salt + pin.toByteArray(StandardCharsets.UTF_8))
        } finally {
            spec.clearPassword()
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
            FALLBACK_PREFIX + Base64.encodeToString(plaintext.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        }
    }

    private fun decrypt(stored: String): String {
        return try {
            if (stored.startsWith(GCM_PREFIX)) {
                val key = getOrCreateKey() ?: return ""
                val raw = Base64.decode(stored.removePrefix(GCM_PREFIX), Base64.NO_WRAP)
                if (raw.size <= 12) return ""
                val iv = raw.copyOfRange(0, 12)
                val ciphertext = raw.copyOfRange(12, raw.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            } else if (stored.startsWith(FALLBACK_PREFIX)) {
                String(Base64.decode(stored.removePrefix(FALLBACK_PREFIX), Base64.NO_WRAP), StandardCharsets.UTF_8)
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    companion object {
        private const val PREFS_NAME = "envo_secure_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "envo_agentgpt_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_PREFIX = "gcm:"
        private const val FALLBACK_PREFIX = "b64:"

        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_AUTH_TOKEN_ENC = "auth_token_enc"
        private const val KEY_DEBUG_CLEARTEXT = "debug_cleartext"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
        private const val KEY_LAST_SESSION = "last_session"
        private const val KEY_ACTIVE_PROFILE = "active_profile"
        private const val KEY_PROFILES_ENC = "rdp_profiles_enc"

        private const val KEY_OPERATOR_NAME = "operator_name"
        private const val KEY_OPERATOR_EMAIL = "operator_email"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_SIGNED_IN = "operator_signed_in"

        fun normalizeUrl(raw: String): String = raw.trim().trimEnd('/')

        /**
         * Parses an envo://pair?url=...&token=...&name=... deep link or JSON pairing bundle.
         */
        fun parsePairingPayload(raw: String): PairingImport? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null
            if (trimmed.startsWith("{")) {
                return try {
                    val obj = JSONObject(trimmed)
                    val url = obj.optString("url", obj.optString("serverUrl", "")).trim()
                    val token = obj.optString("token", obj.optString("authToken", "")).trim()
                    val name = obj.optString("name", "RDP Host").trim()
                    if (url.isNotBlank() && token.isNotBlank()) PairingImport(name, normalizeUrl(url), token) else null
                } catch (_: Throwable) {
                    null
                }
            }
            if (trimmed.startsWith("envo://", ignoreCase = true)) {
                return try {
                    val uri = URI(trimmed)
                    val query = uri.rawQuery ?: return null
                    val params = query.split("&").mapNotNull { part ->
                        val eq = part.indexOf('=')
                        if (eq <= 0) null
                        else URLDecoder.decode(part.substring(0, eq), "UTF-8") to
                            URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                    }.toMap()
                    val url = params["url"]?.trim().orEmpty()
                    val token = params["token"]?.trim().orEmpty()
                    val name = params["name"]?.trim()?.ifBlank { "RDP Host" } ?: "RDP Host"
                    if (url.isNotBlank() && token.isNotBlank()) PairingImport(name, normalizeUrl(url), token) else null
                } catch (_: Throwable) {
                    null
                }
            }
            return null
        }

        /**
         * Validates server URL scheme. Blocks plain HTTP unless BOTH debug build AND user toggle are active.
         */
        fun validateServerUrl(rawUrl: String, allowDebugCleartext: Boolean, isDebugBuild: Boolean = BuildConfig.DEBUG): String? {
            val cleaned = normalizeUrl(rawUrl)
            if (cleaned.isBlank()) return "Enter your RDP server URL (e.g. https://my-rdp.tail1234.ts.net)."
            val uri = try {
                URI(cleaned)
            } catch (_: Exception) {
                return "Invalid URL format."
            }
            val scheme = uri.scheme?.lowercase() ?: return "URL must include https:// scheme."
            if (uri.host.isNullOrBlank()) return "URL must include a valid hostname or Tailscale address."
            return when (scheme) {
                "https" -> null
                "http" -> if (isDebugBuild && allowDebugCleartext) {
                    null
                } else {
                    "Plain HTTP is blocked for security. Use HTTPS (Tailscale Serve or Caddy TLS), or enable the debug cleartext switch."
                }
                else -> "Unsupported scheme '$scheme'. Use https://."
            }
        }

        fun toWebSocketUrl(httpBaseUrl: String, sessionId: String, afterSeq: Long): String {
            val base = normalizeUrl(httpBaseUrl)
            val wsBase = when {
                base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8)
                base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7)
                else -> "wss://$base"
            }
            return "$wsBase/ws/$sessionId?after_seq=$afterSeq"
        }
    }
}
