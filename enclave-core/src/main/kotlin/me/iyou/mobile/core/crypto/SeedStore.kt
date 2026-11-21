package me.iyou.mobile.core.crypto

import me.iyou.mobile.core.domain.models.EnclaveUnlockMode

/**
 * Platform-agnostic storage contract for the 32-byte Ed25519 root seed.
 *
 * On Android: Implemented via Android Keystore system (`AES-256-GCM` with StrongBox and TEE fallback).
 */
interface SeedStore {
    val enforcesHardwareBiometrics: Boolean get() = false

    suspend fun saveSeed(seed: SecureSeedBuffer)
    suspend fun saveSeed(seed: SecureSeedBuffer, mode: EnclaveUnlockMode, wrappedJson: String?) {
        saveSeed(seed)
    }
    suspend fun loadSeed(promptReason: String = "Unlock iyou Sovereign Pocket Enclave"): SecureSeedBuffer?
    suspend fun loadWrappedPayload(promptReason: String = "Unlock iyou Sovereign Pocket Enclave"): String? = null
    suspend fun storeWrappedPayload(wrappedJson: String, promptReason: String = "Update wrapped seed payload") {}
    suspend fun deleteSeed()
    suspend fun hasSeed(): Boolean
    suspend fun hasStoredSeed(): Boolean = hasSeed()
    suspend fun getUnlockMode(): EnclaveUnlockMode = EnclaveUnlockMode.BIOMETRIC_ONLY
    suspend fun setUnlockMode(mode: EnclaveUnlockMode) {}
}

/**
 * In-memory seed store for headless testing without hardware keystore.
 */
class InMemorySeedStore : SeedStore {
    private var storedSeed: ByteArray? = null
    private var wrappedPayload: String? = null
    private var unlockMode: EnclaveUnlockMode = EnclaveUnlockMode.BIOMETRIC_ONLY

    override val enforcesHardwareBiometrics: Boolean = false

    override suspend fun saveSeed(seed: SecureSeedBuffer) {
        storedSeed = seed.copyBytes()
        wrappedPayload = null
    }

    override suspend fun saveSeed(seed: SecureSeedBuffer, mode: EnclaveUnlockMode, wrappedJson: String?) {
        storedSeed = seed.copyBytes()
        wrappedPayload = wrappedJson
        unlockMode = mode
    }

    override suspend fun loadSeed(promptReason: String): SecureSeedBuffer? {
        return storedSeed?.let { SecureSeedBuffer(it) }
    }

    override suspend fun loadWrappedPayload(promptReason: String): String? {
        return wrappedPayload
    }

    override suspend fun storeWrappedPayload(wrappedJson: String, promptReason: String) {
        wrappedPayload = wrappedJson
    }

    override suspend fun deleteSeed() {
        storedSeed?.let { java.util.Arrays.fill(it, 0.toByte()) }
        storedSeed = null
        wrappedPayload = null
    }

    override suspend fun hasSeed(): Boolean = storedSeed != null

    override suspend fun getUnlockMode(): EnclaveUnlockMode = unlockMode

    override suspend fun setUnlockMode(mode: EnclaveUnlockMode) {
        unlockMode = mode
    }
}
