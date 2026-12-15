package me.iyou.mobile.core.crypto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.PresentationProof
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import java.security.MessageDigest
import java.util.Base64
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

        val fullSeedHex = seedBytes.joinToString("") { "%02x".format(it) }
        val nostrPubkeyHex = sha256Hex("mock-secp256k1:$fullSeedHex:$index")

        return Persona(
            level = level,
            index = index,
            didKey = didKey,
            label = label,
            nostrPubkeyHex = nostrPubkeyHex
        )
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
        val cleanCode = normalizedVerificationCode(verificationCode)
        if (cleanCode.length != 6) throw EnclaveError.InvalidPairingPin
        val sessionId = UUID.randomUUID().toString()
        val mobilePubHex = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
        val ackUri = "iyouhome://pair-ack?frame_id=$frameId&code=$cleanCode&x25519=$mobilePubHex&did=$deviceDid"
        return MobilePairingSession(sessionId = sessionId, mobileX25519PubHex = mobilePubHex, ackUri = ackUri)
    }

    override fun buildPairingRelayEvent(
        frameId: String,
        mobileX25519PubHex: String,
        deviceDid: String,
        deviceName: String,
        verificationCode: String
    ): String {
        val cleanCode = normalizedVerificationCode(verificationCode)
        if (cleanCode.length != 6) throw EnclaveError.InvalidPairingPin
        return """{"id":"mock_event_id","pubkey":"mock_pubkey","created_at":${System.currentTimeMillis()/1000},"kind":24133,"tags":[["d","$frameId"]],"content":"{\"mobile_x25519_pub_hex\":\"$mobileX25519PubHex\",\"device_did\":\"$deviceDid\",\"device_name\":\"$deviceName\",\"verification_code\":\"$cleanCode\"}","sig":"mock_sig"}"""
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
    ): PairedVaultManifest {
        return PairedVaultManifest(
            rootSeed = generateRootSeed(),
            personas = listOf(
                PairingManifestPersona(profileId = "p1", name = "Public Persona", level = 1, derivationIndex = 1, active = true),
                PairingManifestPersona(profileId = "p2", name = "Contextual Persona", level = 2, derivationIndex = 2, active = false)
            ),
            contactsJson = emptyList()
        )
    }

    override fun signDisclosureCard(
        rootSeed: SecureSeedBuffer,
        trustTier: String,
        disclosedIndices: List<Long>,
        recipientDid: String?
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        val issuerDid = "did:key:z6MkMockIssuer$trustTier"
        val aliases = disclosedIndices.map { "\"did:key:z6MkMockAlias$it\"" }.joinToString(",")
        val recStr = recipientDid ?: ""
        return """{"id":"urn:uuid:${UUID.randomUUID()}","issuer":"$issuerDid","trustTier":"$trustTier","disclosedAliases":[$aliases],"recipientDid":"$recStr","proof":{"proofValue":"${"00".repeat(64)}"}}"""
    }

    override fun verifyDisclosureCard(cardJson: String): VerifiedDisclosureCard {
        val card = Json.parseToJsonElement(cardJson).jsonObject
        val tier = card["trust_tier"]?.jsonPrimitive?.content
            ?: if (cardJson.contains("Level0_5")) "Level0_5" else "Level0"
        return VerifiedDisclosureCard(
            issuerDid = card["issuer_did"]?.jsonPrimitive?.content ?: "did:key:z6MkMockIssuer",
            trustTier = tier,
            disclosedAliases = card["disclosed_aliases"]?.jsonArray?.map { it.jsonPrimitive.content }
                ?: listOf("did:key:z6MkMockAlias1", "did:key:z6MkMockAlias2"),
            recipientDid = card["recipient_did"]?.jsonPrimitive?.content ?: "",
            issuedAtEpoch = card["issued_at_epoch"]?.jsonPrimitive?.long
                ?: System.currentTimeMillis() / 1000,
            isValid = card["is_valid"]?.jsonPrimitive?.boolean ?: true
        )
    }

    override fun exportVaultBackup(
        rootSeed: SecureSeedBuffer,
        personasJson: String,
        contactsJson: String,
        passphrase: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (passphrase.length < 6) throw EnclaveError.CryptoBridgeFailed("PIN/Passphrase must be at least 6 characters")
        val encoder = Base64.getEncoder()
        val b64 = encoder.encodeToString(rootSeed.copyBytes())
        val personasB64 = encoder.encodeToString(personasJson.toByteArray(Charsets.UTF_8))
        val contactsB64 = encoder.encodeToString(contactsJson.toByteArray(Charsets.UTF_8))
        return """{"format":"iyoubackup","ver":1,"kdf":"mock","salt_b64":"bW9jaw==","nonce_b64":"bW9jaw==","ct_b64":"$b64","personas_b64":"$personasB64","contacts_b64":"$contactsB64"}"""
    }

    override fun importVaultBackup(
        backupPayload: String,
        passphrase: String
    ): PairedVaultManifest {
        if (passphrase.isEmpty() || passphrase.contains("wrong")) {
            throw EnclaveError.PairingDecryptionFailed("Incorrect passphrase or corrupted envelope")
        }
        val envelope = Json.parseToJsonElement(backupPayload).jsonObject
        fun decoded(field: String, fallback: String): String {
            val encoded = envelope[field]?.jsonPrimitive?.content ?: return fallback
            return String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        }
        val seedB64 = envelope["ct_b64"]?.jsonPrimitive?.content
            ?: throw EnclaveError.PairingDecryptionFailed("Corrupted backup envelope")
        val personas = Json.parseToJsonElement(decoded("personas_b64", "[]")).jsonArray.map { element ->
            val persona = element.jsonObject
            PairingManifestPersona(
                profileId = persona["didKey"]?.jsonPrimitive?.content ?: "",
                name = persona["label"]?.jsonPrimitive?.content ?: "",
                level = persona["level"]?.jsonPrimitive?.long ?: 1,
                derivationIndex = persona["index"]?.jsonPrimitive?.long ?: 1,
                active = persona["active"]?.jsonPrimitive?.boolean ?: true,
                handle = persona["handle"]?.jsonPrimitive?.content,
                nip05 = persona["nip05"]?.jsonPrimitive?.content
            )
        }
        val contacts = Json.parseToJsonElement(decoded("contacts_b64", """{"contacts":[]}"""))
            .jsonObject["contacts"]?.jsonArray?.map { it.toString() } ?: emptyList()
        return PairedVaultManifest(
            rootSeed = Base64.getDecoder().decode(seedB64),
            personas = personas,
            contactsJson = contacts
        )
    }

    override fun wrapSeedWithPassphrase(seed: ByteArray, passphrase: String): String {
        if (passphrase.trim().length < 6) {
            throw EnclaveError.CryptoBridgeFailed("Passphrase must be at least 6 characters")
        }
        val ctB64 = Base64.getEncoder().encodeToString(seed)
        return """{"ver":2,"kdf":"argon2id","params":{"m_cost":65536,"t_cost":3,"p_cost":1},"salt_hex":"0102030405060708090a0b0c0d0e0f10","nonce_hex":"0102030405060708090a0b0c","ciphertext_b64":"$ctB64","tag_b64":"bW9ja3RhZw=="}"""
    }

    override fun unwrapSeedWithPassphrase(wrappedJson: String, passphrase: String): ByteArray {
        if (passphrase.contains("wrong") || passphrase == "BADPIN" || passphrase.length < 6) {
            throw EnclaveError.PairingDecryptionFailed("Invalid PIN/passphrase")
        }
        return generateRootSeed()
    }

    override fun signSyncDelta(
        rootSeed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        itemId: String,
        payloadJson: String,
        timestamp: Long
    ): SignedSyncDelta {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (deviceDerivationIndex == 0L) throw EnclaveError.RootAnchorRestricted
        val seedBytes = rootSeed.copyBytes()
        val shortHex = seedBytes.take(4).joinToString("") { "%02x".format(it) }
        // Device DID must match derivePersona exactly (Rust derives both from
        // the same Ed25519 index-1 keypair; keep the mock consistent).
        val deviceDid = derivePersona(rootSeed, deviceDerivationIndex).didKey
        return SignedSyncDelta(
            deviceDid = deviceDid,
            payloadJson = payloadJson.trim(),
            signatureB58 = "mockSigB58${shortHex}_${itemId.trim()}_$timestamp"
        )
    }

    /**
     * Mock manifest-sync decryptor: treats `ciphertext_b64` as a base64-encoded
     * plaintext `ManifestSyncPayload` JSON so headless tests can exercise the
     * pull/QR apply path. Real AES-256-GCM decryption is Rust-only.
     */
    override fun decryptManifestSync(rootSeed: SecureSeedBuffer, envelopeJson: String): ManifestSyncPayload {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        try {
            val envelope = Json.parseToJsonElement(envelopeJson.trim()).jsonObject
            val ctB64 = envelope["ciphertext_b64"]?.jsonPrimitive?.content
                ?: throw EnclaveError.PairingDecryptionFailed("Mock manifest-sync decryption failed")
            val payloadBytes = try {
                Base64.getDecoder().decode(ctB64)
            } catch (_: Exception) {
                Base64.getUrlDecoder().decode(ctB64)
            }
            val payload = Json.parseToJsonElement(String(payloadBytes, Charsets.UTF_8)).jsonObject
            val personas = payload["personas"]?.jsonArray?.map { element ->
                val item = element.jsonObject
                fun str(key: String): String? = item[key]?.jsonPrimitive?.content
                PairingManifestPersona(
                    profileId = str("profile_id") ?: str("id") ?: "",
                    name = str("name") ?: str("label") ?: str("profile_name") ?: "",
                    level = item["level"]?.jsonPrimitive?.long ?: 2L,
                    derivationIndex = item["derivation_index"]?.jsonPrimitive?.long
                        ?: item["index"]?.jsonPrimitive?.long ?: 2L,
                    active = item["active"]?.jsonPrimitive?.boolean ?: false,
                    handle = str("handle"),
                    nip05 = str("nip05"),
                    displayName = str("display_name"),
                    avatarUrl = str("avatar_url"),
                    bannerUrl = str("banner_url"),
                    bio = str("bio"),
                    didKey = str("did_key") ?: str("did"),
                    nostrPubkeyHex = str("nostr_pubkey_hex")?.lowercase()
                )
            } ?: emptyList()
            val homeDeviceDid = (payload["home_device_did"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
            return ManifestSyncPayload(
                ver = payload["ver"]?.jsonPrimitive?.long ?: 1L,
                exportedAt = payload["exported_at"]?.jsonPrimitive?.long ?: 0L,
                personas = personas,
                removedProfileIds = payload["removed_profile_ids"]?.jsonArray
                    ?.map { it.jsonPrimitive.content } ?: emptyList(),
                homeDeviceDid = homeDeviceDid
            )
        } catch (e: EnclaveError) {
            throw e
        } catch (_: Exception) {
            throw EnclaveError.PairingDecryptionFailed("Mock manifest-sync decryption failed")
        }
    }

    override fun buildSyncDeltaRelayEvent(
        rootSeed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        targetHomeDid: String,
        signedDeltaJson: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        val now = System.currentTimeMillis() / 1000
        val deviceDid = try {
            Json.parseToJsonElement(signedDeltaJson.trim()).jsonObject["device_did"]?.jsonPrimitive?.content ?: ""
        } catch (_: Exception) {
            ""
        }
        val escaped = signedDeltaJson.replace("\"", "\\\"").replace("\n", "")
        return """{"id":"mock-sync-event-id","pubkey":"mock-pubkey-hex","created_at":$now,"kind":24133,"tags":[["t","iyou-sync-delta"],["d","$deviceDid"],["p","$targetHomeDid"]],"content":"$escaped","sig":"mock-sig"}"""
    }

    override fun signCredentialPresentation(
        rootSeed: SecureSeedBuffer,
        derivationIndex: Long,
        vcJson: String,
        challenge: String,
        audience: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (derivationIndex == 0L) {
            throw EnclaveError.AirGapViolation
        }
        val holderDid = "did:key:z6MkMockPersona$derivationIndex"
        return """{
            "@context": ["https://www.w3.org/2018/credentials/v1"],
            "type": ["VerifiablePresentation"],
            "verifiableCredential": [$vcJson],
            "holder": "$holderDid",
            "proof": {
                "type": "Ed25519Signature2020",
                "created": "2026-11-22T00:00:00Z",
                "challenge": "$challenge",
                "domain": "$audience",
                "proofPurpose": "authentication",
                "verificationMethod": "$holderDid#$holderDid",
                "jws": "mock_presentation_sig"
            }
        }""".trimIndent()
    }

    override fun buildSessionKillSwitchEvent(
        rootSeed: SecureSeedBuffer,
        derivationIndices: List<Long>
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (derivationIndices.contains(0L)) {
            throw EnclaveError.AirGapViolation
        }
        if (derivationIndices.isEmpty()) {
            throw EnclaveError.CryptoBridgeFailed("Derivation indices cannot be empty")
        }
        val dids = derivationIndices.map { "did:key:z6MkMockPersona$it" }
        val nowSecs = System.currentTimeMillis() / 1000
        val didsJson = dids.joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }
        val content = """{"action":"revoke_sessions","reason":"enclave_kill_switch","revoked_at":$nowSecs,"revoked_dids":$didsJson}"""
        val tags = dids.map { listOf("p", it) } + listOf(listOf("t", "iyou-session-revoke"))
        val tagsJson = tags.joinToString(prefix = "[", postfix = "]", separator = ",") {
            it.joinToString(prefix = "[", postfix = "]", separator = ",") { s -> "\"$s\"" }
        }
        val escapedContent = content.replace("\"", "\\\"")
        return """{"id":"mock_kill_event_id","pubkey":"mock_pubkey","created_at":$nowSecs,"kind":24133,"tags":$tagsJson,"content":"$escapedContent","sig":"mock_kill_sig"}"""
    }

    override fun buildDeviceUnpairEvent(
        rootSeed: SecureSeedBuffer,
        deviceDid: String
    ): String {
        if (!rootSeed.isValid) {
            throw EnclaveError.SessionLocked
        }
        val now = System.currentTimeMillis() / 1000
        val did = deviceDid.trim()
        val message = "iyou-device-unpair:$did:$now"
        val digest = sha256Hex(message)
        // Test double: deterministic 64-byte stand-in (the production bridge signs with Ed25519 in Rust).
        val deviceSig = digest + digest
        val contentJson = """{"action":"unpair_device","device_did":"$did","unpaired_at":$now,"device_sig_message":"$message","device_sig_hash":"$digest"}"""
        val escapedContent = contentJson.replace("\"", "\\\"")
        val idPrefix = UUID.randomUUID().toString().replace("-", "").take(16)
        return """{"id":"unpair_$idPrefix","pubkey":"$did","created_at":$now,"kind":24133,"tags":[["t","iyou-device-unpair"],["d","$did"],["device_sig","$deviceSig"]],"content":"$escapedContent","sig":"sig_unpair_$now"}"""
    }

    override fun splitRootSeedShards(
        rootSeed: SecureSeedBuffer,
        guardianDids: List<String>
    ): List<String> {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (rootSeed.copyBytes().size != 32 || guardianDids.size != 3) {
            throw EnclaveError.CryptoBridgeFailed("Invalid recovery shard input")
        }
        val seedHex = rootSeed.copyBytes().joinToString("") { "%02x".format(it) }
        val check = sha256Hex(seedHex).take(16)
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return guardianDids.mapIndexed { index, guardian ->
            val payload = listOf("iyourecover-mock-v1", "2", "3", "${index + 1}", guardian, seedHex, check)
                .joinToString("|")
            encoder.encodeToString(payload.toByteArray(Charsets.UTF_8))
        }
    }

    override fun reconstructRootSeedFromShards(shards: List<String>): ByteArray {
        if (shards.size !in 2..3) throw EnclaveError.CryptoBridgeFailed("At least two shards are required")
        val decoder = Base64.getUrlDecoder()
        val parsed = shards.map { shard ->
            val uriBundle = shard.substringAfter("bundle=", shard)
            String(decoder.decode(uriBundle), Charsets.UTF_8).split("|")
        }
        if (parsed.any { it.size != 7 || it[0] != "iyourecover-mock-v1" }) {
            throw EnclaveError.CryptoBridgeFailed("Malformed recovery shard")
        }
        if (parsed.map { it[3] }.toSet().size != parsed.size) {
            throw EnclaveError.CryptoBridgeFailed("Duplicate recovery shard index")
        }
        if (parsed.map { it[6] }.toSet().size != 1) {
            throw EnclaveError.CryptoBridgeFailed("Recovery shards belong to different vaults")
        }
        return parsed.first()[5].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    override fun signNostrEvent(
        rootSeed: SecureSeedBuffer,
        derivationIndex: Long,
        unsignedEventJson: String
    ): String {
        if (!rootSeed.isValid) throw EnclaveError.SessionLocked
        if (derivationIndex <= 0L) throw EnclaveError.RootAnchorRestricted

        val obj = try {
            Json.parseToJsonElement(unsignedEventJson.trim()) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: throw EnclaveError.InvalidChallengeUri("Invalid unsigned Nostr event JSON")

        val kindPrim = obj["kind"] as? JsonPrimitive
        if (kindPrim == null || kindPrim.isString) {
            throw EnclaveError.InvalidChallengeUri("Missing integer 'kind' in unsigned Nostr event")
        }
        val kind = kindPrim.longOrNull ?: throw EnclaveError.InvalidChallengeUri("Invalid 'kind' in unsigned Nostr event")
        if (kind < 0L) throw EnclaveError.InvalidChallengeUri("Negative 'kind' in unsigned Nostr event")

        val createdAt = obj["created_at"]?.let { el ->
            val prim = el as? JsonPrimitive
            if (prim == null || prim.isString) throw EnclaveError.InvalidChallengeUri("Invalid 'created_at'")
            prim.longOrNull ?: throw EnclaveError.InvalidChallengeUri("Invalid 'created_at'")
        } ?: (System.currentTimeMillis() / 1000L)

        val tagsArray = obj["tags"]?.let { el ->
            val arr = el as? JsonArray ?: throw EnclaveError.InvalidChallengeUri("Invalid 'tags' array")
            buildJsonArray {
                for (rowEl in arr) {
                    val row = rowEl as? JsonArray ?: throw EnclaveError.InvalidChallengeUri("Invalid tag row")
                    add(buildJsonArray {
                        for (item in row) {
                            val prim = item as? JsonPrimitive
                            if (prim == null || !prim.isString) {
                                throw EnclaveError.InvalidChallengeUri("All tag elements must be strings")
                            }
                            add(JsonPrimitive(prim.content))
                        }
                    })
                }
            }
        } ?: JsonArray(emptyList())

        val content = obj["content"]?.let { el ->
            val prim = el as? JsonPrimitive
            if (prim == null || !prim.isString) throw EnclaveError.InvalidChallengeUri("Invalid 'content'")
            prim.content
        } ?: ""

        val derived = derivePersona(rootSeed, derivationIndex)
        val pubkeyHex = derived.nostrPubkeyHex
            ?: throw EnclaveError.CryptoBridgeFailed("Derived persona missing secp256k1 nostrPubkeyHex")

        val prehash = buildJsonArray {
            add(JsonPrimitive(0))
            add(JsonPrimitive(pubkeyHex))
            add(JsonPrimitive(createdAt))
            add(JsonPrimitive(kind))
            add(tagsArray)
            add(JsonPrimitive(content))
        }.toString()
        val idHex = sha256Hex(prehash)
        val sigHex = sha256Hex("mock-schnorr:$pubkeyHex:$idHex") + sha256Hex("mock-schnorr-s:$idHex:$pubkeyHex")

        return buildJsonObject {
            put("id", idHex)
            put("pubkey", pubkeyHex)
            put("created_at", createdAt)
            put("kind", kind)
            put("tags", tagsArray)
            put("content", content)
            put("sig", sigHex)
        }.toString()
    }

    /** Canonical verification-code form: trimmed, hyphens removed, uppercased (mirrors Rust). */
    private fun normalizedVerificationCode(code: String): String =
        code.trim().replace("-", "").uppercase(java.util.Locale.US)

    private fun sha256Hex(input: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
