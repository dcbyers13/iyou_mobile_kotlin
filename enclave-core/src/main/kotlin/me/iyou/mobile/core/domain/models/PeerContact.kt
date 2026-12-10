package me.iyou.mobile.core.domain.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Peer trust tiers matching `iyou_home`'s `TrustLevel` enum and RFC-007 §2 & §7 canonical badges.
 */
@Serializable
enum class PeerTrustLevel(val badge: String) {
    @SerialName("Level0")
    LEVEL0("Inner Circle · 0"),

    @SerialName("Level0_5")
    LEVEL0_5("Trusted Alliance · 0.5"),

    @SerialName("Level1")
    LEVEL1("Peer · 1")
}

/**
 * Sovereign peer contact record with 1:1 schema parity to `iyou_home`'s `contacts.json`.
 */
@Serializable
data class PeerContact(
    @SerialName("peer_id")
    val peerId: String,

    @SerialName("display_name")
    val displayName: String,

    val handle: String? = null,

    val nip05: String? = null,

    @SerialName("trust_level")
    val trustLevel: PeerTrustLevel = PeerTrustLevel.LEVEL1,

    @SerialName("disclosed_aliases")
    val disclosedAliases: List<String> = emptyList(),

    @SerialName("attestation_receipt")
    val attestationReceipt: String? = null,

    val badge: String? = null,

    @SerialName("is_mutual")
    val isMutual: Boolean = false,

    @SerialName("nostr_pubkey_hex")
    val nostrPubkeyHex: String? = null,

    @SerialName("revoked_at")
    val revokedAt: Long? = null,

    @SerialName("created_at")
    val createdAt: Long = System.currentTimeMillis() / 1000,

    @SerialName("updated_at")
    val updatedAt: Long = System.currentTimeMillis() / 1000
) {
    val id: String get() = peerId
    val isRevoked: Boolean get() = revokedAt != null
}

/**
 * Root JSON envelope matching `{"contacts": [...]}` in `iyou_home`.
 */
@Serializable
data class ContactFileEnvelope(
    val contacts: List<PeerContact> = emptyList()
)
