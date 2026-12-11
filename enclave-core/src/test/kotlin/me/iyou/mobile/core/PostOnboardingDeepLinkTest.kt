package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.DeepLinkAction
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
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostOnboardingDeepLinkTest {

    private fun newStore(seedStore: InMemorySeedStore = InMemorySeedStore()): EnclaveStore {
        val tag = UUID.randomUUID().toString().take(8)
        fun tempFile(label: String): File =
            File.createTempFile("post_onboarding_${label}_$tag", ".json").also { it.deleteOnExit() }
        return EnclaveStore(
            seedStore = seedStore,
            personaCacheStore = FilePersonaCacheStore(tempFile("personas")),
            contactStore = FileContactStore(tempFile("contacts")),
            credentialStore = FileCredentialStore(tempFile("credentials")),
            homeSyncOutboxStore = FileHomeSyncOutboxStore(tempFile("outbox")),
            preferencesStore = InMemoryEnclavePreferencesStore()
        )
    }

    private val authUri =
        "iyouauth://sign?ch=A1B2C3D4-E5F6-4789-ABCD-EF0123456789&url=https://wun.iyou.me"
    private val expectedLowercaseChallenge = "a1b2c3d4-e5f6-4789-abcd-ef0123456789"

    @Test
    fun testAuthChallengeStashedWhileUninitializedAndResumedAfterGreenfieldCreation() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.Bootstrap)
        assertEquals(EnclaveStatus.Uninitialized, store.getState().status)

        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val stashed = store.getState()
        assertEquals(EnclaveStatus.Uninitialized, stashed.status)
        assertNull(stashed.pendingChallenge, "Dialog must not open on an empty keystore")
        val action = stashed.pendingPostOnboardingDeepLink
        assertTrue(action is DeepLinkAction.AuthChallengeAction)
        assertEquals(expectedLowercaseChallenge, action.challenge.challengeIdString)
        assertEquals(
            "Set up your Pocket Enclave to finish signing in to wun.iyou.me",
            action.bannerText
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        val resumed = store.getState()
        assertTrue(resumed.isUnlocked)
        assertNull(resumed.pendingPostOnboardingDeepLink)
        assertEquals(expectedLowercaseChallenge, resumed.pendingChallenge?.challengeIdString)
        assertEquals(action.challenge, resumed.pendingChallenge)
    }

    @Test
    fun testContactDeepLinkStashedAndResumedAfterManifestPairing() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.Bootstrap)
        store.dispatch(
            EnclaveIntent.HandleScannedUri(
                "iyoucontact://add?did=did%3Akey%3Az6MkuAlice&pubkey=02abcdef010203&name=Alice+Wonder&level=1&ver=1"
            )
        )

        val stashed = store.getState()
        assertNull(stashed.pendingContactProposal)
        val action = stashed.pendingPostOnboardingDeepLink
        assertTrue(action is DeepLinkAction.ContactAddAction)
        assertEquals(
            "Set up your Pocket Enclave to finish adding Alice Wonder as a contact",
            action.bannerText
        )

        val bridge = DeterministicMockDidRustBridge()
        val manifest = PairedVaultManifest(
            rootSeed = bridge.generateRootSeed(),
            personas = listOf(
                PairingManifestPersona(profileId = "p1", name = "Public Persona", level = 1, derivationIndex = 1, active = true)
            )
        )
        store.dispatch(EnclaveIntent.ImportManifest(manifest))

        val resumed = store.getState()
        assertTrue(resumed.isUnlocked)
        assertNull(resumed.pendingPostOnboardingDeepLink)
        assertEquals("did:key:z6MkuAlice", resumed.pendingContactProposal?.did)
        assertEquals("Alice Wonder", resumed.pendingContactProposal?.name)
    }

    @Test
    fun testCredentialPresentDeepLinkStashedAndResumedAfterSeedImport() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.Bootstrap)
        store.dispatch(
            EnclaveIntent.HandleScannedUri(
                "iyoucred://present?challenge=test-challenge-nonce&type=civic.poly.voter&callback=https://poly.iyou.me/auth"
            )
        )

        val stashed = store.getState()
        assertNull(stashed.pendingCredentialPresentation)
        val action = stashed.pendingPostOnboardingDeepLink
        assertTrue(action is DeepLinkAction.CredentialPresentAction)
        assertEquals(
            "Set up your Pocket Enclave to finish presenting your credential to poly.iyou.me",
            action.bannerText
        )

        // `.iyoubackup` restore / 2-of-3 social recovery funnel into seed import.
        store.dispatch(EnclaveIntent.ImportSeedBytes(DeterministicMockDidRustBridge().generateRootSeed()))

        val resumed = store.getState()
        assertTrue(resumed.isUnlocked)
        assertNull(resumed.pendingPostOnboardingDeepLink)
        assertEquals("test-challenge-nonce", resumed.pendingCredentialPresentation?.challenge)
        assertEquals("civic.poly.voter", resumed.pendingCredentialPresentation?.credentialType)
    }

    @Test
    fun testCredentialImportDeepLinkStashedAndResumedAfterGreenfieldCreation() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.Bootstrap)

        val vcJson = """{"id":"urn:uuid:test-cred-1","type":["VerifiableCredential","civic.poly.voter"]}"""
        val vcB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(vcJson.toByteArray())
        store.dispatch(EnclaveIntent.HandleScannedUri("iyoucred://import?vc=$vcB64"))

        val stashed = store.getState()
        assertNull(stashed.pendingCredentialImport)
        assertTrue(stashed.pendingPostOnboardingDeepLink is DeepLinkAction.CredentialImportAction)

        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val resumed = store.getState()
        assertNull(resumed.pendingPostOnboardingDeepLink)
        assertTrue(resumed.pendingCredentialImport?.vcJson?.contains("test-cred-1") == true)
    }

    @Test
    fun testDeepLinkLandedBeforeBootstrapSurvivesColdBootAndResumes() = runBlocking {
        val store = newStore()
        // No Bootstrap yet: still Booting, but no seed exists in the keystore.
        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val beforeBoot = store.getState()
        assertNull(beforeBoot.pendingChallenge)
        assertTrue(beforeBoot.pendingPostOnboardingDeepLink is DeepLinkAction.AuthChallengeAction)

        store.dispatch(EnclaveIntent.Bootstrap)
        val booted = store.getState()
        assertEquals(EnclaveStatus.Uninitialized, booted.status)
        assertNull(booted.pendingChallenge)
        assertTrue(booted.pendingPostOnboardingDeepLink is DeepLinkAction.AuthChallengeAction)

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        val resumed = store.getState()
        assertNull(resumed.pendingPostOnboardingDeepLink)
        assertEquals(expectedLowercaseChallenge, resumed.pendingChallenge?.challengeIdString)
    }

    @Test
    fun testDeepLinkWhileInitializedIsNotStashed() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        assertTrue(store.getState().isUnlocked)

        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        val state = store.getState()
        assertNull(state.pendingPostOnboardingDeepLink)
        assertEquals(expectedLowercaseChallenge, state.pendingChallenge?.challengeIdString)
    }

    @Test
    fun testApproveChallengeWhileUninitializedStashesInsteadOfSigning() = runBlocking {
        val store = newStore()
        store.dispatch(EnclaveIntent.Bootstrap)

        val challenge = AuthChallenge(
            challengeId = UUID.fromString(expectedLowercaseChallenge),
            idpOrigin = URI.create("https://wun.iyou.me")
        )
        val persona = Persona(level = 1, index = 1, didKey = "did:key:z6MkPublicPersona", label = "Public Persona")
        store.dispatch(EnclaveIntent.ApproveChallenge(challenge, persona))

        val stashed = store.getState()
        assertEquals(EnclaveStatus.Uninitialized, stashed.status)
        assertNull(stashed.pendingChallenge)
        assertEquals("Set Up Pocket Enclave First", stashed.statusMessage)
        assertEquals(DeepLinkAction.AuthChallengeAction(challenge), stashed.pendingPostOnboardingDeepLink)

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        val resumed = store.getState()
        assertNull(resumed.pendingPostOnboardingDeepLink)
        assertEquals(challenge, resumed.pendingChallenge)
    }

    @Test
    fun testUnpairAndWipeSetsUninitializedAndDropsStashedDeepLink() = runBlocking {
        val seedStore = InMemorySeedStore()
        seedStore.saveSeed(SecureSeedBuffer(ByteArray(32) { 0x42.toByte() }))
        val store = newStore(seedStore)
        store.dispatch(EnclaveIntent.Bootstrap)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        store.dispatch(EnclaveIntent.UnpairAndWipeCompanion)
        val wiped = store.getState()
        assertEquals(EnclaveStatus.Uninitialized, wiped.status)
        assertTrue(wiped.availablePersonas.isEmpty())

        // Restash on the wiped (seedless) keystore, then wipe again: link is gone.
        store.dispatch(EnclaveIntent.HandleScannedUri(authUri))
        assertTrue(store.getState().pendingPostOnboardingDeepLink is DeepLinkAction.AuthChallengeAction)
        store.dispatch(EnclaveIntent.UnpairAndWipeCompanion)

        val state = store.getState()
        assertEquals(EnclaveStatus.Uninitialized, state.status)
        assertNull(state.pendingPostOnboardingDeepLink)
        assertNull(state.pendingChallenge)
        assertTrue(!seedStore.hasSeed())

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        assertNull(store.getState().pendingChallenge, "Wiped link must not auto-resume")
    }
}
