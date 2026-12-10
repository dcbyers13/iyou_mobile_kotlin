package me.iyou.mobile.core.domain.models

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Proof metadata for W3C Verifiable Presentation.
 */
@Serializable
data class PresentationProof(
    val type: String = "Ed25519Signature2020",
    val created: String,
    val verificationMethod: String,
    val proofPurpose: String = "authentication",
    val challenge: String,
    val proofValue: String
)

/**
 * Canonical W3C Verifiable Presentation (VP) model.
 */
@Serializable
data class VerifiablePresentation(
    @SerialName("@context")
    val context: List<String> = listOf("https://www.w3.org/2018/credentials/v1"),
    val type: List<String> = listOf("VerifiablePresentation"),
    val holder: String,
    val challenge: String,
    val verifiableCredential: List<String> = emptyList(),
    val issuer: String,
    val proof: PresentationProof
)

/**
 * Outbound request body for `POST {idp_origin}/auth/mobile-verify/`.
 *
 * RFC-007 §2.2 & §4.1:
 * - Emits `nostr_pubkey_hex` (strict 64-char lowercase Secp256k1 x-only hex) and
 *   `derivation_level` (`1..4`) only when the operational signing persona matches `vp.holder`.
 * - Omits null optional fields on wire serialization so legacy records remain fail-open.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MobileVerifyRequest(
    val vp: VerifiablePresentation,
    @SerialName("verifiable_presentation")
    val verifiablePresentation: VerifiablePresentation,
    val challenge: String,
    @SerialName("nostr_pubkey_hex")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val nostrPubkeyHex: String? = null,
    @SerialName("derivation_level")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val derivationLevel: Int? = null
) {
    companion object {
        val OPERATIONAL_DERIVATION_LEVELS: IntRange = 1..4

        /**
         * Builds the `/auth/mobile-verify/` request payload enforcing RFC-007 §2.2 & §4.1 invariants:
         * - Air-Gap Guard: L0 (`level == 0`, `index == 0L`, or `isSystemReserved == true`) never emits
         *   `derivation_level` or `nostr_pubkey_hex`; `derivation_level` is emitted only for `1..4`.
         * - Persona Match Guard: `nostr_pubkey_hex` and `derivation_level` are attached strictly when
         *   `persona.didKey` matches `presentation.holder`.
         * - Strict Secp256k1 Key Rule + Fail-Open: `nostr_pubkey_hex` is trimmed, lowercased, and
         *   validated against `^[0-9a-f]{64}$`; missing/malformed values are omitted (`null`) without
         *   ever deriving from Ed25519 `did:key:z6Mk...` bytes.
         */
        fun build(
            presentation: VerifiablePresentation,
            challenge: String,
            persona: Persona? = null
        ): MobileVerifyRequest {
            val matchedPersona = persona?.takeIf { candidate ->
                val candidateDid = candidate.didKey.trim()
                val vpHolderDid = presentation.holder.trim()
                !candidate.isRootAnchor &&
                    candidate.level > 0 &&
                    candidate.index > 0L &&
                    candidateDid.isNotEmpty() &&
                    candidateDid == vpHolderDid
            }

            val derivationLevel = matchedPersona?.level?.takeIf { it in OPERATIONAL_DERIVATION_LEVELS }
            val nostrPubkeyHex = matchedPersona?.let { Persona.normalizeNostrPubkeyHex(it.nostrPubkeyHex) }

            return MobileVerifyRequest(
                vp = presentation,
                verifiablePresentation = presentation,
                challenge = challenge,
                nostrPubkeyHex = nostrPubkeyHex,
                derivationLevel = derivationLevel
            )
        }
    }
}

/**
 * Successful response from `POST {idp_origin}/auth/mobile-verify/`.
 */
@Serializable
data class MobileVerifyResponse(
    val solved: Boolean
)
