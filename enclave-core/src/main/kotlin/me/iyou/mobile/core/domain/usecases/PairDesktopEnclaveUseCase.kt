package me.iyou.mobile.core.domain.usecases

import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.crypto.SeedStore
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona

interface PairDesktopEnclaveUseCase {
    suspend fun execute(payloadUri: String, pin: String): Persona
}

class DefaultPairDesktopEnclaveUseCase(
    private val seedStore: SeedStore,
    private val cryptoBridge: DidRustBridge
) : PairDesktopEnclaveUseCase {

    override suspend fun execute(payloadUri: String, pin: String): Persona {
        val cleanUri = payloadUri.trim()
        if (cleanUri.isEmpty()) {
            throw EnclaveError.MissingPairingPayload
        }

        val cleanPin = pin.trim()
        if (cleanPin.isEmpty()) {
            throw EnclaveError.InvalidPairingPin
        }

        // 1. Decrypt 32-byte root seed via Rust UniFFI
        val seedBytes = cryptoBridge.decryptPairingPayload(cleanUri, cleanPin)
        if (seedBytes.size != 32) {
            throw EnclaveError.CryptoBridgeFailed("Decrypted seed buffer must be exactly 32 bytes")
        }

        // 2. Persist in hardware-backed storage
        val seedBuffer = SecureSeedBuffer(seedBytes)
        seedStore.saveSeed(seedBuffer)

        // 3. Derive Level 1 Public Persona
        return cryptoBridge.derivePersona(seedBuffer, 1)
    }
}
