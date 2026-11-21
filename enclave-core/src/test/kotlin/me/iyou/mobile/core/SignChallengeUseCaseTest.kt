package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.MobileVerifyResponse
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.domain.usecases.DefaultSignChallengeUseCase
import me.iyou.mobile.core.network.IdpVerifyClient
import org.junit.jupiter.api.Test
import java.net.URI
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MockIdpVerifyClient(
    var responseMode: ResponseMode = ResponseMode.SUCCESS
) : IdpVerifyClient {
    enum class ResponseMode {
        SUCCESS,
        EXPIRED_OR_REPLAYED_400,
        SIGNATURE_MISMATCH_401,
        AIRLOCK_BLOCKED_403
    }

    override suspend fun verify(
        idpOrigin: URI,
        presentation: VerifiablePresentation,
        challenge: String
    ): MobileVerifyResponse {
        return when (responseMode) {
            ResponseMode.SUCCESS -> MobileVerifyResponse(solved = true)
            ResponseMode.EXPIRED_OR_REPLAYED_400 -> throw EnclaveError.ChallengeExpired
            ResponseMode.SIGNATURE_MISMATCH_401 -> throw EnclaveError.SignatureMismatch
            ResponseMode.AIRLOCK_BLOCKED_403 -> throw EnclaveError.AirlockBlocked("System gate enabled: RFC-002 invitation required.")
        }
    }
}

class SignChallengeUseCaseTest {

    private suspend fun setupUseCase(): Triple<DefaultSignChallengeUseCase, EnclaveSessionManager, MockIdpVerifyClient> {
        val sessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val seedStore = InMemorySeedStore()
        val dummy = ByteArray(32) { 0x99.toByte() }
        val seed = SecureSeedBuffer(dummy)
        sessionManager.storeSeed(seed, seedStore)

        val bridge = DeterministicMockDidRustBridge()
        val idpClient = MockIdpVerifyClient()
        val useCase = DefaultSignChallengeUseCase(
            sessionManager = sessionManager,
            cryptoBridge = bridge,
            idpClient = idpClient
        )
        return Triple(useCase, sessionManager, idpClient)
    }

    @Test
    fun testRootAnchorRestricted() = runBlocking {
        val (useCase, _, _) = setupUseCase()
        val rootAnchorPersona = Persona(level = 0, index = 0, didKey = "did:key:z6MkRootAnchor", label = "Root Master")
        val challenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me")
        )

        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            useCase.execute(challenge, rootAnchorPersona)
        }
    }

    @Test
    fun testLevel1PublicPersonaSigningSuccess() = runBlocking {
        val (useCase, _, idpClient) = setupUseCase()
        idpClient.responseMode = MockIdpVerifyClient.ResponseMode.SUCCESS

        val publicPersona = Persona(level = 1, index = 1, didKey = "did:key:z6MkPublicPersona", label = "Public Persona")
        val challenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me")
        )

        val response = useCase.execute(challenge, publicPersona)
        assertTrue(response.solved)
    }

    @Test
    fun testExpiredChallengeRejection() = runBlocking {
        val (useCase, _, _) = setupUseCase()
        val publicPersona = Persona(level = 1, index = 1, didKey = "did:key:z6MkPublicPersona", label = "Public Persona")
        val expiredChallenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me"),
            createdAtEpochMs = System.currentTimeMillis() - 305_000L
        )

        assertFailsWith<EnclaveError.ChallengeExpired> {
            useCase.execute(expiredChallenge, publicPersona)
        }
    }

    @Test
    fun testIdpRejections() = runBlocking {
        val (useCase, _, idpClient) = setupUseCase()
        val publicPersona = Persona(level = 1, index = 1, didKey = "did:key:z6MkPublicPersona", label = "Public Persona")
        val challenge = AuthChallenge(challengeId = UUID.randomUUID(), idpOrigin = URI.create("https://idp.iyou.me"))

        // 401
        idpClient.responseMode = MockIdpVerifyClient.ResponseMode.SIGNATURE_MISMATCH_401
        assertFailsWith<EnclaveError.SignatureMismatch> {
            useCase.execute(challenge, publicPersona)
        }

        // 403
        idpClient.responseMode = MockIdpVerifyClient.ResponseMode.AIRLOCK_BLOCKED_403
        assertFailsWith<EnclaveError.AirlockBlocked> {
            useCase.execute(challenge, publicPersona)
        }
    }
}
