package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.CredentialImportProposal
import me.iyou.mobile.core.domain.models.CredentialPresentationRequest
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.StoredCredential
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.FileCredentialStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CredentialAndKillSwitchTest {

    // MARK: - 1. StoredCredential Parsing & Expiry

    @Test
    fun testStoredCredentialParsingAndExpiry() {
        val validVcJson = """
        {
            "@context": ["https://www.w3.org/2018/credentials/v1"],
            "id": "urn:uuid:poly-voter-test-1",
            "type": ["VerifiableCredential", "civic.poly.voter"],
            "title": "Civic Poly Voter Badge",
            "issuer": "did:key:z6MkuIssuerAnchor123",
            "issuanceDate": "2026-11-22T00:00:00Z",
            "expirationDate": "2027-11-22T00:00:00Z",
            "credentialSubject": {
                "id": "did:key:z6MkuSubjectL1Persona",
                "votingTier": "VerifiedCitizen"
            }
        }
        """.trimIndent()

        val cred = StoredCredential.parse(validVcJson)
        assertEquals("urn:uuid:poly-voter-test-1", cred.id)
        assertEquals("civic.poly.voter", cred.credentialType)
        assertEquals("Civic Poly Voter Badge", cred.title)
        assertEquals("did:key:z6MkuIssuerAnchor123", cred.issuerDid)
        assertEquals("did:key:z6MkuSubjectL1Persona", cred.subjectDid)
        assertFalse(cred.isExpired)
        assertTrue(cred.formattedValidity.contains("Valid until"))

        // Expired credential test
        val expiredVcJson = """
        {
            "@context": ["https://www.w3.org/2018/credentials/v1"],
            "id": "urn:uuid:poly-voter-expired-1",
            "type": ["VerifiableCredential", "name.kinship"],
            "title": "Kinship Badge",
            "issuer": "did:key:z6MkuIssuerAnchor123",
            "issuanceDate": "2020-01-01T00:00:00Z",
            "expirationDate": "2021-01-01T00:00:00Z",
            "credentialSubject": {
                "id": "did:key:z6MkuSubjectL1Persona"
            }
        }
        """.trimIndent()

        val expiredCred = StoredCredential.parse(expiredVcJson)
        assertTrue(expiredCred.isExpired)
        assertEquals("Expired", expiredCred.formattedValidity)
    }

    // MARK: - 2. CredentialStore Persistence & Level 0 Air-Gap Rejection

    @Test
    fun testCredentialStorePersistenceAndLevel0AirGapRejection() = runBlocking {
        val tempFile = File.createTempFile("credentials_test", ".json")
        tempFile.deleteOnExit()

        val store = FileCredentialStore(tempFile)
        val rootAnchorDid = "did:key:z6MkuLevel0MasterAnchor"

        // 1. Add valid Level 1 credential
        val validCred = StoredCredential(
            id = "cred-1",
            credentialType = "hive.member",
            title = "Hive Member",
            issuerDid = "did:key:z6MkuIssuerHive",
            subjectDid = "did:key:z6MkuSubjectL1Persona",
            issuedAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = System.currentTimeMillis() + 86400_000L * 30,
            rawVcJson = "{}"
        )
        store.addCredential(validCred, rootAnchorDid)

        val listed = store.listCredentials(includeExpired = false)
        assertEquals(1, listed.size)
        assertEquals("cred-1", listed.first().id)

        // 2. Add Level 0 credential (must throw AirGapViolation)
        val level0Cred = StoredCredential(
            id = "cred-l0-violation",
            credentialType = "civic.poly.voter",
            title = "Illegal Level 0 Binding",
            issuerDid = "did:key:z6MkuIssuer",
            subjectDid = rootAnchorDid,
            issuedAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = null,
            rawVcJson = "{}"
        )

        assertThrows<EnclaveError.AirGapViolation> {
            runBlocking {
                store.addCredential(level0Cred, rootAnchorDid)
            }
        }

        // Also test DID containing 'level0'
        val level0SubstringCred = StoredCredential(
            id = "cred-l0-substr",
            credentialType = "civic.poly.voter",
            title = "Illegal Level 0 Substring",
            issuerDid = "did:key:z6MkuIssuer",
            subjectDid = "did:key:z6MkuLevel0PersonaX",
            issuedAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = null,
            rawVcJson = "{}"
        )

        assertThrows<EnclaveError.AirGapViolation> {
            runBlocking {
                store.addCredential(level0SubstringCred, "did:key:other")
            }
        }

        // 3. Add expired credential and verify filtering
        val expiredCred = StoredCredential(
            id = "cred-expired",
            credentialType = "test.expired",
            title = "Expired Token",
            issuerDid = "did:key:z6MkuIssuer",
            subjectDid = "did:key:z6MkuSubjectL2Persona",
            issuedAtEpochMs = System.currentTimeMillis() - 86400_000L * 10,
            expiresAtEpochMs = System.currentTimeMillis() - 86400_000L * 2,
            rawVcJson = "{}"
        )
        store.addCredential(expiredCred, rootAnchorDid)

        val nonExpired = store.listCredentials(includeExpired = false)
        assertEquals(1, nonExpired.size)
        assertEquals("cred-1", nonExpired.first().id)

        val allCreds = store.listCredentials(includeExpired = true)
        assertEquals(2, allCreds.size)

        // 4. Persistence reload test
        val reloadedStore = FileCredentialStore(tempFile)
        val reloaded = reloadedStore.listCredentials(includeExpired = false)
        assertEquals(1, reloaded.size)
        assertEquals("cred-1", reloaded.first().id)

        // 5. Deletion test
        reloadedStore.removeCredential("cred-1")
        val afterDelete = reloadedStore.listCredentials(includeExpired = true)
        assertEquals(1, afterDelete.size)
        assertEquals("cred-expired", afterDelete.first().id)
    }

    // MARK: - 3. DeepLinkRouter iyoucred:// Import & Present Routing

    @Test
    fun testDeepLinkRouterCredentialImportAndPresent() {
        val router = DeepLinkRouter()

        // 1. iyoucred://import?vc={base64url}
        val sampleVc = "{\"id\":\"urn:uuid:test-cred\",\"type\":[\"civic.poly.voter\"]}"
        val base64url = Base64.getUrlEncoder().withoutPadding().encodeToString(sampleVc.toByteArray())

        val importRoute = router.parse("iyoucred://import?vc=$base64url")
        assertTrue(importRoute is ParsedRoute.CredentialImportRoute)
        assertTrue(importRoute.proposal.vcJson.contains("civic.poly.voter"))
        assertTrue(importRoute.proposal.rawUri.contains("iyoucred://import"))

        // 2. iyoucred://present?challenge=123&type=civic.poly.voter&callback=https://poly.iyou.me/verify
        val presentRoute = router.parse("iyoucred://present?challenge=nonce-abc-123&type=civic.poly.voter&callback=https://poly.iyou.me/verify")
        assertTrue(presentRoute is ParsedRoute.CredentialPresentRoute)
        assertEquals("nonce-abc-123", presentRoute.request.challenge)
        assertEquals("civic.poly.voter", presentRoute.request.credentialType)
        assertEquals("https://poly.iyou.me/verify", presentRoute.request.callbackUrl)
    }

    // MARK: - 4. CryptoBridge signCredentialPresentation & Kill-Switch Event

    @Test
    fun testCryptoBridgeSignCredentialPresentationAndAirGapRejection() {
        val bridge = DeterministicMockDidRustBridge()
        val seed = bridge.generateRootSeed()
        val buffer = SecureSeedBuffer(seed)

        val sampleVc = """{"id":"urn:uuid:test","type":["civic.poly.voter"]}"""

        // Index 0 MUST throw AirGapViolation
        assertThrows<EnclaveError.AirGapViolation> {
            bridge.signCredentialPresentation(
                rootSeed = buffer,
                derivationIndex = 0L,
                vcJson = sampleVc,
                challenge = "nonce-123",
                audience = "https://poly.iyou.me"
            )
        }

        // Index 1 MUST succeed
        val vpJson = bridge.signCredentialPresentation(
            rootSeed = buffer,
            derivationIndex = 1L,
            vcJson = sampleVc,
            challenge = "nonce-123",
            audience = "https://poly.iyou.me"
        )
        assertTrue(vpJson.contains("VerifiablePresentation"))
        assertTrue(vpJson.contains("nonce-123"))
        assertTrue(vpJson.contains("https://poly.iyou.me"))

        // Kill switch: index 0 in derivation list MUST throw AirGapViolation
        assertThrows<EnclaveError.AirGapViolation> {
            bridge.buildSessionKillSwitchEvent(
                rootSeed = buffer,
                derivationIndices = listOf(0L, 1L)
            )
        }

        // Valid indices MUST produce kind 24133 event
        val killEvent = bridge.buildSessionKillSwitchEvent(
            rootSeed = buffer,
            derivationIndices = listOf(1L, 2L)
        )
        assertTrue(killEvent.contains("\"kind\":24133"))
        assertTrue(killEvent.contains("revoke_sessions"))
        assertTrue(killEvent.contains("iyou-session-revoke"))
    }

    // MARK: - 5. EnclaveStore Credential Import, Presentation & Kill-Switch Flow

    @Test
    fun testEnclaveStoreCredentialAndSessionKillSwitchFlow() = runBlocking {
        val tempOutboxFile = File.createTempFile("sync_outbox_test", ".json")
        tempOutboxFile.deleteOnExit()
        val outboxStore = FileHomeSyncOutboxStore(tempOutboxFile)

        val tempCredsFile = File.createTempFile("credentials_store_test", ".json")
        tempCredsFile.deleteOnExit()
        val credStore = FileCredentialStore(tempCredsFile)

        val tempCacheFile = File.createTempFile("persona_cache_test", ".json")
        tempCacheFile.deleteOnExit()
        val personaCache = FilePersonaCacheStore(tempCacheFile)

        val seedStore = InMemorySeedStore()
        val bridge = DeterministicMockDidRustBridge()
        val rawSeed = bridge.generateRootSeed()

        val sampleVc = """
        {
            "@context": ["https://www.w3.org/2018/credentials/v1"],
            "id": "urn:uuid:poly-voter-flow-1",
            "type": ["VerifiableCredential", "civic.poly.voter"],
            "title": "Civic Poly Voter",
            "issuer": "did:key:z6MkuIssuer",
            "issuanceDate": "2026-11-22T00:00:00Z",
            "credentialSubject": {
                "id": "did:key:z6MkuSubjectL1"
            }
        }
        """.trimIndent()

        val manifest = PairedVaultManifest(
            rootSeed = rawSeed,
            personas = listOf(
                PairingManifestPersona(profileId = "p1", name = "Public Persona", level = 1, derivationIndex = 1, active = true),
                PairingManifestPersona(profileId = "p2", name = "Contextual Persona", level = 2, derivationIndex = 2, active = false)
            ),
            contactsJson = emptyList(),
            credentialsJson = listOf(sampleVc)
        )

        val enclaveStore = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = bridge,
            homeSyncOutboxStore = outboxStore,
            credentialStore = credStore,
            personaCacheStore = personaCache,
            preferencesStore = InMemoryEnclavePreferencesStore()
        )

        // 1. Import manifest: hydrates personas and credentials
        enclaveStore.dispatch(EnclaveIntent.ImportManifest(manifest))
        val stateAfterManifest = enclaveStore.getState()
        assertEquals(1, stateAfterManifest.storedCredentials.size)
        assertEquals("urn:uuid:poly-voter-flow-1", stateAfterManifest.storedCredentials.first().id)

        // 2. Test inbound iyoucred://present routing & presentation approval
        enclaveStore.dispatch(
            EnclaveIntent.HandleScannedUri("iyoucred://present?challenge=test-challenge-nonce&type=civic.poly.voter&callback=https://poly.iyou.me/auth")
        )
        val stateWithPendingPresentation = enclaveStore.getState()
        assertNotNull(stateWithPendingPresentation.pendingCredentialPresentation)
        assertEquals("test-challenge-nonce", stateWithPendingPresentation.pendingCredentialPresentation?.challenge)

        // Approve presentation with L1 Persona
        val l1Persona = stateWithPendingPresentation.availablePersonas.first { it.index == 1L }
        enclaveStore.dispatch(
            EnclaveIntent.ApproveCredentialPresentation(
                stateWithPendingPresentation.pendingCredentialPresentation!!,
                l1Persona
            )
        )
        val stateAfterApproval = enclaveStore.getState()
        assertNull(stateAfterApproval.pendingCredentialPresentation)
        assertEquals("Presentation Dispatched to Callback", stateAfterApproval.statusMessage)

        // 3. Test Remote Session Kill-Switch
        enclaveStore.dispatch(EnclaveIntent.RevokeActiveWebSessions(null))
        val stateAfterRevocation = enclaveStore.getState()
        assertTrue(stateAfterRevocation.sessionRevokeSuccess)
        assertEquals("All active web sessions revoked", stateAfterRevocation.statusMessage)

        // Verify outbox queued a session revocation item
        val pendingSyncItems = outboxStore.listPendingItems()
        assertTrue(pendingSyncItems.any { it.kind == SyncItemKind.SESSION_REVOCATION })

        // Dismiss revocation success dialog
        enclaveStore.dispatch(EnclaveIntent.DismissSessionRevokeSuccess)
        assertFalse(enclaveStore.getState().sessionRevokeSuccess)
    }
}
