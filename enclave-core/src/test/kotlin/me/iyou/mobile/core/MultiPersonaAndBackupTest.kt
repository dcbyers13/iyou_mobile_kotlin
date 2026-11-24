package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.router.DependentProvisioningBundle
import me.iyou.mobile.core.router.InboundContactProposal
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MultiPersonaAndBackupTest {

    @Test
    fun testDynamicMultiL2PersonaCreationAndSync() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val tempSyncFile = File.createTempFile("test_sync", ".json")
        tempSyncFile.deleteOnExit()
        val syncStore = FileHomeSyncOutboxStore(tempSyncFile)
        val tempPersonaFile = File.createTempFile("test_personas", ".json")
        tempPersonaFile.deleteOnExit()
        val personaCache = FilePersonaCacheStore(tempPersonaFile)

        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = cryptoBridge,
            homeSyncOutboxStore = syncStore,
            personaCacheStore = personaCache
        )

        // Initialize enclave
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        var state = store.getState()
        assertTrue(state.isUnlocked)
        // Baseline: Level 1 and Level 2
        assertEquals(2, state.availablePersonas.size)
        assertEquals(1L, state.availablePersonas[0].index)
        assertEquals(2L, state.availablePersonas[1].index)

        // Create new contextual persona (L3)
        store.dispatch(EnclaveIntent.CreateContextualPersona("Alliance Context"))
        state = store.getState()
        assertEquals(3, state.availablePersonas.size)

        val newPersona = state.availablePersonas.last()
        assertEquals(3L, newPersona.index)
        assertEquals("Alliance Context", newPersona.label)
        assertEquals(2, newPersona.level) // Contextual persona tier is Level 2+

        // Verify sync queue item
        val pendingSync = syncStore.listPendingItems()
        assertEquals(1, pendingSync.size)
        assertEquals(SyncItemKind.PERSONA_UPDATE, pendingSync[0].kind)
        assertTrue(pendingSync[0].payloadJson.contains("\"derivation_index\":3"))
        assertTrue(pendingSync[0].payloadJson.contains("Alliance Context"))

        // Create another contextual persona (L4)
        store.dispatch(EnclaveIntent.CreateContextualPersona(null))
        state = store.getState()
        assertEquals(4, state.availablePersonas.size)
        assertEquals(4L, state.availablePersonas.last().index)
        assertEquals("Contextual Persona (L4)", state.availablePersonas.last().label)
    }

    @Test
    fun testConfirmAddContactAndClaimDisclosureCard() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val tempContactFile = File.createTempFile("test_contacts_flow", ".json")
        tempContactFile.deleteOnExit()
        val contactStore = FileContactStore(tempContactFile)
        val tempSyncFile = File.createTempFile("test_sync_flow", ".json")
        tempSyncFile.deleteOnExit()
        val syncStore = FileHomeSyncOutboxStore(tempSyncFile)

        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = cryptoBridge,
            contactStore = contactStore,
            homeSyncOutboxStore = syncStore
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)

        // 1. Confirm Inbound Contact Proposal
        val proposal = InboundContactProposal(
            did = "did:key:z6MkuBobPeer",
            nostrPubkeyHex = "02abcdef01020304",
            name = "Bob",
            level = 1,
            version = 1,
            rawUri = "iyoucontact://add?did=did:key:z6MkuBobPeer&name=Bob"
        )
        store.dispatch(EnclaveIntent.ConfirmAddContact(proposal))

        val contacts = contactStore.listContacts()
        assertEquals(1, contacts.size)
        assertEquals("did:key:z6MkuBobPeer", contacts[0].peerId)
        assertEquals("Bob", contacts[0].displayName)
        assertEquals(PeerTrustLevel.LEVEL1, contacts[0].trustLevel)

        // Verify sync item queued
        var syncItems = syncStore.listPendingItems()
        assertEquals(1, syncItems.size)
        assertEquals(SyncItemKind.CONTACT_UPSERT, syncItems[0].kind)

        // 2. Claim Project Zero Disclosure Card
        val cardJson = """{"issuer_did":"did:key:z6MkuAliceRoot","trust_tier":"Level0","disclosed_aliases":["did:key:z6MkuAlias1","did:key:z6MkuAlias2"],"recipient_did":"","issued_at_epoch":1700000000,"is_valid":true}"""
        store.dispatch(EnclaveIntent.ClaimDisclosureCard(cardJson))

        val updatedContacts = contactStore.listContacts()
        assertEquals(2, updatedContacts.size)
        val claimed = updatedContacts.first { it.peerId == "did:key:z6MkuAliceRoot" }
        assertEquals(PeerTrustLevel.LEVEL0, claimed.trustLevel)
        assertEquals(2, claimed.disclosedAliases.size)

        syncItems = syncStore.listPendingItems()
        assertEquals(2, syncItems.size)
    }

    @Test
    fun testPairedVaultManifestV2Hydration() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val tempContactFile = File.createTempFile("test_contacts_manifest", ".json")
        tempContactFile.deleteOnExit()
        val contactStore = FileContactStore(tempContactFile)
        val tempPersonaFile = File.createTempFile("test_persona_manifest", ".json")
        tempPersonaFile.deleteOnExit()
        val personaCache = FilePersonaCacheStore(tempPersonaFile)

        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = cryptoBridge,
            contactStore = contactStore,
            personaCacheStore = personaCache
        )

        val rawSeed = cryptoBridge.generateRootSeed()
        val manifest = PairedVaultManifest(
            rootSeed = rawSeed,
            personas = listOf(
                PairingManifestPersona("p0", "Root Anchor", 0, 0, false), // Level 0 must be ignored
                PairingManifestPersona("p1", "Public Presence", 1, 1, true),
                PairingManifestPersona("p2", "Engineering Persona", 2, 2, true),
                PairingManifestPersona("p3", "Secret Alliance", 2, 5, true)
            ),
            contactsJson = listOf(
                """{"peer_id":"did:key:z6MkuCarol","display_name":"Carol","trust_level":"Level1"}"""
            )
        )

        store.dispatch(EnclaveIntent.ImportManifest(manifest))

        val state = store.getState()
        assertTrue(state.isUnlocked)
        // Level 0 excluded -> personas with index 1, 2, 5
        assertEquals(3, state.availablePersonas.size)
        assertFalse(state.availablePersonas.any { it.isRootAnchor })
        assertEquals(1L, state.availablePersonas[0].index)
        assertEquals("Public Presence", state.availablePersonas[0].label)
        assertEquals(2L, state.availablePersonas[1].index)
        assertEquals("Engineering Persona", state.availablePersonas[1].label)
        assertEquals(5L, state.availablePersonas[2].index)
        assertEquals("Secret Alliance", state.availablePersonas[2].label)

        // Contact hydrated
        val contacts = contactStore.listContacts()
        assertEquals(1, contacts.size)
        assertEquals("Carol", contacts[0].displayName)
    }

    @Test
    fun testVaultBackupExportAndImportRoundtrip() {
        val cryptoBridge = DeterministicMockDidRustBridge()
        val rootSeed = SecureSeedBuffer(cryptoBridge.generateRootSeed())
        val passphrase = "correct-horse-battery-staple"
        val personasJson = """[{"level":1,"index":1,"didKey":"did:key:z6MkuTest1","label":"Public"}]"""
        val contactsJson = """{"contacts":[{"peer_id":"did:key:z6MkuPeer1","display_name":"Alice"}]}"""

        val armoredBackup = cryptoBridge.exportVaultBackup(
            rootSeed = rootSeed,
            personasJson = personasJson,
            contactsJson = contactsJson,
            passphrase = passphrase
        )
        assertNotNull(armoredBackup)
        assertTrue(armoredBackup.isNotEmpty())

        val imported = cryptoBridge.importVaultBackup(armoredBackup, passphrase)
        assertNotNull(imported)
        assertTrue(imported.rootSeed.contentEquals(rootSeed.copyBytes()))
        assertEquals(1, imported.personas.size)
        assertEquals(1, imported.contactsJson.size)
    }

    @Test
    fun testDependentLeafProvisioningImportAndRestrictions() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val tempPersonaFile = File.createTempFile("test_dep_personas", ".json")
        tempPersonaFile.deleteOnExit()
        val personaCache = FilePersonaCacheStore(tempPersonaFile)

        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = cryptoBridge,
            personaCacheStore = personaCache
        )

        val bundle = DependentProvisioningBundle(
            did = "did:key:z6MkuDependentLeafKey99",
            nostrPubkeyHex = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
            guardianDid = "did:key:z6MkuParentGuardianAnchor",
            petname = "Kid Tablet Leaf"
        )

        store.dispatch(EnclaveIntent.ImportDependentLeaf(bundle))

        val state = store.getState()
        assertTrue(state.isUnlocked)
        assertTrue(state.isDependentLeaf)
        assertTrue(state.hasBackedUpVault)
        assertTrue(state.isUnbackedBannerDismissed)

        // Only 1 persona present, not root anchor
        assertEquals(1, state.availablePersonas.size)
        val leafPersona = state.availablePersonas.first()
        assertEquals("did:key:z6MkuDependentLeafKey99", leafPersona.didKey)
        assertEquals("Kid Tablet Leaf", leafPersona.label)
        assertTrue(leafPersona.isDependentLeaf)
        assertFalse(leafPersona.isRootAnchor)
        assertEquals(leafPersona, state.activePersona)

        // Verify dependent leaf cannot derive new contextual personas (domain invariant)
        store.dispatch(EnclaveIntent.CreateContextualPersona("Rogue Persona"))
        val restrictedState = store.getState()
        assertEquals(1, restrictedState.availablePersonas.size)
        assertNotNull(restrictedState.error)
        assertTrue(restrictedState.error is EnclaveError.CryptoBridgeFailed)
        assertTrue(
            (restrictedState.error as EnclaveError.CryptoBridgeFailed).message.contains("restricted to their delegated persona")
        )
    }

    @Test
    fun testPersonaCacheStoreEnvelopeConformsToSpecV1() = runBlocking {
        val tempFile = File.createTempFile("persona_cache_spec", ".json")
        tempFile.deleteOnExit()
        val cacheStore = FilePersonaCacheStore(tempFile)

        val personas = listOf(
            Persona(
                level = 1,
                index = 1,
                didKey = "did:key:z6MkujsSdMm1j7QqUNaZo8U8kkcJNfFNikUQYJzmZX4wwgND",
                label = "David Byers",
                isDependentLeaf = false,
                nostrPubkeyHex = "e8a1f2c4b69d801247a3e5c9b7d8f1e2a3b4c5d6e7f8091a2b3c4d5e6f7a8b9c",
                active = true
            ),
            Persona(
                level = 1,
                index = 2,
                didKey = "did:key:z6MkuDependentKidLeaf",
                label = "Kid Leaf",
                isDependentLeaf = true,
                nostrPubkeyHex = "a1b2c3d4",
                active = true
            )
        )

        cacheStore.saveCachedPersonas(personas)

        // Verify JSON envelope schema on disk matching OMNI-ENCLAVE-SPEC-V1 §4.2
        val diskJson = tempFile.readText()
        assertTrue(diskJson.contains("\"cached_personas\""))
        assertTrue(diskJson.contains("\"is_dependent_leaf\": false") || diskJson.contains("\"is_dependent_leaf\":false"))
        assertTrue(diskJson.contains("\"is_dependent_leaf\": true") || diskJson.contains("\"is_dependent_leaf\":true"))
        assertTrue(diskJson.contains("\"derivation_index\": 1") || diskJson.contains("\"derivation_index\":1"))

        // Verify hydration restores isDependentLeaf flag
        val loaded = cacheStore.loadCachedPersonas()
        assertEquals(2, loaded.size)
        assertFalse(loaded[0].isDependentLeaf)
        assertTrue(loaded[1].isDependentLeaf)
        assertEquals("David Byers", loaded[0].label)
        assertEquals("Kid Leaf", loaded[1].label)
    }

    @Test
    fun testLegacyV1ToV2EnvelopeAutoUpgradeOnUnlock() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val sessionManager = me.iyou.mobile.core.crypto.EnclaveSessionManager()
        val authenticator = object : me.iyou.mobile.core.crypto.BiometricAuthenticator {
            override suspend fun authenticate(reason: String): Boolean = true
        }

        val rawSeed = cryptoBridge.generateRootSeed()
        val legacyV1Json = """{"ver":1,"kdf":"hkdf-sha256","salt_b64":"MDEyMzQ1Njc4OWFiY2RlZg==","nonce_b64":"MDEyMzQ1Njc4OWFi","ct_b64":"deadbeef"}"""
        seedStore.saveSeed(SecureSeedBuffer(rawSeed), me.iyou.mobile.core.domain.models.EnclaveUnlockMode.PASSPHRASE_ONLY, legacyV1Json)

        assertEquals(legacyV1Json, seedStore.loadWrappedPayload())

        // Unlock with passphrase triggers auto-upgrade
        sessionManager.unlockWithPassphrase(
            passphrase = "correct-horse-battery-staple",
            seedStore = seedStore,
            authenticator = authenticator,
            cryptoBridge = cryptoBridge
        )

        assertTrue(sessionManager.isUnlocked())

        // Stored payload must now be upgraded to ver 2 Argon2id
        val upgradedJson = seedStore.loadWrappedPayload()
        assertNotNull(upgradedJson)
        assertTrue(upgradedJson.contains("\"ver\":2"))
        assertTrue(upgradedJson.contains("argon2id"))
    }

    @Test
    fun testUnbackedVaultBannerLifecycle() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = cryptoBridge
        )

        // Locally created vault is unbacked initially
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        var state = store.getState()
        assertFalse(state.hasBackedUpVault)
        assertFalse(state.isUnbackedBannerDismissed)

        // Dismiss banner
        store.dispatch(EnclaveIntent.DismissUnbackedBanner)
        state = store.getState()
        assertFalse(state.hasBackedUpVault)
        assertTrue(state.isUnbackedBannerDismissed)

        // Mark vault backed up
        store.dispatch(EnclaveIntent.MarkVaultBackedUp)
        state = store.getState()
        assertTrue(state.hasBackedUpVault)
        assertTrue(state.isUnbackedBannerDismissed)
    }
}
