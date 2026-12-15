package me.iyou.mobile.crypto

import kotlinx.serialization.json.Json
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.ManifestSyncPayload
import me.iyou.mobile.core.crypto.MobilePairingSession
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SealedEnvelope
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.crypto.SignedSyncDelta
import me.iyou.mobile.core.crypto.VerifiedDisclosureCard
import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import uniffi.did_rust_uniffi.DidFfiException

/**
 * Production bridge calling native Rust UniFFI bindings generated in `uniffi.did_rust_uniffi`.
 */
class LiveDidRustBridge : DidRustBridge {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun generateRootSeed(): ByteArray {
        return uniffi.did_rust_uniffi.generateRootSeed()
    }

    override fun derivePersona(rootSeed: SecureSeedBuffer, index: Long): Persona {
        if (!rootSeed.isValid) {
            throw EnclaveError.SessionLocked
        }
        val seedBytes = rootSeed.copyBytes()
        return try {
            val ffiPersona = uniffi.did_rust_uniffi.derivePersona(seedBytes, index.toUInt())
            val personaLevel = ffiPersona.level.toInt()
            val personaIndex = ffiPersona.derivationIndex.toLong()
            Persona(
                level = personaLevel,
                index = personaIndex,
                didKey = ffiPersona.didKey,
                label = when (personaLevel) {
                    0 -> "Root Anchor (L0)"
                    1 -> "Public Persona (L1)"
                    else -> "Contextual Persona (L$personaIndex)"
                },
                nostrPubkeyHex = Persona.normalizeNostrPubkeyHex(ffiPersona.nostrPubkeyHex),
                isSystemReserved = personaLevel == 0 || personaIndex == 0L
            )
        } catch (e: DidFfiException.RootAnchorRestricted) {
            throw EnclaveError.RootAnchorRestricted
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Derivation failed")
        }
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
        val seedBytes = seed.copyBytes()
        return try {
            val vpJson = uniffi.did_rust_uniffi.signOobChallengeVp(
                rootSeed = seedBytes,
                derivationIndex = persona.index.toUInt(),
                challengeUuid = challenge,
                idpOrigin = idpOrigin
            )
            json.decodeFromString<VerifiablePresentation>(vpJson)
        } catch (e: DidFfiException.RootAnchorRestricted) {
            throw EnclaveError.RootAnchorRestricted
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Signing failed")
        }
    }

    override fun verifyPresentation(vp: VerifiablePresentation): Boolean {
        val vpJson = json.encodeToString(VerifiablePresentation.serializer(), vp)
        return try {
            uniffi.did_rust_uniffi.verifyPresentation(vpJson)
        } catch (e: DidFfiException) {
            false
        }
    }

    override fun inspectAirlockInvite(token: String): AirlockInvite {
        return try {
            val ffiInvite = uniffi.did_rust_uniffi.parseAirlockInvite(token)
            AirlockInvite(
                rawToken = ffiInvite.rawToken,
                sponsorDid = ffiInvite.sponsorDid,
                issuedAtEpochMs = ffiInvite.issuedAtEpoch * 1000L,
                expiresAtEpochMs = ffiInvite.expiresAtEpoch * 1000L,
                scope = ffiInvite.scope
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.AirlockBlocked(e.message ?: "Invalid invitation token")
        }
    }

    override fun decryptPairingPayload(payloadUri: String, pin: String): ByteArray {
        return try {
            uniffi.did_rust_uniffi.decryptPairingPayload(payloadUri, pin)
        } catch (e: DidFfiException.DecryptionFailed) {
            throw EnclaveError.PairingDecryptionFailed("Decryption failed. Check 6-character PIN.")
        } catch (e: DidFfiException) {
            throw EnclaveError.PairingDecryptionFailed(e.message ?: "Decryption error")
        }
    }

    override fun encryptPairingPayload(seed: ByteArray, pin: String): String {
        return try {
            uniffi.did_rust_uniffi.encryptPairingPayload(seed, pin)
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Encryption failed")
        }
    }

    override fun beginMobilePairing(
        frameId: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): MobilePairingSession {
        return try {
            val session = uniffi.did_rust_uniffi.beginMobilePairing(
                frameId = frameId,
                deviceDid = deviceDid,
                deviceName = deviceName,
                verificationCode = verificationCode
            )
            MobilePairingSession(
                sessionId = session.sessionId,
                mobileX25519PubHex = session.mobileX25519PubHex,
                ackUri = session.ackUri
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Begin pairing failed")
        }
    }

    override fun buildPairingRelayEvent(
        frameId: String,
        mobileX25519PubHex: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): String {
        return try {
            uniffi.did_rust_uniffi.buildPairingRelayEvent(
                frameId = frameId,
                mobileX25519PubHex = mobileX25519PubHex,
                deviceDid = deviceDid,
                deviceName = deviceName,
                verificationCode = verificationCode
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Build relay event failed")
        }
    }

    override fun extractSealedEnvelopeFromRelayEvent(eventJson: String): SealedEnvelope {
        return try {
            val env = uniffi.did_rust_uniffi.extractSealedEnvelopeFromRelayEvent(eventJson)
            SealedEnvelope(
                frameId = env.frameId,
                deviceDid = env.deviceDid,
                ivB64 = env.ivB64,
                ciphertextB64 = env.ciphertextB64
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Extract envelope failed")
        }
    }

    override fun completeMobilePairing(
        sessionId: String,
        desktopX25519PubHex: String,
        desktopNonceHex: String,
        deviceDid: String,
        sealedPayload: String
    ): PairedVaultManifest {
        return try {
            val ffiManifest = uniffi.did_rust_uniffi.completeMobilePairing(
                sessionId = sessionId,
                desktopX25519PubHex = desktopX25519PubHex,
                desktopNonceHex = desktopNonceHex,
                deviceDid = deviceDid,
                sealedPayload = sealedPayload
            )
            PairedVaultManifest(
                rootSeed = ffiManifest.rootSeed,
                personas = ffiManifest.personas.map {
                    PairingManifestPersona(
                        profileId = it.profileId,
                        name = it.name,
                        level = it.level.toLong(),
                        derivationIndex = it.derivationIndex.toLong(),
                        active = it.active,
                        handle = it.handle,
                        nip05 = it.nip05,
                        displayName = it.displayName,
                        avatarUrl = it.avatarUrl,
                        bannerUrl = it.bannerUrl,
                        bio = it.bio,
                        didKey = it.didKey,
                        nostrPubkeyHex = it.nostrPubkeyHex
                    )
                },
                contactsJson = ffiManifest.contactsJson,
                credentialsJson = ffiManifest.credentialsJson
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.PairingDecryptionFailed(e.message ?: "Complete pairing failed")
        }
    }

    override fun signDisclosureCard(
        rootSeed: SecureSeedBuffer,
        trustTier: String,
        disclosedIndices: List<Long>,
        recipientDid: String?
    ): String {
        if (!rootSeed.isValid) {
            throw EnclaveError.SessionLocked
        }
        val seedBytes = rootSeed.copyBytes()
        return try {
            uniffi.did_rust_uniffi.signDisclosureCard(
                rootSeed = seedBytes,
                trustTier = trustTier,
                disclosedIndices = disclosedIndices.map { it.toUInt() },
                recipientDid = recipientDid
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Card signing failed")
        }
    }

    override fun verifyDisclosureCard(cardJson: String): VerifiedDisclosureCard {
        return try {
            val v = uniffi.did_rust_uniffi.verifyDisclosureCard(cardJson)
            VerifiedDisclosureCard(
                issuerDid = v.issuerDid,
                trustTier = v.trustTier,
                disclosedAliases = v.disclosedAliases,
                recipientDid = v.recipientDid,
                issuedAtEpoch = v.issuedAtEpoch,
                isValid = v.isValid
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Card verification failed")
        }
    }

    override fun exportVaultBackup(
        rootSeed: SecureSeedBuffer,
        personasJson: String,
        contactsJson: String,
        passphrase: String
    ): String {
        if (!rootSeed.isValid) {
            throw EnclaveError.SessionLocked
        }
        val seedBytes = rootSeed.copyBytes()
        return try {
            uniffi.did_rust_uniffi.exportVaultBackup(
                rootSeed = seedBytes,
                personasJson = personasJson,
                contactsJson = contactsJson,
                passphrase = passphrase
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Vault backup export failed")
        }
    }

    override fun importVaultBackup(
        backupPayload: String,
        passphrase: String
    ): PairedVaultManifest {
        return try {
            val ffiManifest = uniffi.did_rust_uniffi.importVaultBackup(
                backupPayload = backupPayload,
                passphrase = passphrase
            )
            PairedVaultManifest(
                rootSeed = ffiManifest.rootSeed,
                personas = ffiManifest.personas.map {
                    PairingManifestPersona(
                        profileId = it.profileId,
                        name = it.name,
                        level = it.level.toLong(),
                        derivationIndex = it.derivationIndex.toLong(),
                        active = it.active,
                        handle = it.handle,
                        nip05 = it.nip05,
                        displayName = it.displayName,
                        avatarUrl = it.avatarUrl,
                        bannerUrl = it.bannerUrl,
                        bio = it.bio,
                        didKey = it.didKey,
                        nostrPubkeyHex = it.nostrPubkeyHex
                    )
                },
                contactsJson = ffiManifest.contactsJson,
                credentialsJson = ffiManifest.credentialsJson
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.PairingDecryptionFailed(e.message ?: "Vault backup import failed")
        }
    }

    override fun wrapSeedWithPassphrase(seed: ByteArray, passphrase: String): String {
        return try {
            uniffi.did_rust_uniffi.wrapSeedWithPassphrase(seed, passphrase)
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Passphrase wrap failed")
        }
    }

    override fun unwrapSeedWithPassphrase(wrappedJson: String, passphrase: String): ByteArray {
        return try {
            uniffi.did_rust_uniffi.unwrapSeedWithPassphrase(wrappedJson, passphrase)
        } catch (e: DidFfiException) {
            throw EnclaveError.PairingDecryptionFailed("Incorrect passphrase or corrupted envelope")
        }
    }

    override fun signSyncDelta(
        rootSeed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        itemId: String,
        payloadJson: String,
        timestamp: Long
    ): SignedSyncDelta {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            val ffiSigned = uniffi.did_rust_uniffi.signSyncDelta(
                rootSeed = rootSeed.copyBytes(),
                deviceDerivationIndex = deviceDerivationIndex.toUInt(),
                itemId = itemId,
                payloadJson = payloadJson,
                timestamp = timestamp
            )
            SignedSyncDelta(
                deviceDid = ffiSigned.deviceDid,
                payloadJson = ffiSigned.payloadJson,
                signatureB58 = ffiSigned.signatureB58
            )
        } catch (e: DidFfiException.RootAnchorRestricted) {
            throw EnclaveError.RootAnchorRestricted
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to sign sync delta")
        }
    }

    override fun decryptManifestSync(rootSeed: SecureSeedBuffer, envelopeJson: String): ManifestSyncPayload {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            val ffiPayload = uniffi.did_rust_uniffi.decryptManifestSync(
                rootSeed = rootSeed.copyBytes(),
                envelopeJson = envelopeJson
            )
            ManifestSyncPayload(
                ver = ffiPayload.ver.toLong(),
                exportedAt = ffiPayload.exportedAt,
                personas = ffiPayload.personas.map {
                    PairingManifestPersona(
                        profileId = it.profileId,
                        name = it.name,
                        level = it.level.toLong(),
                        derivationIndex = it.derivationIndex.toLong(),
                        active = it.active,
                        handle = it.handle,
                        nip05 = it.nip05,
                        displayName = it.displayName,
                        avatarUrl = it.avatarUrl,
                        bannerUrl = it.bannerUrl,
                        bio = it.bio,
                        didKey = it.didKey,
                        nostrPubkeyHex = it.nostrPubkeyHex
                    )
                },
                removedProfileIds = ffiPayload.removedProfileIds,
                homeDeviceDid = ffiPayload.homeDeviceDid
            )
        } catch (e: DidFfiException.DecryptionFailed) {
            throw EnclaveError.PairingDecryptionFailed("Manifest sync decryption failed")
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Decrypt manifest sync failed")
        }
    }

    override fun buildSyncDeltaRelayEvent(
        rootSeed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        targetHomeDid: String,
        signedDeltaJson: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            uniffi.did_rust_uniffi.buildSyncDeltaRelayEvent(
                rootSeed = rootSeed.copyBytes(),
                deviceDerivationIndex = deviceDerivationIndex.toUInt(),
                targetHomeDid = targetHomeDid,
                signedDeltaJson = signedDeltaJson
            )
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to build sync delta relay event")
        }
    }

    override fun signCredentialPresentation(
        rootSeed: SecureSeedBuffer,
        derivationIndex: Long,
        vcJson: String,
        challenge: String,
        audience: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            uniffi.did_rust_uniffi.signCredentialPresentation(
                rootSeed = rootSeed.copyBytes(),
                derivationIndex = derivationIndex.toUInt(),
                vcJson = vcJson,
                challenge = challenge,
                audience = audience
            )
        } catch (e: DidFfiException.AirGapViolation) {
            throw EnclaveError.AirGapViolation
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to sign credential presentation")
        }
    }

    override fun buildSessionKillSwitchEvent(
        rootSeed: SecureSeedBuffer,
        derivationIndices: List<Long>
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            uniffi.did_rust_uniffi.buildSessionKillSwitchEvent(
                rootSeed = rootSeed.copyBytes(),
                derivationIndices = derivationIndices.map { it.toUInt() }
            )
        } catch (e: DidFfiException.AirGapViolation) {
            throw EnclaveError.AirGapViolation
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to build session kill switch event")
        }
    }

    override fun buildDeviceUnpairEvent(
        rootSeed: SecureSeedBuffer,
        deviceDid: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            uniffi.did_rust_uniffi.buildDeviceUnpairEvent(rootSeed.copyBytes(), deviceDid.trim())
        } catch (e: DidFfiException.VerificationFailed) {
            throw EnclaveError.CryptoBridgeFailed("Device DID does not match the mobile device keypair")
        } catch (e: DidFfiException.InvalidSeedLength) {
            throw EnclaveError.CryptoBridgeFailed("Invalid root seed length")
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to build device unpair event")
        }
    }

    override fun splitRootSeedShards(
        rootSeed: SecureSeedBuffer,
        guardianDids: List<String>
    ): List<String> {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        return try {
            uniffi.did_rust_uniffi.splitRootSeedShards(rootSeed.copyBytes(), guardianDids)
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to split recovery shards")
        }
    }

    override fun reconstructRootSeedFromShards(shards: List<String>): ByteArray {
        return try {
            uniffi.did_rust_uniffi.reconstructRootSeedFromShards(shards)
        } catch (e: DidFfiException.DecryptionFailed) {
            throw EnclaveError.CryptoBridgeFailed("Recovery shard could not be decrypted")
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to reconstruct root seed")
        }
    }

    override fun signNostrEvent(
        rootSeed: SecureSeedBuffer,
        derivationIndex: Long,
        unsignedEventJson: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (derivationIndex <= 0L) throw EnclaveError.RootAnchorRestricted
        return try {
            uniffi.did_rust_uniffi.signNostrEvent(
                rootSeed = rootSeed.copyBytes(),
                derivationIndex = derivationIndex.toUInt(),
                unsignedEventJson = unsignedEventJson
            )
        } catch (e: DidFfiException.RootAnchorRestricted) {
            throw EnclaveError.RootAnchorRestricted
        } catch (e: DidFfiException.InvalidPayload) {
            throw EnclaveError.InvalidChallengeUri("Invalid unsigned Nostr event payload")
        } catch (e: DidFfiException) {
            throw EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to sign Nostr event")
        }
    }
}
