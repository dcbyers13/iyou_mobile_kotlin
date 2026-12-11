package me.iyou.mobile.core.crypto

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.state.GraceWindowDuration

/**
 * Thread-safe manager governing the biometric grace window and volatile memory custody.
 *
 * Security Invariants:
 * - Enforces configurable grace window (`0m` immediate lock, `5m`, or `15m`).
 * - Zeroes and purges the in-memory root seed immediately on timer expiry or manual panic lock.
 * - On application background transition (`ON_STOP`), the seed is zeroized immediately when
 *   the grace window is `IMMEDIATE`, step-up lock is active, or the window has expired;
 *   otherwise (`5m`/`15m`, not step-up, unexpired) the unlocked session is retained so
 *   foreground return within the window needs no re-authentication.
 */
class EnclaveSessionManager(
    defaultGraceWindow: GraceWindowDuration = GraceWindowDuration.IMMEDIATE
) {
    private val mutex = Mutex()
    private var inMemorySeed: SecureSeedBuffer? = null
    private var graceWindow: GraceWindowDuration = defaultGraceWindow
    private var lastUnlockedAtEpochMs: Long? = null
    private var isStepUpLockActive: Boolean = false

    suspend fun setStepUpLockActive(active: Boolean) = mutex.withLock {
        isStepUpLockActive = active
    }

    suspend fun isStepUpActive(): Boolean = mutex.withLock {
        isStepUpLockActive
    }

    suspend fun lock() = lockImmediately()

    suspend fun setGraceWindow(duration: GraceWindowDuration) = mutex.withLock {
        graceWindow = duration
    }

    suspend fun currentGraceWindow(): GraceWindowDuration = mutex.withLock {
        graceWindow
    }

    suspend fun isUnlocked(referenceEpochMs: Long = System.currentTimeMillis()): Boolean = mutex.withLock {
        val seed = inMemorySeed ?: return@withLock false
        if (!seed.isValid) return@withLock false
        val lastUnlocked = lastUnlockedAtEpochMs ?: return@withLock false

        val elapsedSeconds = (referenceEpochMs - lastUnlocked) / 1000.0
        val maxAllowedSeconds = if (graceWindow == GraceWindowDuration.IMMEDIATE) 1.0 else graceWindow.seconds.toDouble()
        elapsedSeconds in 0.0..maxAllowedSeconds
    }

    suspend fun unlock(
        seedStore: SeedStore,
        authenticator: BiometricAuthenticator,
        reason: String = "Unlock iyou Sovereign Pocket Enclave"
    ) = mutex.withLock {
        if (!seedStore.enforcesHardwareBiometrics) {
            val authSuccess = authenticator.authenticate(reason)
            if (!authSuccess) {
                throw EnclaveError.BiometricFailed("Biometric authentication rejected")
            }
        }

        val seed = seedStore.loadSeed(reason) ?: throw EnclaveError.SeedNotFound

        inMemorySeed?.wipe()
        inMemorySeed = seed
        isStepUpLockActive = false
        lastUnlockedAtEpochMs = System.currentTimeMillis()
    }

    suspend fun unlockWithPassphrase(
        passphrase: String,
        seedStore: SeedStore,
        authenticator: BiometricAuthenticator,
        cryptoBridge: DidRustBridge,
        reason: String = "Unlock iyou Sovereign Pocket Enclave"
    ) = mutex.withLock {
        val mode = seedStore.getUnlockMode()

        if (mode == EnclaveUnlockMode.BIOMETRIC_PLUS_PASSPHRASE) {
            if (!seedStore.enforcesHardwareBiometrics) {
                val authSuccess = authenticator.authenticate(reason)
                if (!authSuccess) {
                    throw EnclaveError.BiometricFailed("Biometric authentication rejected")
                }
            }
            val wrappedJson = seedStore.loadWrappedPayload(reason) ?: throw EnclaveError.SeedNotFound
            val seedBytes = cryptoBridge.unwrapSeedWithPassphrase(wrappedJson, passphrase)
            upgradeEnvelopeIfLegacy(seedBytes, wrappedJson, passphrase, seedStore, cryptoBridge, reason)
            val buffer = SecureSeedBuffer(seedBytes)
            inMemorySeed?.wipe()
            inMemorySeed = buffer
            isStepUpLockActive = false
            lastUnlockedAtEpochMs = System.currentTimeMillis()
        } else if (mode == EnclaveUnlockMode.PASSPHRASE_ONLY) {
            val wrappedJson = seedStore.loadWrappedPayload(reason) ?: throw EnclaveError.SeedNotFound
            val seedBytes = cryptoBridge.unwrapSeedWithPassphrase(wrappedJson, passphrase)
            upgradeEnvelopeIfLegacy(seedBytes, wrappedJson, passphrase, seedStore, cryptoBridge, reason)
            val buffer = SecureSeedBuffer(seedBytes)
            inMemorySeed?.wipe()
            inMemorySeed = buffer
            isStepUpLockActive = false
            lastUnlockedAtEpochMs = System.currentTimeMillis()
        } else {
            // BIOMETRIC_ONLY
            if (!seedStore.enforcesHardwareBiometrics) {
                val authSuccess = authenticator.authenticate(reason)
                if (!authSuccess) {
                    throw EnclaveError.BiometricFailed("Biometric authentication rejected")
                }
            }
            val seed = seedStore.loadSeed(reason) ?: throw EnclaveError.SeedNotFound
            inMemorySeed?.wipe()
            inMemorySeed = seed
            isStepUpLockActive = false
            lastUnlockedAtEpochMs = System.currentTimeMillis()
        }
    }

    suspend fun switchUnlockMode(
        newMode: EnclaveUnlockMode,
        currentPassphrase: String?,
        newPassphrase: String?,
        seedStore: SeedStore,
        cryptoBridge: DidRustBridge,
        authenticator: BiometricAuthenticator
    ) = mutex.withLock {
        val currentMode = seedStore.getUnlockMode()
        if (currentMode == newMode) return@withLock

        val seedBuffer: SecureSeedBuffer = if (isUnlockedInternal()) {
            inMemorySeed!!
        } else {
            if (currentMode.requiresPassphrase) {
                if (currentPassphrase.isNullOrEmpty()) {
                    throw EnclaveError.CryptoBridgeFailed("Current passphrase required to switch unlock modes")
                }
                val wrapped = seedStore.loadWrappedPayload("Switch unlock mode") ?: throw EnclaveError.SeedNotFound
                val raw = cryptoBridge.unwrapSeedWithPassphrase(wrapped, currentPassphrase)
                SecureSeedBuffer(raw)
            } else {
                val seed = seedStore.loadSeed("Switch unlock mode") ?: throw EnclaveError.SeedNotFound
                seed
            }
        }

        val seedBytes = seedBuffer.copyBytes()
        var wrappedJson: String? = null
        if (newMode.requiresPassphrase) {
            if (newPassphrase.isNullOrBlank() || newPassphrase.trim().length < 6) {
                throw EnclaveError.CryptoBridgeFailed("New PIN/passphrase must be at least 6 characters")
            }
            wrappedJson = cryptoBridge.wrapSeedWithPassphrase(seedBytes, newPassphrase.trim())
        }

        seedStore.saveSeed(seedBuffer, newMode, wrappedJson)
        seedStore.setUnlockMode(newMode)

        inMemorySeed?.wipe()
        inMemorySeed = SecureSeedBuffer(seedBytes)
        lastUnlockedAtEpochMs = System.currentTimeMillis()
    }

    suspend fun storeSeed(
        seed: SecureSeedBuffer,
        seedStore: SeedStore
    ) = mutex.withLock {
        seedStore.saveSeed(seed)
        inMemorySeed?.wipe()
        inMemorySeed = seed
        isStepUpLockActive = false
        lastUnlockedAtEpochMs = System.currentTimeMillis()
    }

    suspend fun getUnlockedSeed(referenceEpochMs: Long = System.currentTimeMillis()): SecureSeedBuffer = mutex.withLock {
        val seed = inMemorySeed ?: throw EnclaveError.SessionLocked
        if (!seed.isValid) {
            inMemorySeed = null
            lastUnlockedAtEpochMs = null
            throw EnclaveError.SessionLocked
        }

        val lastUnlocked = lastUnlockedAtEpochMs ?: throw EnclaveError.SessionLocked
        val elapsedSeconds = (referenceEpochMs - lastUnlocked) / 1000.0
        val maxAllowedSeconds = if (graceWindow == GraceWindowDuration.IMMEDIATE) 1.0 else graceWindow.seconds.toDouble()

        if (elapsedSeconds < 0.0 || elapsedSeconds > maxAllowedSeconds) {
            seed.wipe()
            inMemorySeed = null
            lastUnlockedAtEpochMs = null
            throw EnclaveError.SessionLocked
        }

        return@withLock seed
    }

    suspend fun lockImmediately() = mutex.withLock {
        inMemorySeed?.wipe()
        inMemorySeed = null
        lastUnlockedAtEpochMs = null
    }

    /**
     * Background (`ON_STOP`) custody decision.
     *
     * @return `true` when the unlocked session is retained in memory: a non-immediate
     * grace window (`5m`/`15m`) that has not yet expired and step-up lock is inactive.
     * The original unlock timestamp is kept, so expiry still fires at
     * `lastUnlocked + graceWindow` even across background/foreground cycles.
     * In every other case (immediate window, step-up active, expired, no seed) the
     * seed is zeroized immediately and `false` is returned.
     */
    suspend fun purgeOnBackground(referenceEpochMs: Long = System.currentTimeMillis()): Boolean = mutex.withLock {
        val seed = inMemorySeed ?: return@withLock false
        val lastUnlocked = lastUnlockedAtEpochMs
        val retained = !isStepUpLockActive &&
            graceWindow != GraceWindowDuration.IMMEDIATE &&
            seed.isValid &&
            lastUnlocked != null &&
            ((referenceEpochMs - lastUnlocked) / 1000.0) in 0.0..graceWindow.seconds.toDouble()
        if (!retained) {
            seed.wipe()
            inMemorySeed = null
            lastUnlockedAtEpochMs = null
        }
        retained
    }

    private fun isUnlockedInternal(): Boolean {
        val seed = inMemorySeed ?: return false
        if (!seed.isValid) return false
        val lastUnlocked = lastUnlockedAtEpochMs ?: return false
        val elapsedSeconds = (System.currentTimeMillis() - lastUnlocked) / 1000.0
        val maxAllowedSeconds = if (graceWindow == GraceWindowDuration.IMMEDIATE) 1.0 else graceWindow.seconds.toDouble()
        return elapsedSeconds in 0.0..maxAllowedSeconds
    }

    private suspend fun upgradeEnvelopeIfLegacy(
        seedBytes: ByteArray,
        wrappedJson: String,
        passphrase: String,
        seedStore: SeedStore,
        cryptoBridge: DidRustBridge,
        reason: String
    ) {
        try {
            val isLegacyV1 = wrappedJson.contains("\"ver\": 1") ||
                    wrappedJson.contains("\"ver\":1") ||
                    (!wrappedJson.contains("\"ver\": 2") && !wrappedJson.contains("\"ver\":2"))
            if (isLegacyV1) {
                val upgradedJson = cryptoBridge.wrapSeedWithPassphrase(seedBytes, passphrase)
                seedStore.storeWrappedPayload(upgradedJson, reason)
            }
        } catch (_: Throwable) {
            // Non-fatal if upgrade fails; seedBytes is still safely unwrapped
        }
    }
}
