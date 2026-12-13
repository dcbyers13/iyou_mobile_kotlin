package me.iyou.mobile.core.domain.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Project Zero (`iyou_zero`) persona model.
 *
 * Hierarchy:
 * - Level 0 (Index 0 — Root Anchor): Air-gapped master anchor. Never used for routine challenge signing.
 * - Level 1 (Index 1 — Public Persona): Default active signer for `iyouauth://sign` OOB challenges, `iyou_poly`, and `iyou_name`.
 * - Level 2+ (Index 2..N — Contextual Personas): Derived pseudonymous personas for `iyou_wun`, `iyou_chat`, etc.
 */
@Serializable
data class Persona(
    val level: Int,
    val index: Long,
    val didKey: String,
    val label: String,
    val handle: String? = null,
    val nip05: String? = null,
    @SerialName("is_dependent_leaf")
    val isDependentLeaf: Boolean = false,
    @SerialName("nostr_pubkey_hex")
    val nostrPubkeyHex: String? = null,
    val active: Boolean = true,
    @SerialName("is_system_reserved")
    val isSystemReserved: Boolean = false,
    /**
     * Stable persona identity (`profile_id` on the wire). Unlike `didKey`, this
     * survives `iyou_home` re-indexing a colliding burner to a new derivation
     * index, so manifest reconciliation keys on it first.
     */
    val profileId: String = defaultProfileId(index)
) {
    val id: String get() = didKey

    val isRootAnchor: Boolean get() = level == 0 || index == 0L || isSystemReserved

    val isPublicPersona: Boolean get() = level == 1 && index == 1L && !isSystemReserved

    /**
     * Canonical RFC-007 §2 operational persona tier label.
     */
    val tierLabel: String
        get() = when {
            isRootAnchor -> "L0 Anchor"
            level == 1 -> "L1 Primary"
            level == 2 -> "L2 Alias"
            level == 3 -> "L3 Accredited Role"
            level == 4 -> "L4 Commerce"
            else -> "L$level Alias"
        }

    companion object {
        /** Default stable `profileId` when a caller does not supply one. */
        fun defaultProfileId(index: Long): String = when (index) {
            0L -> "anchor"
            1L -> "primary"
            else -> "persona-$index"
        }

        /** Canonical RFC-006 handle regex: 3 to 30 ASCII letters, digits, underscores, or hyphens. */
        const val HANDLE_PATTERN = "^[a-zA-Z0-9_-]{3,30}$"
        private val handleRegex = Regex(HANDLE_PATTERN)

        /** Canonical RFC-007 Secp256k1 x-only Nostr pubkey regex: 64 lowercase hex characters. */
        const val NOSTR_PUBKEY_HEX_PATTERN = "^[0-9a-f]{64}$"
        private val nostrPubkeyHexRegex = Regex(NOSTR_PUBKEY_HEX_PATTERN)

        /**
         * Normalizes and validates a genuine Secp256k1 x-only Nostr public key hex string (RFC-007 §2.2).
         * Trims whitespace, lowercases using `Locale.ROOT`, and validates strictly against `^[0-9a-f]{64}$`.
         * Never derives from Ed25519 `did:key:z6Mk...` bytes; returns `null` when absent or malformed.
         */
        fun normalizeNostrPubkeyHex(raw: String?): String? {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return normalized.takeIf { nostrPubkeyHexRegex.matches(it) }
        }

        /**
         * Normalizes and validates an RFC-006 persona handle.
         * Leading `@` is stripped and `nip05` is derived as `<handle>@iyou.me`.
         * Returns `(null, null)` for null or blank input.
         */
        fun normalizeHandle(raw: String?): Pair<String?, String?> {
            if (raw == null) return Pair(null, null)
            var trimmed = raw.trim()
            if (trimmed.startsWith("@")) {
                trimmed = trimmed.removePrefix("@")
            }
            if (trimmed.isEmpty()) return Pair(null, null)
            if (!handleRegex.matches(trimmed)) {
                throw EnclaveError.InvalidHandle(
                    "Handle must be 3–30 characters using letters, numbers, underscores, or hyphens."
                )
            }
            return Pair(trimmed, "$trimmed@iyou.me")
        }

        /**
         * Lenient normalization for inbound manifest/sync handles (strips leading `@`, derives `nip05` if omitted).
         */
        fun sanitizeInboundHandle(rawHandle: String?, rawNip05: String?): Pair<String?, String?> {
            val cleanNip05 = rawNip05?.trim()?.takeIf { it.isNotEmpty() }
            var trimmed = rawHandle?.trim().orEmpty()
            if (trimmed.startsWith("@")) {
                trimmed = trimmed.removePrefix("@")
            }
            if (trimmed.isEmpty()) {
                return Pair(null, cleanNip05)
            }
            return Pair(trimmed, cleanNip05 ?: "$trimmed@iyou.me")
        }
    }
}
