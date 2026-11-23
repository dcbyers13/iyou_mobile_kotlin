package me.iyou.mobile.core.domain.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Type of item awaiting synchronization with iyou_home desktop.
 */
@Serializable
enum class SyncItemKind {
    @SerialName("contact_upsert")
    CONTACT_UPSERT,

    @SerialName("contact_delete")
    CONTACT_DELETE,

    @SerialName("persona_update")
    PERSONA_UPDATE,

    @SerialName("session_revoke")
    SESSION_REVOCATION,

    @SerialName("credential_import")
    CREDENTIAL_IMPORT,

    @SerialName("credential_delete")
    CREDENTIAL_DELETE,

    @SerialName("generic_action")
    GENERIC_ACTION
}

/**
 * Lightweight platform-agnostic queued sync item model.
 */
@Serializable
data class PendingSyncItem(
    val id: String = UUID.randomUUID().toString(),
    val kind: SyncItemKind,
    @SerialName("payload_json")
    val payloadJson: String,
    @SerialName("created_at_epoch")
    val createdAtEpoch: Long = System.currentTimeMillis() / 1000,
    @SerialName("retry_count")
    val retryCount: Int = 0
)
