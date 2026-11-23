package me.iyou.mobile.core.domain.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Model representing a portable W3C Verifiable Credential stored in the Pocket Enclave pocket.
 * Strictly 1:1 parity with iyou_mobile_swift StoredCredential.
 */
@Serializable
data class StoredCredential(
    val id: String,
    val credentialType: String,
    val title: String,
    val issuerDid: String,
    val subjectDid: String,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long? = null,
    val rawVcJson: String
) {
    val isExpired: Boolean
        get() = expiresAtEpochMs != null && System.currentTimeMillis() > expiresAtEpochMs

    val formattedValidity: String
        get() {
            if (isExpired) return "Expired"
            val exp = expiresAtEpochMs ?: return "Permanent / No Expiry"
            val formatter = SimpleDateFormat("MMM dd, yyyy", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return "Valid until ${formatter.format(Date(exp))}"
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Parse from standard W3C Verifiable Credential JSON string.
         */
        fun parse(rawJson: String): StoredCredential {
            val element = try {
                json.parseToJsonElement(rawJson.trim()).let {
                    if (it is JsonObject) it else throw IllegalArgumentException("Root must be a JSON object")
                }
            } catch (e: Exception) {
                throw EnclaveError.InvalidChallengeUri("Malformed Verifiable Credential JSON: ${e.message}")
            }

            val id = element["id"]?.jsonPrimitive?.content ?: "urn:uuid:${UUID.randomUUID()}"

            // Extract type
            var credentialType = "generic.verifiable.credential"
            val typeElement = element["type"]
            if (typeElement != null) {
                if (typeElement is kotlinx.serialization.json.JsonArray) {
                    val types = typeElement.mapNotNull { it.jsonPrimitive.content }
                    val specific = types.firstOrNull { it != "VerifiableCredential" }
                    if (specific != null) {
                        credentialType = specific
                    } else if (types.isNotEmpty()) {
                        credentialType = types.first()
                    }
                } else {
                    credentialType = typeElement.jsonPrimitive.content
                }
            }

            // Extract credentialSubject
            val subjectObj = element["credentialSubject"]?.let {
                if (it is JsonObject) it else null
            }
            val subjectDid = subjectObj?.get("id")?.jsonPrimitive?.content
                ?: element["subjectDid"]?.jsonPrimitive?.content
                ?: ""

            // Extract title
            val title = element["title"]?.jsonPrimitive?.content
                ?: element["name"]?.jsonPrimitive?.content
                ?: subjectObj?.get("title")?.jsonPrimitive?.content
                ?: subjectObj?.get("name")?.jsonPrimitive?.content
                ?: credentialType

            // Extract issuer
            val issuerElement = element["issuer"]
            var issuerDid = ""
            if (issuerElement != null) {
                if (issuerElement is JsonObject) {
                    issuerDid = issuerElement["id"]?.jsonPrimitive?.content ?: ""
                } else {
                    issuerDid = issuerElement.jsonPrimitive.content
                }
            }

            // Extract issuanceDate
            var issuedAtEpochMs = System.currentTimeMillis()
            val issuanceStr = element["issuanceDate"]?.jsonPrimitive?.content
            if (issuanceStr != null) {
                issuedAtEpochMs = try {
                    Instant.parse(issuanceStr).toEpochMilli()
                } catch (_: Exception) {
                    System.currentTimeMillis()
                }
            } else {
                element["issuedAtEpoch"]?.jsonPrimitive?.content?.toLongOrNull()?.let {
                    issuedAtEpochMs = it * 1000L
                }
            }

            // Extract expirationDate
            var expiresAtEpochMs: Long? = null
            val expirationStr = element["expirationDate"]?.jsonPrimitive?.content
            if (expirationStr != null) {
                expiresAtEpochMs = try {
                    Instant.parse(expirationStr).toEpochMilli()
                } catch (_: Exception) {
                    null
                }
            } else {
                element["expiresAtEpoch"]?.jsonPrimitive?.content?.toLongOrNull()?.let {
                    expiresAtEpochMs = it * 1000L
                }
            }

            return StoredCredential(
                id = id,
                credentialType = credentialType,
                title = title,
                issuerDid = issuerDid,
                subjectDid = subjectDid,
                issuedAtEpochMs = issuedAtEpochMs,
                expiresAtEpochMs = expiresAtEpochMs,
                rawVcJson = rawJson
            )
        }
    }
}
