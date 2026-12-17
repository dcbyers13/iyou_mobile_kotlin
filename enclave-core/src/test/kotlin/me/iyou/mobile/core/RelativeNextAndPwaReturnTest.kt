package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileCredentialStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Relative OIDC `next` path resolution & standalone PWA (`source=pwa`) return
 * behavior. 1:1 parity with `iyou_mobile_swift` `RelativeNextAndPwaReturnTests`.
 */
class RelativeNextAndPwaReturnTest {

    private fun signUri(
        challengeId: UUID = UUID.randomUUID(),
        origin: String = "https://iyou.me",
        next: String? = null,
        source: String? = null
    ): String {
        var query = "ch=$challengeId&url=$origin"
        if (next != null) query += "&next=$next"
        if (source != null) query += "&source=$source"
        return "iyouauth://sign?$query"
    }

    private fun challengeFrom(route: ParsedRoute): AuthChallenge {
        assertTrue(route is ParsedRoute.AuthChallengeRoute, "Expected AuthChallengeRoute, got $route")
        return (route as ParsedRoute.AuthChallengeRoute).challenge
    }

    // MARK: - Relative `next` resolution

    @Test
    fun testRelativeNextResolvesAgainstOrigin() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        val challenge = challengeFrom(
            router.parse(signUri(next = "/openid/authorize/?client_id=iyou-wun-satellite-client"))
        )

        assertEquals(
            "https://iyou.me/openid/authorize/?client_id=iyou-wun-satellite-client",
            challenge.nextUrl?.toString()
        )
        assertEquals("iyou.me", challenge.nextUrl?.host)
    }

    @Test
    fun testBase64UrlEncodedRelativeNextResolves() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        val relative = "/openid/authorize/?client_id=iyou-wun-satellite-client"
        val b64url = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(relative.toByteArray(Charsets.UTF_8))

        val challenge = challengeFrom(router.parse(signUri(next = b64url)))
        assertEquals(
            "https://iyou.me/openid/authorize/?client_id=iyou-wun-satellite-client",
            challenge.nextUrl?.toString()
        )
    }

    @Test
    fun testProtocolRelativeNextRejected() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        assertFailsWith<EnclaveError> {
            router.parse(signUri(next = "//evil.example"))
        }
    }

    @Test
    fun testCleartextNextRejected() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        assertFailsWith<EnclaveError> {
            router.parse(signUri(next = "http://evil.example"))
        }
    }

    @Test
    fun testBackslashNextRejected() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        // `%5C` decodes to `\`: parsers may normalize it to `/`, so it must be
        // rejected outright rather than resolved into an off-origin redirect.
        val uri = signUri(next = "%2F%5Cevil.example")
        assertFailsWith<EnclaveError> {
            router.parse(uri)
        }
    }

    @Test
    fun testAbsoluteHttpsNextAccepted() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        val challenge = challengeFrom(
            router.parse(signUri(next = "https://wun.iyou.me/feed?tab=following"))
        )
        assertEquals("https://wun.iyou.me/feed?tab=following", challenge.nextUrl?.toString())
    }

    @Test
    fun testRelativeNextKeepsOriginQueryAndRejectsEscape() {
        // Query preservation on the resolved path.
        val resolved = DeepLinkRouter.resolveNextUrl(
            "/callback?code=abc&state=xyz",
            URI.create("https://idp.iyou.me")
        )
        assertNotNull(resolved)
        assertEquals("https://idp.iyou.me/callback?code=abc&state=xyz", resolved.toString())

        // A relative path can never change the validated origin host.
        assertEquals("idp.iyou.me", resolved.host)
        assertFailsWith<EnclaveError> {
            DeepLinkRouter.resolveNextUrl("/\\evil.example", URI.create("https://idp.iyou.me"))
        }
        assertFailsWith<EnclaveError> {
            DeepLinkRouter.resolveNextUrl("//evil.example/path", URI.create("https://idp.iyou.me"))
        }
    }

    // MARK: - source=pwa

    @Test
    fun testSourcePwaParsed() {
        val router = DeepLinkRouter(allowLoopbackHttp = false)
        val pwa = challengeFrom(router.parse(signUri(source = "PWA")))
        assertTrue(pwa.isStandalonePwaCaller)
        assertFalse(pwa.shouldAutoOpenReturnAfterApproval)

        val browser = challengeFrom(router.parse(signUri()))
        assertFalse(browser.isStandalonePwaCaller)
        assertTrue(browser.shouldAutoOpenReturnAfterApproval)
    }

    @Test
    fun testAuthChallengePwaFlagSerialization() {
        val pwa = AuthChallenge(
            challengeId = UUID.randomUUID(),
            idpOrigin = URI.create("https://iyou.me"),
            isStandalonePwaCaller = true
        )
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AuthChallenge>(
            kotlinx.serialization.json.Json.encodeToString(AuthChallenge.serializer(), pwa)
        )
        assertTrue(decoded.isStandalonePwaCaller)

        // Legacy payload without the new key still decodes as a browser caller.
        val legacyJson = """
            {"challengeIdString":"${UUID.randomUUID()}","idpOriginString":"https://iyou.me","createdAtEpochMs":776000000000,"ttlSeconds":300.0}
        """.trimIndent()
        val legacy = kotlinx.serialization.json.Json.decodeFromString<AuthChallenge>(legacyJson)
        assertFalse(legacy.isStandalonePwaCaller)
    }

    private fun newStore(idpClient: MockIdpVerifyClient = MockIdpVerifyClient()): EnclaveStore {
        val tag = UUID.randomUUID().toString().take(8)
        fun tempFile(label: String): File =
            File.createTempFile("pwa_return_${label}_$tag", ".json").also { it.deleteOnExit() }
        return EnclaveStore(
            seedStore = InMemorySeedStore(),
            authenticator = MockBiometricAuthenticator(shouldSucceed = true),
            cryptoBridge = DeterministicMockDidRustBridge(),
            idpClient = idpClient,
            deepLinkRouter = DeepLinkRouter(allowLoopbackHttp = false),
            personaCacheStore = FilePersonaCacheStore(tempFile("personas")),
            contactStore = FileContactStore(tempFile("contacts")),
            credentialStore = FileCredentialStore(tempFile("credentials")),
            homeSyncOutboxStore = FileHomeSyncOutboxStore(tempFile("outbox")),
            preferencesStore = InMemoryEnclavePreferencesStore()
        )
    }

    @Test
    fun testPwaApprovalPreservesReturnUrl() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val challengeId = UUID.randomUUID()
        val uri = signUri(
            challengeId = challengeId,
            next = "/openid/authorize/?client_id=iyou-wun-satellite-client",
            source = "pwa"
        )
        store.dispatch(EnclaveIntent.HandleScannedUri(uri))
        var state = store.getState()
        val challenge = state.pendingChallenge!!
        assertTrue(challenge.isStandalonePwaCaller)
        assertEquals(
            "https://iyou.me/openid/authorize/?client_id=iyou-wun-satellite-client",
            challenge.nextUrl?.toString()
        )

        store.dispatch(EnclaveIntent.ApproveChallenge(challenge, state.activePersona))
        state = store.getState()

        assertEquals(null, state.error)
        assertTrue(state.lastApprovalWasStandalonePwaCaller)
        // Manual browser fallback survives approval (never auto-cleared for PWA callers).
        val returnUrl = state.postChallengeReturnUrl
        assertNotNull(returnUrl)
        assertEquals(returnUrl, state.lastApprovedChallengeReturnUrl)
        assertEquals("iyou.me", URI.create(returnUrl).host)
        assertTrue(
            returnUrl.startsWith(
                "https://iyou.me/auth/mobile-return/${challengeId.toString().lowercase()}/?next="
            )
        )
        assertTrue(state.statusMessage?.contains("Swipe back") == true)
    }

    @Test
    fun testBrowserApprovalDoesNotSetPwaFlag() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        store.dispatch(EnclaveIntent.HandleScannedUri(signUri()))
        var state = store.getState()
        val challenge = state.pendingChallenge!!

        store.dispatch(EnclaveIntent.ApproveChallenge(challenge, state.activePersona))
        state = store.getState()

        assertEquals(null, state.error)
        assertFalse(state.lastApprovalWasStandalonePwaCaller)
        assertNotNull(state.postChallengeReturnUrl)
        assertTrue(state.statusMessage?.contains("Sovereign Tier Promoted") == true)
    }
}
