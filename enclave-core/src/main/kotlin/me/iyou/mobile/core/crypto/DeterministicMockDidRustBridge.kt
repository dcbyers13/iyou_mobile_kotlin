package me.iyou.mobile.core.crypto

import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.PresentationProof
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import java.util.UUID

/**
 * Deterministic mock bridge implementing `DidRustBridge`.
 * Simulates exact UniFFI `did_rust` output schemas for headless CLI testing and preview harness.
 */
class DeterministicMockDidRustBridge : DidRustBridge {

    override fun generateRootSeed(): ByteArray {
        return ByteArray(32) { i -> ((i + 1) % 256).toByte() }
    }

    override fun derivePersona(rootSeed: SecureSeedBuffer, index: Long): Persona {
        if (!rootSeed.isValid) {
            throw EnclaveError.SessionLocked
        }

        val seedBytes = rootSeed.copyBytes()
        val shortHex = seedBytes.take(4).joinToString("") { "%02x".format(it) }
        val didKey = "did:key:z6Mk${shortHex}idx${index}"

        val level = when (index) {
            0L -> 0
            1L -> 1
            else -> 2
        }

        val label = when (index) {
            0L -> "Root Anchor (L0)"
            1L -> "Public Persona (L1)"
            else -> "Contextual Persona (L$index)"
        }

        return Persona(level = level, index = index, didKey = didKey, label = label)
    }

    override fun signPresentation(
        seed: SecureSeedBuffer,
        persona: Persona,
        challenge: String,
        idpOrigin: String
    ): VerifiablePresentation {
        if (!seed.isValid) {
            throw EnclaveError.SessionLocked
        }
        if (persona.isRootAnchor) {
            throw EnclaveError.RootAnchorRestricted
        }

        val proof = PresentationProof(
            type = "Ed25519Signature2020",
            created = "2026-11-20T14:33:53Z",
            verificationMethod = "${persona.didKey}#${persona.didKey}",
            proofPurpose = "authentication",
            challenge = challenge,
            proofValue = "zMockSig${challenge.take(8)}"
        )

        return VerifiablePresentation(
            context = listOf("https://www.w3.org/2018/credentials/v1"),
            type = listOf("VerifiablePresentation"),
            holder = persona.didKey,
            challenge = challenge,
            verifiableCredential = emptyList(),
            issuer = persona.didKey,
            proof = proof
        )
    }

    override fun verifyPresentation(vp: VerifiablePresentation): Boolean {
        return vp.proof.proofValue.isNotEmpty() && !vp.proof.proofValue.contains("tampered")
    }

    override fun inspectAirlockInvite(token: String): AirlockInvite {
        if (token.isEmpty() || token == "invalid") {
            throw EnclaveError.AirlockBlocked("Malformed or missing invitation token")
        }
        val now = System.currentTimeMillis()
        val isExpired = token.contains("expired")
        val expiresAt = if (isExpired) now - 10_000 else now + 86400_000L * 7

        return AirlockInvite(
            rawToken = token,
            sponsorDid = "did:key:z6MkuSmashSponsorDid123",
            issuedAtEpochMs = now - 3600_000L,
            expiresAtEpochMs = expiresAt,
            scope = "sovereign:airlock:v1"
        )
    }

    override fun decryptPairingPayload(payloadUri: String, pin: String): ByteArray {
        val cleanPin = pin.trim()
        if (cleanPin.length != 6) {
            throw EnclaveError.InvalidPairingPin
        }
        if (cleanPin == "000000" || cleanPin == "BADPIN") {
            throw EnclaveError.PairingDecryptionFailed("Authentication tag mismatch or corrupted ciphertext")
        }
        return generateRootSeed()
    }

    override fun encryptPairingPayload(seed: ByteArray, pin: String): String {
        return "iyoupair://v1?salt=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20&nonce=0102030405060708090a0b0c&ct=deadbeefcafebabe"
    }

    override fun beginMobilePairing(
        frameId: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): MobilePairingSession {
        val sessionId = UUID.randomUUID().toString()
        val mobilePubHex = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
        val ackUri = "iyouhome://pair-ack?frame_id=$frameId&code=$verificationCode&x25519=$mobilePubHex&did=$deviceDid"
        return MobilePairingSession(sessionId = sessionId, mobileX25519PubHex = mobilePubHex, ackUri = ackUri)
    }

    override fun buildPairingRelayEvent(
        frameId: String,
        mobileX25519PubHex: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): String {
        return """{"id":"mock_event_id","pubkey":"mock_pubkey","created_at":${System.currentTimeMillis()/1000},"kind":24133,"tags":[["d","$frameId"]],"content":"{\"frame_id\":\"$frameId\",\"mobile_x25519\":\"$mobileX25519PubHex\",\"device_did\":\"$deviceDid\",\"device_name\":\"$deviceName\",\"code\":\"$verificationCode\"}","sig":"mock_sig"}"""
    }

    override fun extractSealedEnvelopeFromRelayEvent(eventJson: String): SealedEnvelope {
        return SealedEnvelope(
            frameId = "mock-frame-id",
            deviceDid = "did:key:z6MkMobile",
            ivB64 = "dGVzdF9pdl8xMg==",
            ciphertextB64 = "dGVzdF9jdF8zMg=="
        )
    }

    override fun completeMobilePairing(
        sessionId: String,
        desktopX25519PubHex: String,
        desktopNonceHex: String,
        deviceDid: String,
        sealedPayload: String
    ): ByteArray {
        return generateRootSeed()
    }

    override fun wrapSeedWithPassphrase(seed: ByteArray, passphrase: String): String {
        if (passphrase.trim().length < 6) {
            throw EnclaveError.CryptoBridgeFailed("Passphrase must be at least 6 characters")
        }
        return """{"alg":"Argon2id+AES-256-GCM","salt":"0102030405060708090a0b0c0d0e0f10","nonce":"0102030405060708090a0b0c","ciphertext":"${seed.joinToString("") { "%02x".format(it) }}"}"""
    }

    override fun unwrapSeedWithPassphrase(wrappedJson: String, passphrase: String): ByteArray {
        if (passphrase.contains("wrong") || passphrase == "BADPIN" || passphrase.length < 6) {
            throw EnclaveError.PairingDecryptionFailed("Invalid PIN/passphrase")
        }
        return generateRootSeed()
    }
}
