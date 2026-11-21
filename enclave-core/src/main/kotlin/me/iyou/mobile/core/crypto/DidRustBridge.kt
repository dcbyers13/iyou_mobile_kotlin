package me.iyou.mobile.core.crypto

import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.VerifiablePresentation

/**
 * DTO matching UniFFI `MobilePairingSessionFfi`.
 */
data class MobilePairingSession(
    val sessionId: String,
    val mobileX25519PubHex: String,
    val ackUri: String
)

/**
 * DTO matching UniFFI `SealedEnvelopeFfi`.
 */
data class SealedEnvelope(
    val frameId: String,
    val deviceDid: String,
    val ivB64: String,
    val ciphertextB64: String
)

/**
 * Bridge interface abstracting the UniFFI foreign function interface into `did_rust`.
 *
 * Upstream source pin: `1a7034a0965d53eeced6d1b1ff384de587ac9e0c` (`SEC-003`).
 * In production, all cryptographic primitives (Ed25519 key derivation, `did:key:` multicodec
 * `0xed01` encoding, and RFC 8785 JCS canonical JSON serialization) cross into `did_rust`.
 */
interface DidRustBridge {
    fun generateRootSeed(): ByteArray
    fun derivePersona(rootSeed: SecureSeedBuffer, index: Long): Persona
    fun signPresentation(
        seed: SecureSeedBuffer,
        persona: Persona,
        challenge: String,
        idpOrigin: String
    ): VerifiablePresentation
    fun verifyPresentation(vp: VerifiablePresentation): Boolean
    fun inspectAirlockInvite(token: String): AirlockInvite
    fun decryptPairingPayload(payloadUri: String, pin: String): ByteArray
    fun encryptPairingPayload(seed: ByteArray, pin: String): String
    fun beginMobilePairing(
        frameId: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): MobilePairingSession
    fun buildPairingRelayEvent(
        frameId: String,
        mobileX25519PubHex: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): String
    fun extractSealedEnvelopeFromRelayEvent(eventJson: String): SealedEnvelope
    fun completeMobilePairing(
        sessionId: String,
        desktopX25519PubHex: String,
        desktopNonceHex: String,
        deviceDid: String,
        sealedPayload: String
    ): ByteArray
    fun wrapSeedWithPassphrase(seed: ByteArray, passphrase: String): String
    fun unwrapSeedWithPassphrase(wrappedJson: String, passphrase: String): ByteArray
}
