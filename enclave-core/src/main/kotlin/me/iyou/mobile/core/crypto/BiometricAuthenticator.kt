package me.iyou.mobile.core.crypto

/**
 * Abstraction for local biometric authentication (BiometricPrompt on Android / LAContext on iOS).
 */
interface BiometricAuthenticator {
    suspend fun authenticate(reason: String = "Unlock iyou Sovereign Pocket Enclave"): Boolean
}

/**
 * Deterministic mock authenticator for headless testing.
 */
class MockBiometricAuthenticator(var shouldSucceed: Boolean = true) : BiometricAuthenticator {
    override suspend fun authenticate(reason: String): Boolean {
        return shouldSucceed
    }
}
