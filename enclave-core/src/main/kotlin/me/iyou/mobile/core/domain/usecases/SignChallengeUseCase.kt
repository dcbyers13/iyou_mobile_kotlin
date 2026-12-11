package me.iyou.mobile.core.domain.usecases

import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.MobileVerifyResponse
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.network.IdpVerifyClient

interface SignChallengeUseCase {
    suspend fun execute(challenge: AuthChallenge, persona: Persona): MobileVerifyResponse
}

class DefaultSignChallengeUseCase(
    private val sessionManager: EnclaveSessionManager,
    private val cryptoBridge: DidRustBridge,
    private val idpClient: IdpVerifyClient
) : SignChallengeUseCase {

    override suspend fun execute(challenge: AuthChallenge, persona: Persona): MobileVerifyResponse {
        // 1. Structural domain guard: Level 0 master anchor must never sign routine challenges
        if (persona.isRootAnchor || persona.level <= 0 || persona.index <= 0L) {
            throw EnclaveError.RootAnchorRestricted
        }

        // 2. Enforce 300s challenge TTL
        if (challenge.isExpired()) {
            throw EnclaveError.ChallengeExpired
        }

        // 3. Obtain unlocked root seed from memory session manager
        val seed = sessionManager.getUnlockedSeed()

        // `ch` must reach the VP and `/auth/mobile-verify/` exactly as the IdP issued it:
        // a lowercase UUID string. Normalize explicitly regardless of inbound casing.
        val normalizedChallenge = challenge.challengeIdString.trim().lowercase()

        // 4. Construct Verifiable Presentation via UniFFI bridge
        val vp = cryptoBridge.signPresentation(
            seed = seed,
            persona = persona,
            challenge = normalizedChallenge,
            idpOrigin = challenge.idpOrigin.toString()
        )

        // 5. POST to IdP /auth/mobile-verify/ with RFC-007 persona metadata and map response
        return idpClient.verify(
            idpOrigin = challenge.idpOrigin,
            presentation = vp,
            challenge = normalizedChallenge,
            persona = persona
        )
    }
}
