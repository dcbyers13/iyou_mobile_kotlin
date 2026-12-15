package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.BiometricAuthenticator
import me.iyou.mobile.core.crypto.BiometryKind
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.biometryDisplayName
import me.iyou.mobile.core.crypto.biometrySystemImage
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileCredentialStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Dynamic hardware biometry labels & post-OOB automatic browser return.
 * 1:1 parity with `iyou_mobile_swift` `BiometryAndBrowserReturnTests`
 * (Android kinds: fingerprint/face/iris instead of Touch/Face/Optic ID;
 * return URLs are `String` handoffs consumed by `ACTION_VIEW` in `:app`).
 */
class BiometryAndBrowserReturnTest {

    private fun newStore(
        authenticator: BiometricAuthenticator = MockBiometricAuthenticator(shouldSucceed = true),
        idpClient: MockIdpVerifyClient = MockIdpVerifyClient()
    ): EnclaveStore {
        val tag = UUID.randomUUID().toString().take(8)
        fun tempFile(label: String): File =
            File.createTempFile("biometry_return_${label}_$tag", ".json").also { it.deleteOnExit() }
        return EnclaveStore(
            seedStore = me.iyou.mobile.core.crypto.InMemorySeedStore(),
            authenticator = authenticator,
            idpClient = idpClient,
            personaCacheStore = FilePersonaCacheStore(tempFile("personas")),
            contactStore = FileContactStore(tempFile("contacts")),
            credentialStore = FileCredentialStore(tempFile("credentials")),
            homeSyncOutboxStore = FileHomeSyncOutboxStore(tempFile("outbox")),
            preferencesStore = InMemoryEnclavePreferencesStore()
        )
    }

    private class StubBiometricAuthenticator(
        override val biometryKind: BiometryKind
    ) : BiometricAuthenticator {
        override suspend fun authenticate(reason: String): Boolean = true
    }

    // MARK: - 1. Dynamic Biometry Metadata Mapping

    @Test
    fun testBiometryKindLabelAndIconMapping() {
        assertEquals("Fingerprint", BiometryKind.FINGERPRINT.displayName)
        assertEquals("fingerprint", BiometryKind.FINGERPRINT.iconName)

        assertEquals("Face", BiometryKind.FACE.displayName)
        assertEquals("face", BiometryKind.FACE.iconName)

        assertEquals("Iris", BiometryKind.IRIS.displayName)
        assertEquals("iris", BiometryKind.IRIS.iconName)

        assertEquals("Biometrics", BiometryKind.NONE.displayName)
        assertEquals("shield", BiometryKind.NONE.iconName)
    }

    @Test
    fun testBiometricAuthenticatorDynamicMetadata() {
        val fingerprintAuth = StubBiometricAuthenticator(BiometryKind.FINGERPRINT)
        assertEquals("Fingerprint", fingerprintAuth.biometryDisplayName)
        assertEquals("fingerprint", fingerprintAuth.biometrySystemImage)

        val faceAuth = StubBiometricAuthenticator(BiometryKind.FACE)
        assertEquals("Face", faceAuth.biometryDisplayName)
        assertEquals("face", faceAuth.biometrySystemImage)

        val irisAuth = StubBiometricAuthenticator(BiometryKind.IRIS)
        assertEquals("Iris", irisAuth.biometryDisplayName)
        assertEquals("iris", irisAuth.biometrySystemImage)

        val defaultMock: BiometricAuthenticator = MockBiometricAuthenticator()
        assertEquals(BiometryKind.NONE, defaultMock.biometryKind)
        assertEquals("Biometrics", defaultMock.biometryDisplayName)
        assertEquals("shield", defaultMock.biometrySystemImage)
    }

    // MARK: - 2. Post-Challenge Return URL Generation & Lifecycle

    @Test
    fun testApproveChallengePopulatesReturnUrlWithNext() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val challengeUuid = "a9a9d0b4-85ae-4ee6-bebb-17d9479e34d4"
        val nextTarget = "https://wun.iyou.me/feed?tab=following&sort=latest"
        // Base64url transport encoding (standard-alphabet '+' would be
        // form-decoded to a space by query parsing).
        val nextB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(nextTarget.toByteArray())
        val uri = "iyouauth://sign?ch=$challengeUuid&url=https://idp.iyou.me&next=$nextB64"

        store.dispatch(EnclaveIntent.HandleScannedUri(uri))
        var state = store.getState()
        val challenge = state.pendingChallenge!!
        assertNull(state.postChallengeReturnUrl)
        assertNull(state.lastApprovedChallengeReturnUrl)

        store.dispatch(EnclaveIntent.ApproveChallenge(challenge, state.activePersona))
        state = store.getState()

        assertNull(state.error)
        assertNull(state.pendingChallenge)
        assertEquals(EnclaveStatus.ChallengeSuccess(nextTarget), state.status)

        val returnUrl = state.postChallengeReturnUrl!!
        assertEquals(returnUrl, state.lastApprovedChallengeReturnUrl)

        val parsed = URI.create(returnUrl)
        assertEquals("https", parsed.scheme)
        assertEquals("idp.iyou.me", parsed.host)
        assertEquals("/auth/mobile-return/$challengeUuid/", parsed.path)
        val nextParam = parsed.rawQuery.split("&")
            .firstOrNull { it.startsWith("next=") }
            ?.substringAfter("=")
        assertEquals(nextTarget, URLDecoder.decode(nextParam, Charsets.UTF_8.name()))

        // Clearing the one-shot auto-return keeps the banner fallback until dismissed.
        store.dispatch(EnclaveIntent.ClearPostChallengeReturnUrl)
        state = store.getState()
        assertNull(state.postChallengeReturnUrl)
        assertEquals(returnUrl, state.lastApprovedChallengeReturnUrl)

        store.dispatch(EnclaveIntent.DismissChallengeSuccess)
        state = store.getState()
        assertNull(state.lastApprovedChallengeReturnUrl)
        assertNull(state.postChallengeReturnUrl)
    }

    @Test
    fun testApproveChallengePopulatesReturnUrlWithoutNext() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val challengeUuid = "123e4567-e89b-12d3-a456-426614174000"
        val uri = "iyouauth://sign?ch=$challengeUuid&url=https://idp.iyou.me"

        store.dispatch(EnclaveIntent.HandleScannedUri(uri))
        var state = store.getState()
        val challenge = state.pendingChallenge!!

        store.dispatch(EnclaveIntent.ApproveChallenge(challenge, state.activePersona))
        state = store.getState()

        assertNull(state.error)
        val returnUrl = state.postChallengeReturnUrl!!
        assertEquals("https://idp.iyou.me/auth/mobile-return/$challengeUuid/", returnUrl)
        assertEquals(returnUrl, state.lastApprovedChallengeReturnUrl)
    }

    @Test
    fun testBuildPostChallengeReturnUrlHttpsEnforcement() {
        val challengeId = UUID.randomUUID()

        // Insecure HTTP IdP origin fails closed under strict Release policy.
        val insecureOriginChallenge = AuthChallenge(
            challengeId = challengeId,
            idpOrigin = URI.create("http://127.0.0.1:8000"),
            nextUrl = URI.create("https://iyou.me/home")
        )
        assertNull(
            EnclaveStore.buildPostChallengeReturnUrl(
                challenge = insecureOriginChallenge,
                allowLoopbackHttp = false
            )
        )

        // Remote plain HTTP IdP origin always fails closed.
        val remoteHttpChallenge = AuthChallenge(
            challengeId = challengeId,
            idpOrigin = URI.create("http://evil.example.com"),
            nextUrl = null
        )
        assertNull(
            EnclaveStore.buildPostChallengeReturnUrl(
                challenge = remoteHttpChallenge,
                allowLoopbackHttp = true
            )
        )

        // Valid HTTPS IdP origin with insecure HTTP nextUrl strips insecure
        // `next` and keeps the HTTPS mobile-return URL.
        val mixedChallenge = AuthChallenge(
            challengeId = challengeId,
            idpOrigin = URI.create("https://idp.iyou.me"),
            nextUrl = URI.create("http://127.0.0.1:3000/callback")
        )
        val sanitizedReturn = EnclaveStore.buildPostChallengeReturnUrl(
            challenge = mixedChallenge,
            allowLoopbackHttp = false
        )
        assertEquals(
            "https://idp.iyou.me/auth/mobile-return/${challengeId.toString().lowercase()}/",
            sanitizedReturn
        )
    }
}
