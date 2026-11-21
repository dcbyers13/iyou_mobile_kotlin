package me.iyou.mobile.core.domain.models

import kotlinx.serialization.Serializable

/**
 * RFC-002 Airlock invitation token model.
 *
 * Universal Link format:
 * `https://iyou.me/airlock/?invite=<base64url_token>`
 */
@Serializable
data class AirlockInvite(
    val rawToken: String,
    val sponsorDid: String,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val scope: String = "sovereign:airlock:v1"
) {
    val id: String get() = rawToken

    fun isValid(referenceEpochMs: Long = System.currentTimeMillis()): Boolean {
        return referenceEpochMs <= expiresAtEpochMs
    }
}
