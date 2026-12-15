package me.iyou.mobile.core.domain.usecases

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.MobileVerifyResponse
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import me.iyou.mobile.core.network.IdpVerifyClient
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import java.net.URI
import java.util.UUID

/**
 * A manually entered OOB challenge: either parsed from an `iyouauth://sign` URI
 * (challenge + IdP origin known, so the VP can be POSTed) or a raw challenge UUID
 * (sign/copy only; no origin to submit to).
 */
data class ManualChallenge(
    val challenge: String,
    val idpOrigin: URI? = null,
    val parsedChallenge: AuthChallenge? = null
)

/** Result of signing a manual challenge and POSTing it to `/auth/mobile-verify/`. */
data class ManualChallengeSubmission(
    val response: MobileVerifyResponse,
    val presentation: VerifiablePresentation,
    val challenge: String
)

interface ManualSignChallengeUseCase {
    suspend fun sign(input: String, persona: Persona): VerifiablePresentation
    suspend fun sign(parsed: ManualChallenge, persona: Persona): VerifiablePresentation
    suspend fun signAndSubmit(input: String, persona: Persona): ManualChallengeSubmission
    suspend fun signAndSubmit(parsed: ManualChallenge, persona: Persona): ManualChallengeSubmission
}

/**
 * Signs hand-pasted `iyouauth://sign?...` URIs or raw challenge UUIDs (the Manual
 * Signer dialog) via the UniFFI `did_rust` bridge — never hand-rolled crypto — and
 * optionally POSTs the resulting W3C Verifiable Presentation to the IdP. Mirrors
 * [DefaultSignChallengeUseCase] guards: Level 0 never signs, 300s TTL enforced for
 * URI-parsed challenges, and the challenge is normalized to lowercase UUID form
 * (`.trim().lowercase()`) before signing/submitting.
 */
class DefaultManualSignChallengeUseCase(
    private val sessionManager: EnclaveSessionManager,
    private val cryptoBridge: DidRustBridge,
    private val idpClient: IdpVerifyClient,
    private val deepLinkRouter: DeepLinkRouter = DeepLinkRouter()
) : ManualSignChallengeUseCase {

    /**
     * Loopback cleartext allowance follows the wired [DeepLinkRouter]:
     * `false` (strict HTTPS) in Release, `true` only for debug loopback IdPs.
     */
    val allowLoopbackHttp: Boolean get() = deepLinkRouter.allowLoopbackHttp

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun sign(input: String, persona: Persona): VerifiablePresentation =
        sign(parseManualChallengeInput(input), persona)

    override suspend fun sign(parsed: ManualChallenge, persona: Persona): VerifiablePresentation {
        assertSignablePersona(persona)
        parsed.parsedChallenge?.let { challenge ->
            if (challenge.isExpired()) throw EnclaveError.ChallengeExpired
        }
        val seed = sessionManager.getUnlockedSeed()
        val normalizedChallenge = parsed.challenge.trim().lowercase()
        return cryptoBridge.signPresentation(
            seed = seed,
            persona = persona,
            challenge = normalizedChallenge,
            idpOrigin = parsed.idpOrigin?.toString().orEmpty()
        )
    }

    override suspend fun signAndSubmit(input: String, persona: Persona): ManualChallengeSubmission =
        signAndSubmit(parseManualChallengeInput(input), persona)

    override suspend fun signAndSubmit(parsed: ManualChallenge, persona: Persona): ManualChallengeSubmission {
        assertSignablePersona(persona)
        val origin = parsed.idpOrigin
            ?: throw EnclaveError.InvalidChallengeUri(
                "Raw challenge UUID has no IdP origin to submit to; paste the full iyouauth://sign URI"
            )
        // Defense-in-depth: re-validate the submit origin under the same
        // strict HTTPS policy the router enforces on inbound deep links.
        DeepLinkRouter.validateOrigin(origin, allowLoopbackHttp)
        val normalizedChallenge = parsed.challenge.trim().lowercase()
        val vp = sign(parsed, persona)
        val response = idpClient.verify(
            idpOrigin = origin,
            presentation = vp,
            challenge = normalizedChallenge,
            persona = persona
        )
        return ManualChallengeSubmission(response = response, presentation = vp, challenge = normalizedChallenge)
    }

    /** Serializes a signed VP for clipboard/manual transport. */
    fun encodeVpJson(vp: VerifiablePresentation): String =
        json.encodeToString(VerifiablePresentation.serializer(), vp)

    private fun assertSignablePersona(persona: Persona) {
        if (persona.isRootAnchor || persona.level <= 0 || persona.index <= 0L) {
            throw EnclaveError.RootAnchorRestricted
        }
    }

    /**
     * Parses manual-signer input: a full `iyouauth://sign` URI (via [DeepLinkRouter],
     * which validates scheme/host/origin) or a bare challenge UUID. The challenge is
     * always normalized with `.trim().lowercase()`.
     */
    fun parseManualChallengeInput(inputText: String): ManualChallenge {
        val trimmed = inputText.trim()
        if (trimmed.isEmpty()) {
            throw EnclaveError.InvalidChallengeUri("Empty manual challenge input")
        }
        return if (trimmed.lowercase().startsWith("iyouauth://")) {
            val route = try {
                deepLinkRouter.parse(trimmed)
            } catch (e: EnclaveError) {
                throw e
            } catch (e: Exception) {
                throw EnclaveError.InvalidChallengeUri(e.message ?: "Malformed iyouauth://sign URI")
            }
            if (route !is ParsedRoute.AuthChallengeRoute) {
                throw EnclaveError.InvalidChallengeUri("Expected an iyouauth://sign challenge URI")
            }
            val challenge = route.challenge
            ManualChallenge(
                challenge = challenge.challengeIdString.trim().lowercase(),
                idpOrigin = challenge.idpOrigin,
                parsedChallenge = challenge
            )
        } else {
            val uuid = try {
                UUID.fromString(trimmed.lowercase())
            } catch (_: Exception) {
                throw EnclaveError.InvalidChallengeUri(
                    "Manual input must be an iyouauth://sign URI or a raw challenge UUID"
                )
            }
            ManualChallenge(challenge = uuid.toString().trim().lowercase(), idpOrigin = null)
        }
    }
}
