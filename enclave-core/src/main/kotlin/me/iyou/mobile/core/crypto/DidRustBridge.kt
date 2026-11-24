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
 * DTO matching UniFFI `SignedSyncDeltaFfi`.
 */
data class SignedSyncDelta(
    val deviceDid: String,
    val payloadJson: String,
    val signatureB58: String
)

/**
 * DTO matching UniFFI `PairingManifestPersonaFfi`.
 */
data class PairingManifestPersona(
    val profileId: String,
    val name: String,
    val level: Long,
    val derivationIndex: Long,
    val active: Boolean,
    val handle: String? = null,
    val nip05: String? = null
)

/**
 * DTO matching UniFFI `PairedVaultManifestFfi`.
 */
data class PairedVaultManifest(
    val rootSeed: ByteArray,
    val personas: List<PairingManifestPersona> = emptyList(),
    val contactsJson: List<String> = emptyList(),
    val credentialsJson: List<String> = emptyList()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairedVaultManifest) return false
        return rootSeed.contentEquals(other.rootSeed) &&
                personas == other.personas &&
                contactsJson == other.contactsJson &&
                credentialsJson == other.credentialsJson
    }

    override fun hashCode(): Int {
        var result = rootSeed.contentHashCode()
        result = 31 * result + personas.hashCode()
        result = 31 * result + contactsJson.hashCode()
        result = 31 * result + credentialsJson.hashCode()
        return result
    }
}

/**
 * DTO matching UniFFI `VerifiedDisclosureCardFfi`.
 */
data class VerifiedDisclosureCard(
    val issuerDid: String,
    val trustTier: String,
    val disclosedAliases: List<String>,
    val recipientDid: String,
    val issuedAtEpoch: Long,
    val isValid: Boolean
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
    ): PairedVaultManifest
    fun signDisclosureCard(
        rootSeed: SecureSeedBuffer,
        trustTier: String,
        disclosedIndices: List<Long>,
        recipientDid: String?
    ): String
    fun verifyDisclosureCard(cardJson: String): VerifiedDisclosureCard
    fun exportVaultBackup(
        rootSeed: SecureSeedBuffer,
        personasJson: String,
        contactsJson: String,
        passphrase: String
    ): String
    fun importVaultBackup(
        backupPayload: String,
        passphrase: String
    ): PairedVaultManifest
    fun wrapSeedWithPassphrase(seed: ByteArray, passphrase: String): String
    fun unwrapSeedWithPassphrase(wrappedJson: String, passphrase: String): ByteArray
    fun signSyncDelta(
        rootSeed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        payloadJson: String
    ): SignedSyncDelta
    fun buildSyncDeltaRelayEvent(
        rootSeed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        targetHomeDid: String,
        signedDeltaJson: String
    ): String
    fun signCredentialPresentation(
        rootSeed: SecureSeedBuffer,
        derivationIndex: Long,
        vcJson: String,
        challenge: String,
        audience: String
    ): String
    fun buildSessionKillSwitchEvent(
        rootSeed: SecureSeedBuffer,
        derivationIndices: List<Long>
    ): String
    fun buildDeviceUnpairEvent(
        rootSeed: SecureSeedBuffer,
        deviceDid: String
    ): String

    /** Split a 32-byte root seed into 3 encrypted guardian shard bundles (2-of-3). */
    fun splitRootSeedShards(
        rootSeed: SecureSeedBuffer,
        guardianDids: List<String>
    ): List<String>

    /** Reconstruct the 32-byte root seed from any 2 (or 3) guardian shard bundles. */
    fun reconstructRootSeedFromShards(shards: List<String>): ByteArray
}
