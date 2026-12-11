package me.iyou.mobile.core

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.MobileVerifyRequest
import me.iyou.mobile.core.domain.models.MobileVerifyResponse
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.PresentationProof
import me.iyou.mobile.core.domain.models.VerifiablePresentation
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.domain.usecases.DefaultSignChallengeUseCase
import me.iyou.mobile.core.network.DefaultIdpVerifyClient
import me.iyou.mobile.core.network.IdpVerifyClient
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

    var lastPresentation: VerifiablePresentation? = null
    var lastChallenge: String? = null
    var lastPersona: Persona? = null
    var verifyCallCount: Int = 0

    override suspend fun verify(
        idpOrigin: URI,
        presentation: VerifiablePresentation,
        challenge: String,
        persona: Persona?
    ): MobileVerifyResponse {
        verifyCallCount += 1
        lastPresentation = presentation
        lastChallenge = challenge
        lastPersona = persona
        return when (responseMode) {
            ResponseMode.SUCCESS -> MobileVerifyResponse(solved = true)
            ResponseMode.EXPIRED_OR_REPLAYED_400 -> throw EnclaveError.ChallengeExpired
            ResponseMode.SIGNATURE_MISMATCH_401 -> throw EnclaveError.SignatureMismatch
            ResponseMode.AIRLOCK_BLOCKED_403 -> throw EnclaveError.AirlockBlocked("System gate enabled: RFC-002 invitation required.")
        }
    }
}

class SignChallengeUseCaseTest {

    private val validSecp256k1HexLower = "e8a1f2c4b69d801247a3e5c9b7d8f1e2a3b4c5d6e7f8091a2b3c4d5e6f7a8b9c"
    private val validSecp256k1HexMixed = "  E8A1F2C4B69D801247A3E5C9B7D8F1E2A3B4C5D6E7F8091A2B3C4D5E6F7A8B9C \n"

    private suspend fun setupUseCase(
        idpClient: IdpVerifyClient = MockIdpVerifyClient()
    ): Triple<DefaultSignChallengeUseCase, EnclaveSessionManager, IdpVerifyClient> {
        val sessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val seedStore = InMemorySeedStore()
        val dummy = ByteArray(32) { 0x99.toByte() }
        val seed = SecureSeedBuffer(dummy)
        sessionManager.storeSeed(seed, seedStore)

        val bridge = DeterministicMockDidRustBridge()
        val useCase = DefaultSignChallengeUseCase(
            sessionManager = sessionManager,
            cryptoBridge = bridge,
            idpClient = idpClient
        )
        return Triple(useCase, sessionManager, idpClient)
    }

    private fun samplePresentation(holderDid: String, challenge: String = "ch-1234"): VerifiablePresentation {
        return VerifiablePresentation(
            holder = holderDid,
            challenge = challenge,
            issuer = holderDid,
            proof = PresentationProof(
                created = "2026-12-09T18:00:00Z",
                verificationMethod = "$holderDid#$holderDid",
                challenge = challenge,
                proofValue = "zMockSig1234"
            )
        )
    }

    @Test
    fun testRootAnchorRestricted() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val (useCase, _, _) = setupUseCase(mockClient)
        val rootAnchorPersona = Persona(
            level = 0,
            index = 0,
            didKey = "did:key:z6MkRootAnchor",
            label = "Root Master",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val challenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me")
        )

        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            useCase.execute(challenge, rootAnchorPersona)
        }
        assertEquals(0, mockClient.verifyCallCount)
    }

    @Test
    fun testSystemReservedAndZeroIndexPersonasAreRejectedForOobLogin() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val (useCase, _, _) = setupUseCase(mockClient)
        val challenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me")
        )

        val zeroIndexPersona = Persona(
            level = 1,
            index = 0,
            didKey = "did:key:z6MkZeroIndex",
            label = "Zero Index",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val reservedPersona = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkSystemReserved",
            label = "Reserved Anchor",
            nostrPubkeyHex = validSecp256k1HexLower,
            isSystemReserved = true
        )

        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            useCase.execute(challenge, zeroIndexPersona)
        }
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            useCase.execute(challenge, reservedPersona)
        }
        assertEquals(0, mockClient.verifyCallCount)
    }

    @Test
    fun testLevel1PublicPersonaSigningSuccess() = runBlocking {
        val mockClient = MockIdpVerifyClient(MockIdpVerifyClient.ResponseMode.SUCCESS)
        val (useCase, _, _) = setupUseCase(mockClient)

        val publicPersona = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkPublicPersona",
            label = "Public Persona",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val challenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me")
        )

        val response = useCase.execute(challenge, publicPersona)
        assertTrue(response.solved)
        assertEquals(publicPersona, mockClient.lastPersona)
    }

    @Test
    fun testUppercaseChallengeIsNormalizedToLowercaseForPresentationAndVerify() = runBlocking {
        val mockClient = MockIdpVerifyClient(MockIdpVerifyClient.ResponseMode.SUCCESS)
        val (useCase, _, _) = setupUseCase(mockClient)
        val publicPersona = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkPublicPersona",
            label = "Public Persona",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        // Build via the primary (string) constructor so casing/whitespace reach the
        // use case un-normalized, as they could from a persisted/hand-built challenge.
        val challenge = AuthChallenge(
            challengeIdString = "  A1B2C3D4-E5F6-4789-ABCD-EF0123456789  ",
            idpOriginString = "https://idp.iyou.me"
        )
        val expectedLowercase = "a1b2c3d4-e5f6-4789-abcd-ef0123456789"

        val response = useCase.execute(challenge, publicPersona)

        assertTrue(response.solved)
        // POSTed to `/auth/mobile-verify/`:
        assertEquals(expectedLowercase, mockClient.lastChallenge)
        // Embedded in the W3C Verifiable Presentation and its proof:
        assertEquals(expectedLowercase, mockClient.lastPresentation?.challenge)
        assertEquals(expectedLowercase, mockClient.lastPresentation?.proof?.challenge)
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
        val mockClient = MockIdpVerifyClient()
        val (useCase, _, _) = setupUseCase(mockClient)
        val publicPersona = Persona(level = 1, index = 1, didKey = "did:key:z6MkPublicPersona", label = "Public Persona")
        val challenge = AuthChallenge(challengeId = UUID.randomUUID(), idpOrigin = URI.create("https://idp.iyou.me"))

        // 401
        mockClient.responseMode = MockIdpVerifyClient.ResponseMode.SIGNATURE_MISMATCH_401
        assertFailsWith<EnclaveError.SignatureMismatch> {
            useCase.execute(challenge, publicPersona)
        }

        // 403
        mockClient.responseMode = MockIdpVerifyClient.ResponseMode.AIRLOCK_BLOCKED_403
        assertFailsWith<EnclaveError.AirlockBlocked> {
            useCase.execute(challenge, publicPersona)
        }
    }

    @Test
    fun testPayloadBuilderAttachesNormalizedSecp256k1AndLevelForMatchingL1AndL2Personas() {
        val client = DefaultIdpVerifyClient()

        val l1Persona = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkL1PrimaryDid",
            label = "Public Persona",
            nostrPubkeyHex = validSecp256k1HexMixed
        )
        val l1Vp = samplePresentation(holderDid = l1Persona.didKey, challenge = "challenge-l1")
        val l1Json = Json.parseToJsonElement(
            client.encodeRequestPayload(l1Vp, "challenge-l1", l1Persona)
        ).jsonObject

        assertEquals(validSecp256k1HexLower, l1Json["nostr_pubkey_hex"]?.jsonPrimitive?.content)
        assertEquals(1, l1Json["derivation_level"]?.jsonPrimitive?.int)

        // L2 contextual persona with derivation index 5 must emit derivation_level == 2 (not 5)
        val l2Persona = Persona(
            level = 2,
            index = 5,
            didKey = "did:key:z6MkL2ContextualDid",
            label = "Work Alias",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val l2Vp = samplePresentation(holderDid = l2Persona.didKey, challenge = "challenge-l2")
        val l2Json = Json.parseToJsonElement(
            client.encodeRequestPayload(l2Vp, "challenge-l2", l2Persona)
        ).jsonObject

        assertEquals(validSecp256k1HexLower, l2Json["nostr_pubkey_hex"]?.jsonPrimitive?.content)
        assertEquals(2, l2Json["derivation_level"]?.jsonPrimitive?.int)

        // L4 operational persona also emits derivation_level == 4
        val l4Persona = Persona(
            level = 4,
            index = 7,
            didKey = "did:key:z6MkL4CommerceDid",
            label = "Storefront",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val l4Vp = samplePresentation(holderDid = l4Persona.didKey, challenge = "challenge-l4")
        val l4Json = Json.parseToJsonElement(
            client.encodeRequestPayload(l4Vp, "challenge-l4", l4Persona)
        ).jsonObject

        assertEquals(validSecp256k1HexLower, l4Json["nostr_pubkey_hex"]?.jsonPrimitive?.content)
        assertEquals(4, l4Json["derivation_level"]?.jsonPrimitive?.int)
    }

    @Test
    fun testPayloadBuilderOmitsBothFieldsWhenPersonaDidDoesNotMatchVpHolder() {
        val client = DefaultIdpVerifyClient()
        val persona = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkSelectedPersonaDid",
            label = "Public Persona",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val vpWithDifferentHolder = samplePresentation(
            holderDid = "did:key:z6MkDifferentHolderDid",
            challenge = "challenge-mismatch"
        )

        val payload = MobileVerifyRequest.build(vpWithDifferentHolder, "challenge-mismatch", persona)
        assertNull(payload.nostrPubkeyHex)
        assertNull(payload.derivationLevel)

        val encoded = Json.parseToJsonElement(
            client.encodeRequestPayload(vpWithDifferentHolder, "challenge-mismatch", persona)
        ).jsonObject
        assertFalse(encoded.containsKey("nostr_pubkey_hex"))
        assertFalse(encoded.containsKey("derivation_level"))
    }

    @Test
    fun testPayloadBuilderAndClientRejectOrOmitLevel0AndOutOfRangeLevels() = runBlocking {
        val client = DefaultIdpVerifyClient()

        val l0ByLevel = Persona(
            level = 0,
            index = 0,
            didKey = "did:key:z6MkRootAnchorL0",
            label = "Root Anchor",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val l0ByIndex = Persona(
            level = 1,
            index = 0,
            didKey = "did:key:z6MkRootAnchorIdx0",
            label = "Root Anchor",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val l0ByReserved = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkRootAnchorReserved",
            label = "Root Anchor",
            nostrPubkeyHex = validSecp256k1HexLower,
            isSystemReserved = true
        )

        for (l0 in listOf(l0ByLevel, l0ByIndex, l0ByReserved)) {
            val vp = samplePresentation(holderDid = l0.didKey, challenge = "challenge-l0")
            val encoded = Json.parseToJsonElement(
                client.encodeRequestPayload(vp, "challenge-l0", l0)
            ).jsonObject
            assertFalse(encoded.containsKey("nostr_pubkey_hex"), "L0 must omit nostr_pubkey_hex")
            assertFalse(encoded.containsKey("derivation_level"), "L0 must omit derivation_level")

            assertFailsWith<EnclaveError.RootAnchorRestricted> {
                client.verify(URI.create("https://idp.iyou.me"), vp, "challenge-l0", l0)
            }
        }

        // Level outside 1..4 (e.g. 5) must omit derivation_level
        val level5Persona = Persona(
            level = 5,
            index = 5,
            didKey = "did:key:z6MkOutOfRangeL5",
            label = "Unsupported Level",
            nostrPubkeyHex = validSecp256k1HexLower
        )
        val l5Vp = samplePresentation(holderDid = level5Persona.didKey, challenge = "challenge-l5")
        val l5Json = Json.parseToJsonElement(
            client.encodeRequestPayload(l5Vp, "challenge-l5", level5Persona)
        ).jsonObject
        assertFalse(l5Json.containsKey("derivation_level"))
    }

    @Test
    fun testPayloadBuilderOmitsMalformedOrMissingSecp256k1WithoutDerivingFromEd25519() {
        val client = DefaultIdpVerifyClient()
        val malformedKeys = listOf(
            null,
            "",
            "   ",
            "a1b2c3d4", // short hex
            "02$validSecp256k1HexLower", // 66-char compressed pubkey (must be 64-char x-only)
            "0x$validSecp256k1HexLower", // 0x prefix
            "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz", // non-hex
            "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq", // bech32 instead of hex
            "did:key:z6MkujsSdMm1j7QqUNaZo8U8kkcJNfFNikUQYJzmZX4wwgND" // Ed25519 DID
        )

        for (badKey in malformedKeys) {
            val persona = Persona(
                level = 1,
                index = 1,
                didKey = "did:key:z6MkujsSdMm1j7QqUNaZo8U8kkcJNfFNikUQYJzmZX4wwgND",
                label = "Legacy Persona",
                nostrPubkeyHex = badKey
            )
            val vp = samplePresentation(holderDid = persona.didKey, challenge = "challenge-legacy")
            val encoded = Json.parseToJsonElement(
                client.encodeRequestPayload(vp, "challenge-legacy", persona)
            ).jsonObject

            assertFalse(
                encoded.containsKey("nostr_pubkey_hex"),
                "Malformed/missing key '$badKey' must omit nostr_pubkey_hex without deriving from Ed25519"
            )
            assertEquals(1, encoded["derivation_level"]?.jsonPrimitive?.int)
        }
    }

    @Test
    fun testEndToEndHttpMobileVerifyPostsRfc007Fields() = runBlocking {
        val capturedBody = AtomicReference<String>()
        val capturedPath = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/auth/mobile-verify/") { exchange ->
            capturedPath.set(exchange.requestURI.path)
            val body = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            capturedBody.set(body)
            val resp = """{"solved":true}""".toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, resp.size.toLong())
            exchange.responseBody.use { it.write(resp) }
        }
        server.start()

        try {
            val liveClient = DefaultIdpVerifyClient()
            val (useCase, _, _) = setupUseCase(liveClient)
            val persona = Persona(
                level = 2,
                index = 3,
                didKey = "did:key:z6Mk99999999idx3",
                label = "Contextual Alias",
                nostrPubkeyHex = validSecp256k1HexMixed
            )
            val challengeUuid = UUID.randomUUID()
            val challenge = AuthChallenge(
                challengeId = challengeUuid,
                idpOrigin = URI.create("http://127.0.0.1:${server.address.port}")
            )

            val response = useCase.execute(challenge, persona)
            assertTrue(response.solved)
            assertEquals("/auth/mobile-verify/", capturedPath.get())

            val postedJson = Json.parseToJsonElement(capturedBody.get()).jsonObject
            assertEquals(challengeUuid.toString(), postedJson["challenge"]?.jsonPrimitive?.content)
            assertEquals(validSecp256k1HexLower, postedJson["nostr_pubkey_hex"]?.jsonPrimitive?.content)
            assertEquals(2, postedJson["derivation_level"]?.jsonPrimitive?.int)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun testRfc007LexiconTrustBadgesAndPersonaTierLabels() {
        assertEquals("Inner Circle · 0", PeerTrustLevel.LEVEL0.badge)
        assertEquals("Trusted Alliance · 0.5", PeerTrustLevel.LEVEL0_5.badge)
        assertEquals("Peer · 1", PeerTrustLevel.LEVEL1.badge)

        assertEquals("L0 Anchor", Persona(level = 0, index = 0, didKey = "did:key:z6Mk0", label = "Root").tierLabel)
        assertEquals("L1 Primary", Persona(level = 1, index = 1, didKey = "did:key:z6Mk1", label = "Public").tierLabel)
        assertEquals("L2 Alias", Persona(level = 2, index = 2, didKey = "did:key:z6Mk2", label = "Alias").tierLabel)
        assertEquals("L3 Accredited Role", Persona(level = 3, index = 3, didKey = "did:key:z6Mk3", label = "Role").tierLabel)
        assertEquals("L4 Commerce", Persona(level = 4, index = 4, didKey = "did:key:z6Mk4", label = "Shop").tierLabel)
    }
}
