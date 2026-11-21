package me.iyou.mobile.core.domain.models

import kotlinx.serialization.Serializable

/**
 * Security gate configuration for unlocking the local enclave.
 */
@Serializable
enum class EnclaveUnlockMode(val displayName: String) {
    /**
     * Default: raw 32-byte seed sealed in hardware keystore with biometric authentication required.
     */
    BIOMETRIC_ONLY("Biometric Only"),

    /**
     * Biometrics bypassed: wrapped envelope stored in hardware keystore, requires local 6+ character PIN/passphrase.
     */
    PASSPHRASE_ONLY("PIN / Passphrase Only"),

    /**
     * 2-Factor Gate: wrapped envelope stored in hardware keystore requiring biometric authentication first and PIN/passphrase second.
     */
    BIOMETRIC_PLUS_PASSPHRASE("Biometric + PIN");

    val requiresBiometrics: Boolean
        get() = this == BIOMETRIC_ONLY || this == BIOMETRIC_PLUS_PASSPHRASE

    val requiresPassphrase: Boolean
        get() = this == PASSPHRASE_ONLY || this == BIOMETRIC_PLUS_PASSPHRASE
}
