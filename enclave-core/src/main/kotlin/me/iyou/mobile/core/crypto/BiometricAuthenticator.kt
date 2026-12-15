package me.iyou.mobile.core.crypto

/**
 * Hardware biometry capability reported by the host platform
 * (`BiometricManager` authenticator types on Android, `LAContext.biometryType`
 * on iOS). UI copy stays hardware-agnostic ("with Biometrics"); this metadata
 * exists for capability reporting and test parity.
 */
enum class BiometryKind(val displayName: String, val iconName: String) {
    FINGERPRINT("Fingerprint", "fingerprint"),
    FACE("Face", "face"),
    IRIS("Iris", "iris"),
    NONE("Biometrics", "shield");

    companion object {
        fun fromWireValue(value: String?): BiometryKind = when (value?.lowercase()) {
            "fingerprint", "touchid", "touch_id" -> FINGERPRINT
            "face", "faceid", "face_id" -> FACE
            "iris", "opticid", "optic_id" -> IRIS
            else -> NONE
        }
    }
}

/**
 * Abstraction for local biometric authentication (BiometricPrompt on Android / LAContext on iOS).
 */
interface BiometricAuthenticator {
    /** Hardware biometry available on this device; [BiometryKind.NONE] when unknown/unavailable. */
    val biometryKind: BiometryKind get() = BiometryKind.NONE

    suspend fun authenticate(reason: String = "Unlock iyou Sovereign Pocket Enclave"): Boolean
}

/** Display name for the authenticator's [BiometryKind] (e.g. `"Biometrics"` when unknown). */
val BiometricAuthenticator.biometryDisplayName: String get() = biometryKind.displayName

/** Icon token for the authenticator's [BiometryKind] (mapped to platform icons in the app layer). */
val BiometricAuthenticator.biometrySystemImage: String get() = biometryKind.iconName

/**
 * Deterministic mock authenticator for headless testing.
 */
class MockBiometricAuthenticator(
    var shouldSucceed: Boolean = true,
    override val biometryKind: BiometryKind = BiometryKind.NONE
) : BiometricAuthenticator {
    override suspend fun authenticate(reason: String): Boolean {
        return shouldSucceed
    }
}
