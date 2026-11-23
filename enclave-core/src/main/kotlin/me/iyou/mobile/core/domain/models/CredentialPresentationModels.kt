package me.iyou.mobile.core.domain.models

import kotlinx.serialization.Serializable

/**
 * Inbound credential import proposal from `iyoucred://import?vc=...`.
 */
@Serializable
data class CredentialImportProposal(
    val vcJson: String,
    val rawUri: String = ""
)

/**
 * Selective presentation request from `iyoucred://present?challenge=...&type=...&callback=...`.
 */
@Serializable
data class CredentialPresentationRequest(
    val challenge: String,
    val credentialType: String,
    val callbackUrl: String,
    val rawUri: String = ""
)
