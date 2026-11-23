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
}
