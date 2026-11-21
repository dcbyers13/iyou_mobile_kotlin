package me.iyou.mobile.core.domain.models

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
 */
@Serializable
data class MobileVerifyRequest(
    val vp: VerifiablePresentation,
    @SerialName("verifiable_presentation")
    val verifiablePresentation: VerifiablePresentation,
    val challenge: String
)

/**
 * Successful response from `POST {idp_origin}/auth/mobile-verify/`.
 */
@Serializable
data class MobileVerifyResponse(
    val solved: Boolean
)
