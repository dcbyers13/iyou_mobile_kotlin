package me.iyou.mobile.core

import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import org.junit.jupiter.api.Test
import java.net.URI
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeepLinkRouterTest {
    private val router = DeepLinkRouter()

    @Test
    fun testValidChallenge() {
        val challengeId = UUID.randomUUID()
        val nextTarget = "https://iyou.me/dashboard"
        val base64Next = Base64.getEncoder().encodeToString(nextTarget.toByteArray())
        val uriString = "iyouauth://sign?ch=$challengeId&url=https://idp.iyou.me&next=$base64Next"

        val route = router.parse(uriString)
        assertTrue(route is ParsedRoute.AuthChallengeRoute)

        val challenge = route.challenge
        assertEquals(challengeId, challenge.challengeId)
        assertEquals(URI.create("https://idp.iyou.me"), challenge.idpOrigin)
        assertEquals(URI.create(nextTarget), challenge.nextUrl)
        assertFalse(challenge.isExpired())
        assertTrue(challenge.remainingTtl() <= 300.0)
    }

    @Test
    fun testUppercaseChallengeUuidIsNormalizedToLowercase() {
        val expectedLowercase = "a1b2c3d4-e5f6-4789-abcd-ef0123456789"
        // Uppercase `ch` (plus surrounding whitespace, %20-encoded) must be preserved
        // only as its trimmed lowercase canonical form: `iyou_idp` compares verbatim.
        val uriString = "iyouauth://sign?ch=%20A1B2C3D4-E5F6-4789-ABCD-EF0123456789%20&url=https://idp.iyou.me"

        val route = router.parse(uriString)
        assertTrue(route is ParsedRoute.AuthChallengeRoute)

        val challenge = route.challenge
        assertEquals(expectedLowercase, challenge.challengeIdString)
        assertEquals(expectedLowercase, challenge.challengeId.toString())
        assertEquals(UUID.fromString(expectedLowercase), challenge.challengeId)
    }

    @Test
    fun testMissingChallengeUuid() {
        val uriString = "iyouauth://sign?ch=not-a-uuid&url=https://idp.iyou.me"
        assertFailsWith<EnclaveError.InvalidChallengeUri> {
            router.parse(uriString)
        }
    }

    @Test
    fun testRejectInsecureHttpOrigin() {
        val challengeId = UUID.randomUUID()
        val uriString = "iyouauth://sign?ch=$challengeId&url=http://malicious.com"
        assertFailsWith<EnclaveError.InvalidOrigin> {
            router.parse(uriString)
        }
    }

    @Test
    fun testAllowLocalhostDebugHttpOrigin() {
        // Loopback cleartext is a debug-only allowance (`allowLoopbackHttp`,
        // wired from `BuildConfig.DEBUG` in the app); the default router is
        // strict HTTPS and must reject the same origin (Track A test 5).
        val challengeId = UUID.randomUUID()
        val uriString = "iyouauth://sign?ch=$challengeId&url=http://127.0.0.1:8000"
        val route = DeepLinkRouter(allowLoopbackHttp = true).parse(uriString)
        assertTrue(route is ParsedRoute.AuthChallengeRoute)
        assertFailsWith<EnclaveError.InvalidOrigin> {
            router.parse(uriString)
        }
    }

    @Test
    fun testParseAirlockUniversalLink() {
        val inviteToken = "inv_eyJhbGciOiJFZERTQTE5In0"
        val urlString = "https://iyou.me/airlock/?invite=$inviteToken"

        val route = router.parse(urlString)
        assertTrue(route is ParsedRoute.AirlockInviteRoute)
        assertEquals(inviteToken, route.invite.rawToken)
        assertTrue(route.invite.isValid())
    }

    @Test
    fun testChallengeTtlExpiry() {
        val oldEpochMs = System.currentTimeMillis() - 305_000L
        val challenge = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://idp.iyou.me"),
            createdAtEpochMs = oldEpochMs,
            ttlSeconds = 300.0
        )

        assertTrue(challenge.isExpired())
        assertEquals(0.0, challenge.remainingTtl())
    }

    @Test
    fun testParsePairingFrames() {
        val frame1Uri = "iyouhome://pair?frame_id=abc-123&x25519=deadbeef01020304deadbeef01020304deadbeef01020304deadbeef01020304&nonce=0102030405060708090a0b0c&relay=wss%3A%2F%2Frelay.iyou.me&ver=1"
        val route1 = router.parse(frame1Uri)
        assertTrue(route1 is ParsedRoute.PairingFrame1Route)
        assertEquals("abc-123", route1.frame.frameId)
        assertEquals("0102030405060708090a0b0c", route1.frame.nonceHex)

        val frame3Uri = "iyouhome://pair-sealed?frame_id=abc-123&did=did%3Akey%3Az6MkTest&iv=aXZiNjQ%3D&ct=Y2lwaGVydGV4dGI2NA%3D%3D&ver=1"
        val route3 = router.parse(frame3Uri)
        assertTrue(route3 is ParsedRoute.PairingFrame3Route)
        assertEquals("abc-123", route3.sealed.frameId)
        assertEquals("did:key:z6MkTest", route3.sealed.deviceDid)
        assertEquals("aXZiNjQ=", route3.sealed.ivB64)
        assertEquals("Y2lwaGVydGV4dGI2NA==", route3.sealed.ciphertextB64)
    }

    @Test
    fun testParseContactAddDeepLink() {
        val uri = "iyoucontact://add?did=did%3Akey%3Az6MkuAlice&pubkey=02abcdef010203&name=Alice+Wonder&level=1&ver=1"
        val route = router.parse(uri)
        assertTrue(route is ParsedRoute.ContactAddRoute)
        assertEquals("did:key:z6MkuAlice", route.proposal.did)
        assertEquals("Alice Wonder", route.proposal.name)
        assertEquals("02abcdef010203", route.proposal.nostrPubkeyHex)
        assertEquals(1, route.proposal.level)
    }

    @Test
    fun testParseContactAddUniversalLink() {
        val uri = "https://chat.iyou.me/?add=did%3Akey%3Az6MkuBob&name=Bob"
        val route = router.parse(uri)
        assertTrue(route is ParsedRoute.ContactAddRoute)
        assertEquals("did:key:z6MkuBob", route.proposal.did)
        assertEquals("Bob", route.proposal.name)
        assertEquals(1, route.proposal.level)
    }

    @Test
    fun testParseDisclosureCardDeepLink() {
        val cardJson = "{\"issuer_did\":\"did:key:z6MkuIssuer\",\"trust_tier\":\"Level0\"}"
        val uri = "iyoucard://claim?card=%7B%22issuer_did%22%3A%22did%3Akey%3Az6MkuIssuer%22%2C%22trust_tier%22%3A%22Level0%22%7D"
        val route = router.parse(uri)
        assertTrue(route is ParsedRoute.DisclosureCardRoute)
        assertEquals(cardJson, route.cardJson)
    }

    @Test
    fun testParseDependentLeafDeepLinkJson() {
        val uri = "iyouhome://dependent?bundle=%7B%22bundle_version%22%3A%221.0%22%2C%22dependent_id%22%3A%22dep_alice%22%2C%22petname%22%3A%22Alice%22%2C%22did%22%3A%22did%3Akey%3Az6MkuAliceLeaf%22%2C%22guardian_did%22%3A%22did%3Akey%3Az6MkuParent%22%7D"
        val route = router.parse(uri)
        assertTrue(route is ParsedRoute.DependentLeafRoute)
        assertEquals("did:key:z6MkuAliceLeaf", route.bundle.did)
        assertEquals("Alice", route.bundle.petname)
        assertEquals("dep_alice", route.bundle.dependentId)
        assertEquals("did:key:z6MkuParent", route.bundle.guardianDid)
    }

    @Test
    fun testParseDependentLeafDeepLinkQueryParams() {
        val uri = "iyouhome://dependent?did=did%3Akey%3Az6MkuBobLeaf&name=Bob&guardian=did%3Akey%3Az6MkuParent"
        val route = router.parse(uri)
        assertTrue(route is ParsedRoute.DependentLeafRoute)
        assertEquals("did:key:z6MkuBobLeaf", route.bundle.did)
        assertEquals("Bob", route.bundle.petname)
        assertEquals("did:key:z6MkuParent", route.bundle.guardianDid)
    }
}
