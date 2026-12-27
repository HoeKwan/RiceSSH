package com.rice.ssh.ui.security

import com.rice.ssh.R

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** Allowed authenticator class for app unlock: strong biometrics only. */
val BIOMETRIC_AUTHENTICATORS: Int = BiometricManager.Authenticators.BIOMETRIC_STRONG

/** Returns true when strong biometric authentication is currently enrolled and available. */
fun canUseBiometric(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(BIOMETRIC_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

/**
 * Maps biometric error codes to localized messages.
 *
 * Returns null for user cancellation, negative-button use, or system cancellation so callers
 * can switch to credential entry without showing an error.
 */
fun biometricErrorMessage(context: Context, errorCode: Int): String? = when (errorCode) {
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_CANCELED -> null
    BiometricPrompt.ERROR_LOCKOUT -> context.getString(R.string.bio_lockout)
    BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> context.getString(R.string.bio_lockout_permanent)
    BiometricPrompt.ERROR_NO_BIOMETRICS -> context.getString(R.string.bio_no_biometrics)
    BiometricPrompt.ERROR_HW_UNAVAILABLE,
    BiometricPrompt.ERROR_HW_NOT_PRESENT -> context.getString(R.string.bio_unavailable)
    else -> context.getString(R.string.bio_failed)
}

@Composable
/** Composable state that refreshes biometric availability whenever the host resumes. */
fun rememberBiometricAvailability(): Boolean {
    val context = LocalContext.current
    var available by remember { mutableStateOf(canUseBiometric(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { available = canUseBiometric(context) }
    return available
}

/** Thin wrapper around [BiometricPrompt] that builds a strong-biometric prompt. */
class BiometricPrompter internal constructor(private val prompt: BiometricPrompt) {
    /** Shows the system biometric prompt, returning false only if it could not be launched. */
    fun authenticate(title: String, subtitle: String, negativeText: String): Boolean = runCatching {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BIOMETRIC_AUTHENTICATORS)
            .setNegativeButtonText(negativeText)
            .setConfirmationRequired(false)
            .build()
        prompt.authenticate(info)
    }.isSuccess
}

/**
 * Creates and remembers a [BiometricPrompter] bound to the hosting [FragmentActivity].
 *
 * Returns null when no fragment activity is available. Callbacks always invoke the latest
 * success and error lambdas supplied to the composable.
 */
@Composable
fun rememberBiometricPrompter(
    onSuccess: () -> Unit,
    onError: (errorCode: Int, errString: CharSequence) -> Unit,
): BiometricPrompter? {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() } ?: return null
    val latestSuccess by rememberUpdatedState(onSuccess)
    val latestError by rememberUpdatedState(onError)
    val prompt = remember(activity) {
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    latestSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    latestError(errorCode, errString)
                }
            },
        )
    }
    return remember(prompt) { BiometricPrompter(prompt) }
}

/** Walks the context wrapper chain to locate the hosting fragment activity. */
private fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return null
}
