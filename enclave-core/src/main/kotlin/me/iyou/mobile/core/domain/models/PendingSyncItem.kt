package me.iyou.mobile.core.domain.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
) {
    companion object {
        /**
         * Builds a canonical `persona_update` outbox item carrying `handle` and `nip05`
         * for `iyou_home`'s `import_mobile_delta` ingestion and `profile_sync` broadcast.
         * Strictly rejects Level 0 (`derivationIndex <= 0` or `level <= 0`).
         */
        fun personaUpdate(
            derivationIndex: Long,
            level: Int,
            did: String,
            label: String,
            handle: String? = null,
            nip05: String? = null,
            profileId: String? = null,
            active: Boolean = false
        ): PendingSyncItem {
            if (derivationIndex <= 0L || level <= 0) {
                throw EnclaveError.RootAnchorRestricted
            }
            val (cleanHandle, derivedNip05) = Persona.normalizeHandle(handle)
            val resolvedNip05 = nip05?.trim()?.takeIf { it.isNotEmpty() } ?: derivedNip05
            val resolvedProfileId = profileId?.trim()?.takeIf { it.isNotEmpty() }
                ?: Persona.defaultProfileId(derivationIndex)
            val payload = buildJsonObject {
                put("profile_id", resolvedProfileId)
                put("derivation_index", derivationIndex)
                put("did", did)
                put("display_name", label)
                if (cleanHandle != null) {
                    put("handle", cleanHandle)
                }
                put("label", label)
                put("level", level)
                put("name", label)
                put("active", active)
                if (resolvedNip05 != null) {
                    put("nip05", resolvedNip05)
                }
            }.toString()
            return PendingSyncItem(
                kind = SyncItemKind.PERSONA_UPDATE,
                payloadJson = payload
            )
        }
    }
}
