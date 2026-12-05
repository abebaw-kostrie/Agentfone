package com.example.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

sealed class BiometricAvailability {
    data object Available : BiometricAvailability()
    data class Unavailable(val reason: String) : BiometricAvailability()
}

/**
 * Native Android BiometricPrompt helper supporting Strong + Weak biometrics (fingerprint,
 * face unlock) and Device Credential (PIN / Pattern / Password) fallback across API 28-36.
 */
object BiometricUnlockHelper {

    private fun Context.findActivityOrSelf(): Context {
        var cur: Context = this
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return this
    }

    fun checkAvailability(context: Context): BiometricAvailability {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return BiometricAvailability.Unavailable("Biometric lock requires Android 9 or newer.")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = context.getSystemService(BiometricManager::class.java)
                ?: return BiometricAvailability.Unavailable("Biometric service is not available on this device.")
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
            return when (bm.canAuthenticate(authenticators)) {
                BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.Available
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                    BiometricAvailability.Unavailable("No fingerprint, face unlock, or screen lock is set up. Enable one in Android Settings first.")
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                    BiometricAvailability.Unavailable("No biometric or screen-lock security is configured on this device.")
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                    BiometricAvailability.Unavailable("Biometric sensor is temporarily unavailable. Try again in a moment.")
                else ->
                    BiometricAvailability.Unavailable("Biometric authentication is not ready on this device.")
            }
        }
        val km = context.getSystemService(KeyguardManager::class.java)
        return if (km != null && km.isDeviceSecure) {
            BiometricAvailability.Available
        } else {
            BiometricAvailability.Unavailable("Set up a fingerprint or screen lock in Android Settings first.")
        }
    }

    fun isBiometricSupported(context: Context): Boolean =
        checkAvailability(context) is BiometricAvailability.Available

    fun authenticate(
        context: Context,
        title: String = "Unlock Agentfone",
        subtitle: String = "Verify with fingerprint, face, or device PIN",
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onSuccess()
            return
        }

        val availability = checkAvailability(context)
        if (availability is BiometricAvailability.Unavailable) {
            onError(availability.reason)
            return
        }

        val hostContext = context.findActivityOrSelf()
        val executor = ContextCompat.getMainExecutor(hostContext)
        val cancellationSignal = CancellationSignal()

        try {
            val builder = BiometricPrompt.Builder(hostContext)
                .setTitle(title)
                .setSubtitle(subtitle)

            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                    )
                }
                Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> {
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                }
                else -> {
                    builder.setNegativeButton("Cancel", executor) { _, _ ->
                        onError("Authentication cancelled.")
                    }
                }
            }

            val prompt = builder.build()
            prompt.authenticate(
                cancellationSignal,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        val msg = when (errorCode) {
                            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                            BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                            -> "Unlock cancelled. Tap below to try again."
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
                            -> "Too many attempts. Wait a moment or use your device PIN."
                            else -> errString?.toString()?.takeIf { it.isNotBlank() }
                                ?: "Biometric authentication failed."
                        }
                        onError(msg)
                    }

                    override fun onAuthenticationFailed() {
                        // System prompt remains open so user can retry immediately.
                    }
                },
            )
        } catch (t: Throwable) {
            onError(t.message ?: "Unable to start biometric prompt.")
        }
    }
}
