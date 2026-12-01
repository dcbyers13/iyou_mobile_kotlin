package me.iyou.mobile.core.domain.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
    val active: Boolean = true
) {
    val id: String get() = didKey

    val isRootAnchor: Boolean get() = level == 0 || index == 0L

    val isPublicPersona: Boolean get() = level == 1 && index == 1L

    companion object {
        /** Canonical RFC-006 handle regex: 3 to 30 ASCII letters, digits, underscores, or hyphens. */
        const val HANDLE_PATTERN = "^[a-zA-Z0-9_-]{3,30}$"
        private val handleRegex = Regex(HANDLE_PATTERN)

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
