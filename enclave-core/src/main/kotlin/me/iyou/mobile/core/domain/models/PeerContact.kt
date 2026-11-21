package me.iyou.mobile.core.domain.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Peer trust tiers matching `iyou_home`'s `TrustLevel` enum verbatim.
 */
@Serializable
enum class PeerTrustLevel(val badge: String) {
    @SerialName("Level0")
    LEVEL0("Inner Circle"),

    @SerialName("Level0_5")
    LEVEL0_5("Trusted Alliance"),

    @SerialName("Level1")
    LEVEL1("Peer")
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

    @SerialName("trust_level")
    val trustLevel: PeerTrustLevel = PeerTrustLevel.LEVEL1,

    @SerialName("disclosed_aliases")
    val disclosedAliases: List<String> = emptyList(),

    @SerialName("attestation_receipt")
    val attestationReceipt: String? = null,

    val badge: String? = null,

    @SerialName("is_mutual")
    val isMutual: Boolean = false,

    @SerialName("created_at")
    val createdAt: Long = System.currentTimeMillis() / 1000,

    @SerialName("updated_at")
    val updatedAt: Long = System.currentTimeMillis() / 1000
) {
    val id: String get() = peerId
}

/**
 * Root JSON envelope matching `{"contacts": [...]}` in `iyou_home`.
 */
@Serializable
data class ContactFileEnvelope(
    val contacts: List<PeerContact> = emptyList()
)
