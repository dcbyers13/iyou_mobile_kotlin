package me.iyou.mobile.crypto

import android.os.Handler
import android.os.Looper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import me.iyou.mobile.core.crypto.BiometricAuthenticator
import me.iyou.mobile.core.crypto.BiometryKind
import me.iyou.mobile.core.domain.models.EnclaveError
import kotlin.coroutines.resume

/**
 * Android BiometricPrompt integration.
 *
 * [biometryKind] reports FINGERPRINT when a STRONG biometric authenticator is
 * enrolled (the dominant Android strong sensor; AndroidX exposes no public
 * per-type sensor enumeration, so face/iris-class WEAK sensors report NONE
 * and UI copy stays hardware-agnostic "with Biometrics").
 */
class AndroidBiometricAuthenticator(
    private val activityProvider: () -> FragmentActivity?
) : BiometricAuthenticator {

    override val biometryKind: BiometryKind
        get() = try {
            val activity = activityProvider() ?: return BiometryKind.NONE
            val manager = BiometricManager.from(activity)
            val strongAvailable = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
            if (strongAvailable) BiometryKind.FINGERPRINT else BiometryKind.NONE
        } catch (_: Exception) {
            BiometryKind.NONE
        }

    override suspend fun authenticate(reason: String): Boolean = suspendCancellableCoroutine { continuation ->
        val activity = activityProvider()
        if (activity == null) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }

        val executor = androidx.core.content.ContextCompat.getMainExecutor(activity)
        val biometricPrompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    if (continuation.isActive) {
                        continuation.resume(true)
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (continuation.isActive) {
                        continuation.resume(false)
                    }
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    // Fingerprint not recognized, prompt remains open for another try
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(reason)
            .setSubtitle("Authenticate to access Sovereign Pocket Enclave")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()

        biometricPrompt.authenticate(promptInfo)

        continuation.invokeOnCancellation {
            biometricPrompt.cancelAuthentication()
        }
    }
}
