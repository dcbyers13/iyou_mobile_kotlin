package me.iyou.mobile.core.network

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.MobileVerifyRequest
import me.iyou.mobile.core.domain.models.MobileVerifyResponse
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets

interface IdpVerifyClient {
    suspend fun verify(
        idpOrigin: URI,
        presentation: VerifiablePresentation,
        challenge: String,
        persona: Persona? = null
    ): MobileVerifyResponse
}

@OptIn(ExperimentalSerializationApi::class)
class DefaultIdpVerifyClient : IdpVerifyClient {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * Constructs the RFC-007 compliant `/auth/mobile-verify/` request payload.
     */
    fun buildRequestPayload(
        presentation: VerifiablePresentation,
        challenge: String,
        persona: Persona? = null
    ): MobileVerifyRequest {
        return MobileVerifyRequest.build(
            presentation = presentation,
            challenge = challenge,
            persona = persona
        )
    }

    /**
     * Serializes the `/auth/mobile-verify/` payload to JSON, omitting null optional fields.
     */
    fun encodeRequestPayload(
        presentation: VerifiablePresentation,
        challenge: String,
        persona: Persona? = null
    ): String {
        val requestPayload = buildRequestPayload(
            presentation = presentation,
            challenge = challenge,
            persona = persona
        )
        return json.encodeToString(requestPayload)
    }

    override suspend fun verify(
        idpOrigin: URI,
        presentation: VerifiablePresentation,
        challenge: String,
        persona: Persona?
    ): MobileVerifyResponse {
        // Air-Gap Guard: Level 0 Anchor must never be submitted for OOB login
        if (persona != null && (persona.isRootAnchor || persona.level <= 0 || persona.index <= 0L)) {
            throw EnclaveError.RootAnchorRestricted
        }

        var originStr = idpOrigin.toString()
        if (!originStr.endsWith("/")) {
            originStr += "/"
        }
        val endpointUrl = if (originStr.endsWith("auth/mobile-verify/")) {
            URL(originStr)
        } else {
            URL("${originStr}auth/mobile-verify/")
        }

        val connection = (endpointUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json")
        }

        val bodyBytes = encodeRequestPayload(
            presentation = presentation,
            challenge = challenge,
            persona = persona
        ).toByteArray(StandardCharsets.UTF_8)

        connection.outputStream.use { os ->
            os.write(bodyBytes)
            os.flush()
        }

        val statusCode = connection.responseCode
        val isSuccess = statusCode in 200..299
        val inputStream = if (isSuccess) connection.inputStream else connection.errorStream
        val responseBody = inputStream?.use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).readText()
        }.orEmpty()

        when (statusCode) {
            200 -> {
                return try {
                    json.decodeFromString<MobileVerifyResponse>(responseBody)
                } catch (e: Exception) {
                    MobileVerifyResponse(solved = true)
                }
            }
            400 -> throw EnclaveError.ChallengeExpired
            401 -> throw EnclaveError.SignatureMismatch
            403 -> throw EnclaveError.AirlockBlocked(responseBody.ifEmpty { "Pre-Launch Sovereign Airlock active" })
            else -> throw EnclaveError.IdpServerRejected(statusCode, responseBody)
        }
    }
}
