package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.domain.usecases.DefaultManualSignChallengeUseCase
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileCredentialStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InlineUnlockGraceAndManualSignerTest {

    private val authUri =
        "iyouauth://sign?ch=A1B2C3D4-E5F6-4789-ABCD-EF0123456789&url=https://wun.iyou.me"
    private val rawUuidUpper = "A1B2C3D4-E5F6-4789-ABCD-EF0123456789"
    private val expectedLowercase = "a1b2c3d4-e5f6-4789-abcd-ef0123456789"

    private fun newStore(
        sessionManager: EnclaveSessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES),
        authenticator: MockBiometricAuthenticator = MockBiometricAuthenticator(shouldSucceed = true),
        idpClient: MockIdpVerifyClient = MockIdpVerifyClient()
    ): EnclaveStore {
        val tag = UUID.randomUUID().toString().take(8)
        fun tempFile(label: String): File =
            File.createTempFile("inline_unlock_${label}_$tag", ".json").also { it.deleteOnExit() }
        return EnclaveStore(
            sessionManager = sessionManager,
            seedStore = InMemorySeedStore(),
            authenticator = authenticator,
            idpClient = idpClient,
            personaCacheStore = FilePersonaCacheStore(tempFile("personas")),
            contactStore = FileContactStore(tempFile("contacts")),
            credentialStore = FileCredentialStore(tempFile("credentials")),
            homeSyncOutboxStore = FileHomeSyncOutboxStore(tempFile("outbox")),
            preferencesStore = InMemoryEnclavePreferencesStore()
        )
    }

    private suspend fun EnclaveStore.l1Persona(): Persona =
        getState().availablePersonas.first { it.index == 1L }

    // MARK: - Inline unlock on challenge approval

    @Test
    fun testApproveChallengeWhileLockedRunsInlineBiometricUnlockThenSigns() = runBlocking {
        val sessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val mockClient = MockIdpVerifyClient()
        val store = newStore(sessionManager = sessionManager, idpClient = mockClient)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val pending = store.getState().pendingChallenge!!
        val persona = store.l1Persona()

        store.dispatch(EnclaveIntent.LockNow)
        assertEquals(EnclaveStatus.Locked, store.getState().status)
        assertTrue(!sessionManager.isUnlocked())

        store.dispatch(EnclaveIntent.ApproveChallenge(pending, persona))

        val state = store.getState()
        assertTrue(state.status is EnclaveStatus.ChallengeSuccess)
        assertNull(state.pendingChallenge)
        assertEquals(1, mockClient.verifyCallCount)
        assertEquals(expectedLowercase, mockClient.lastChallenge)
        assertEquals(expectedLowercase, mockClient.lastPresentation?.challenge)
        assertEquals(expectedLowercase, mockClient.lastPresentation?.proof?.challenge)

        // Inline unlock granted a fresh grace window.
        store.dispatch(EnclaveIntent.DismissChallengeSuccess)
        assertTrue(store.getState().isUnlocked)
    }

    @Test
    fun testApproveChallengeWhileLockedFailsClosedWhenBiometricRejected() = runBlocking {
        val authenticator = MockBiometricAuthenticator(shouldSucceed = true)
        val mockClient = MockIdpVerifyClient()
        val store = newStore(authenticator = authenticator, idpClient = mockClient)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val pending = store.getState().pendingChallenge!!
        val persona = store.l1Persona()

        store.dispatch(EnclaveIntent.LockNow)
        authenticator.shouldSucceed = false
        store.dispatch(EnclaveIntent.ApproveChallenge(pending, persona))

        val state = store.getState()
        assertEquals(0, mockClient.verifyCallCount, "Nothing may be signed without unlock")
        assertEquals(EnclaveStatus.Locked, state.status)
        assertTrue(state.error is EnclaveError.BiometricFailed)
        assertEquals(pending, state.pendingChallenge, "Challenge stays pending for retry")
    }

    @Test
    fun testApproveChallengeWithPassphraseInlineUnlocksPinModeThenSigns() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val store = newStore(idpClient = mockClient)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        store.dispatch(EnclaveIntent.SetUnlockMode(EnclaveUnlockMode.PASSPHRASE_ONLY, null, "123456"))
        assertEquals(EnclaveUnlockMode.PASSPHRASE_ONLY, store.getState().unlockMode)

        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val pending = store.getState().pendingChallenge!!
        val persona = store.l1Persona()

        store.dispatch(EnclaveIntent.LockNow)
        // Biometric-only approval cannot bypass a PIN-gated vault.
        store.dispatch(EnclaveIntent.ApproveChallenge(pending, persona))
        assertEquals(0, mockClient.verifyCallCount)
        assertEquals(EnclaveStatus.Locked, store.getState().status)

        store.dispatch(EnclaveIntent.ApproveChallengeWithPassphrase(pending, persona, "123456"))

        val state = store.getState()
        assertTrue(state.status is EnclaveStatus.ChallengeSuccess)
        assertEquals(1, mockClient.verifyCallCount)
        assertEquals(expectedLowercase, mockClient.lastChallenge)
    }

    // MARK: - Grace window continuity across backgrounding

    @Test
    fun testPurgeMemoryRetainsUnlockedSessionWithinGraceWindow() = runBlocking {
        val sessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val authenticator = MockBiometricAuthenticator(shouldSucceed = true)
        val mockClient = MockIdpVerifyClient()
        val store = newStore(
            sessionManager = sessionManager,
            authenticator = authenticator,
            idpClient = mockClient
        )
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        assertTrue(store.getState().isUnlocked)

        store.dispatch(EnclaveIntent.PurgeMemory)
        assertTrue(store.getState().isUnlocked, "5m grace: backgrounding must not lock")
        assertTrue(sessionManager.isUnlocked())

        // Retained session signs without any biometric ceremony.
        authenticator.shouldSucceed = false
        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val pending = store.getState().pendingChallenge!!
        store.dispatch(EnclaveIntent.ApproveChallenge(pending, store.l1Persona()))
        assertTrue(store.getState().status is EnclaveStatus.ChallengeSuccess)
        assertEquals(1, mockClient.verifyCallCount)
    }

    @Test
    fun testPurgeMemoryLocksWithImmediateGraceAndPanicLock() = runBlocking {
        val sessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val store = newStore(sessionManager = sessionManager)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        store.dispatch(EnclaveIntent.SetGraceWindow(GraceWindowDuration.IMMEDIATE))

        store.dispatch(EnclaveIntent.PurgeMemory)
        assertEquals(EnclaveStatus.Locked, store.getState().status)
        assertTrue(!sessionManager.isUnlocked())

        // Panic lock always zeroizes, grace window notwithstanding.
        store.dispatch(EnclaveIntent.UnlockEnclave)
        assertTrue(store.getState().isUnlocked)
        store.dispatch(EnclaveIntent.PanicLock)
        val panicked = store.getState()
        assertEquals(EnclaveStatus.Locked, panicked.status)
        assertTrue(panicked.isStepUpLockActive)
        assertTrue(!sessionManager.isUnlocked())
    }

    // MARK: - Manual challenge signer (use case)

    private suspend fun manualUseCase(
        mockClient: MockIdpVerifyClient
    ): DefaultManualSignChallengeUseCase {
        val sessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        sessionManager.storeSeed(SecureSeedBuffer(ByteArray(32) { 0x99.toByte() }), InMemorySeedStore())
        return DefaultManualSignChallengeUseCase(
            sessionManager = sessionManager,
            cryptoBridge = DeterministicMockDidRustBridge(),
            idpClient = mockClient
        )
    }

    @Test
    fun testRawUuidManualSigningProducesLowercaseVp() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val useCase = manualUseCase(mockClient)
        val persona = Persona(level = 2, index = 2, didKey = "did:key:z6MkManualL2", label = "Manual Alias")

        val parsed = useCase.parseManualChallengeInput("  $rawUuidUpper  ")
        assertEquals(expectedLowercase, parsed.challenge)
        assertNull(parsed.idpOrigin)

        val vp = useCase.sign("  $rawUuidUpper  ", persona)
        assertEquals(expectedLowercase, vp.challenge)
        assertEquals(expectedLowercase, vp.proof.challenge)
        assertEquals(persona.didKey, vp.holder)
        assertTrue(useCase.encodeVpJson(vp).contains(expectedLowercase))
        assertEquals(0, mockClient.verifyCallCount, "Sign-only must not POST")
    }

    @Test
    fun testManualUriSignAndSubmitPostsLowercaseChallenge() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val useCase = manualUseCase(mockClient)
        val persona = Persona(level = 1, index = 1, didKey = "did:key:z6MkManualL1", label = "Public Persona")

        val submission = useCase.signAndSubmit(authUri, persona)

        assertTrue(submission.response.solved)
        assertEquals(expectedLowercase, submission.challenge)
        assertEquals(expectedLowercase, submission.presentation.challenge)
        assertEquals(1, mockClient.verifyCallCount)
        assertEquals(expectedLowercase, mockClient.lastChallenge)
        assertEquals(persona, mockClient.lastPersona)
    }

    @Test
    fun testManualSignerRejectsRawSubmitRootAnchorAndMalformedInput() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val useCase = manualUseCase(mockClient)
        val persona = Persona(level = 1, index = 1, didKey = "did:key:z6MkManualL1", label = "Public Persona")
        val rootPersona = Persona(level = 0, index = 0, didKey = "did:key:z6MkRootAnchor", label = "Root Anchor")

        assertFailsWith<EnclaveError.InvalidChallengeUri> {
            useCase.signAndSubmit(rawUuidUpper, persona)
        }
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            useCase.sign(rawUuidUpper, rootPersona)
        }
        assertFailsWith<EnclaveError.InvalidChallengeUri> {
            useCase.sign("not-a-uuid-or-uri", persona)
        }
        assertEquals(0, mockClient.verifyCallCount)
    }

    // MARK: - Manual challenge signer (store intents)

    @Test
    fun testStoreManualSignerIntentsPopulateAndClearVpJson() = runBlocking {
        val mockClient = MockIdpVerifyClient()
        val store = newStore(idpClient = mockClient)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        val persona = store.l1Persona()

        store.dispatch(EnclaveIntent.SignManualChallenge(authUri, persona))
        var state = store.getState()
        assertTrue(state.manualSignerVpJson?.contains(expectedLowercase) == true)
        assertTrue(state.manualSignerStatusMessage?.contains("VP signed") == true)
        assertEquals(0, mockClient.verifyCallCount)

        // Raw UUID cannot be submitted (no origin); failure clears the stale VP.
        store.dispatch(EnclaveIntent.SubmitManualChallenge(rawUuidUpper, persona))
        state = store.getState()
        assertNull(state.manualSignerVpJson)
        assertTrue(state.manualSignerStatusMessage?.contains("origin") == true)
        assertTrue(state.error is EnclaveError.InvalidChallengeUri)
        assertEquals(0, mockClient.verifyCallCount)

        store.dispatch(EnclaveIntent.SubmitManualChallenge(authUri, persona))
        state = store.getState()
        assertTrue(state.manualSignerVpJson?.contains(expectedLowercase) == true)
        assertTrue(state.manualSignerStatusMessage?.contains("mobile-verify") == true)
        assertEquals(1, mockClient.verifyCallCount)
        assertEquals(expectedLowercase, mockClient.lastChallenge)

        store.dispatch(EnclaveIntent.DismissManualSignerResult)
        state = store.getState()
        assertNull(state.manualSignerVpJson)
        assertNull(state.manualSignerStatusMessage)
    }
}
