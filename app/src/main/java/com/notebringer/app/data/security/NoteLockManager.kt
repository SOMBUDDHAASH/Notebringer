package com.notebringer.app.data.security

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.inject.Inject
import javax.inject.Singleton

sealed interface NoteAuthOutcome {
    data object Success : NoteAuthOutcome
    data object Cancelled : NoteAuthOutcome
    data class Unavailable(val reason: String) : NoteAuthOutcome
    data class Error(val message: String) : NoteAuthOutcome
}

/**
 * Handles biometric and device-credential authentication cleanly across Android 8.0 (API 26)
 * through Android 15 (API 35) without calling unsupported API combinations per OS level.
 */
@Singleton
class NoteLockManager @Inject constructor(
    private val sessionStore: NoteLockSessionStore
) {

    fun isDeviceAuthenticationConfigured(context: Context): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bioStatus = BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            return bioStatus == BiometricManager.BIOMETRIC_SUCCESS || keyguard?.isDeviceSecure == true
        }
        return keyguard?.isDeviceSecure == true
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Unlock Private Note",
        subtitle: String = "Verify your identity to continue",
        launchLegacyCredentialIntent: ((Intent, (Boolean) -> Unit) -> Unit)? = null,
        onOutcome: (NoteAuthOutcome) -> Unit
    ) {
        val keyguard = activity.getSystemService(KeyguardManager::class.java)
        if (!isDeviceAuthenticationConfigured(activity)) {
            onOutcome(
                NoteAuthOutcome.Unavailable(
                    "Set up a screen lock (PIN, pattern, password, or biometrics) in device Settings first."
                )
            )
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            launchLegacyKeyguardConfirm(
                keyguard = keyguard,
                title = title,
                subtitle = subtitle,
                launchLegacyCredentialIntent = launchLegacyCredentialIntent,
                onOutcome = onOutcome
            )
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                sessionStore.clearExternalTransitionFlag()
                onOutcome(NoteAuthOutcome.Success)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
                    (errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS ||
                        errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT ||
                        errorCode == BiometricPrompt.ERROR_HW_UNAVAILABLE)
                ) {
                    launchLegacyKeyguardConfirm(
                        keyguard = keyguard,
                        title = title,
                        subtitle = subtitle,
                        launchLegacyCredentialIntent = launchLegacyCredentialIntent,
                        onOutcome = onOutcome
                    )
                    return
                }
                sessionStore.clearExternalTransitionFlag()
                if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                ) {
                    onOutcome(NoteAuthOutcome.Cancelled)
                } else {
                    onOutcome(NoteAuthOutcome.Error(errString.toString()))
                }
            }

            override fun onAuthenticationFailed() {
                // System prompt remains open and displays built-in retry feedback.
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo = buildPromptInfo(title, subtitle)
        sessionStore.markExternalTransition()
        prompt.authenticate(promptInfo)
    }

    private fun buildPromptInfo(title: String, subtitle: String): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            // API 28-29 throw IllegalArgumentException if BIOMETRIC_STRONG | DEVICE_CREDENTIAL are combined.
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        return builder.build()
    }

    private fun launchLegacyKeyguardConfirm(
        keyguard: KeyguardManager?,
        title: String,
        subtitle: String,
        launchLegacyCredentialIntent: ((Intent, (Boolean) -> Unit) -> Unit)?,
        onOutcome: (NoteAuthOutcome) -> Unit
    ) {
        @Suppress("DEPRECATION")
        val confirmIntent = keyguard?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (confirmIntent == null || launchLegacyCredentialIntent == null) {
            onOutcome(
                NoteAuthOutcome.Unavailable(
                    "Device credential confirmation is unavailable on this device."
                )
            )
            return
        }
        sessionStore.markExternalTransition()
        launchLegacyCredentialIntent(confirmIntent) { verified ->
            sessionStore.clearExternalTransitionFlag()
            onOutcome(if (verified) NoteAuthOutcome.Success else NoteAuthOutcome.Cancelled)
        }
    }
}
