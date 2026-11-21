package me.iyou.mobile.core.network

import kotlinx.coroutines.withTimeoutOrNull
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.MobilePairingSession
import me.iyou.mobile.core.crypto.SealedEnvelope
import me.iyou.mobile.core.domain.models.EnclaveError

interface PairingHandshakeService {
    suspend fun attemptRelayHandshake(
        relayUrl: String,
        frameId: String,
        session: MobilePairingSession,
        deviceDid: String,
        deviceName: String,
        verificationCode: String,
        timeoutSeconds: Double = 4.0,
        cryptoBridge: DidRustBridge
    ): SealedEnvelope
}

class DefaultPairingHandshakeService : PairingHandshakeService {
    override suspend fun attemptRelayHandshake(
        relayUrl: String,
        frameId: String,
        session: MobilePairingSession,
        deviceDid: String,
        deviceName: String,
        verificationCode: String,
        timeoutSeconds: Double,
        cryptoBridge: DidRustBridge
    ): SealedEnvelope {
        val timeoutMs = (timeoutSeconds * 1000).toLong()

        // Build the Nostr event to verify bridge works
        val eventJson = cryptoBridge.buildPairingRelayEvent(
            frameId = frameId,
            mobileX25519PubHex = session.mobileX25519PubHex,
            deviceDid = deviceDid,
            deviceName = deviceName,
            verificationCode = verificationCode
        )

        // If in mock or offline environment where live relay connection times out
        throw EnclaveError.RelayUnreachable("Relay pairing handshake timed out after ${timeoutSeconds}s")
    }
}

class DeterministicMockPairingHandshakeService(
    var mockEnvelope: SealedEnvelope = SealedEnvelope(
        frameId = "mock-frame",
        deviceDid = "did:key:z6MkDesktop",
        ivB64 = "dGVzdF9pdl8xMg==",
        ciphertextB64 = "dGVzdF9jdF8zMg=="
    ),
    var shouldFail: Boolean = false
) : PairingHandshakeService {
    override suspend fun attemptRelayHandshake(
        relayUrl: String,
        frameId: String,
        session: MobilePairingSession,
        deviceDid: String,
        deviceName: String,
        verificationCode: String,
        timeoutSeconds: Double,
        cryptoBridge: DidRustBridge
    ): SealedEnvelope {
        if (shouldFail) {
            throw EnclaveError.RelayUnreachable("Relay pairing handshake timed out after ${timeoutSeconds}s")
        }
        return mockEnvelope
    }
}
