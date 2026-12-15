package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.network.DeterministicMockHomeSyncFlushService
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UniversalHandleAndOutboxSyncTest {

    @Test
    fun testPersonaAndPeerContactHandleMetadata() = runBlocking {
        // 1. Persona RFC-006 handle and nip05
        val persona = Persona(
            level = 1,
            index = 1,
            didKey = "did:key:z6MkuTest123",
            label = "Chief Identity",
            handle = "dcbyers13",
            nip05 = "dcbyers13@iyou.me"
        )
        assertEquals("dcbyers13", persona.handle)
        assertEquals("dcbyers13@iyou.me", persona.nip05)

        // 2. PersonaCacheStore persistence of handle/nip05
        val tempCacheFile = File.createTempFile("persona_cache_handles", ".json")
        tempCacheFile.deleteOnExit()
        val cacheStore = FilePersonaCacheStore(tempCacheFile)

        cacheStore.saveCachedPersonas(listOf(persona))
        val reloadedPersonas = cacheStore.loadCachedPersonas()
        assertEquals(1, reloadedPersonas.size)
        assertEquals("dcbyers13", reloadedPersonas.first().handle)
        assertEquals("dcbyers13@iyou.me", reloadedPersonas.first().nip05)

        // 3. PeerContact handle and nip05
        val contact = PeerContact(
            peerId = "did:key:z6MkuPeer456",
            displayName = "Alice Explorer",
            handle = "@alice",
            nip05 = "alice@sovereign.me",
            trustLevel = PeerTrustLevel.LEVEL1
        )
        assertEquals("@alice", contact.handle)
        assertEquals("alice@sovereign.me", contact.nip05)
    }

    @Test
    fun testDeepLinkRouterHandleAndNip05() {
        val router = DeepLinkRouter()

        // 1. iyoucontact://add with handle & nip05
        val uri = "iyoucontact://add?did=did:key:z6MkuTestAlice&pubkey=abc123hex&name=Alice&handle=alice&nip05=alice@iyou.me&level=1&ver=1"
        val route = router.parse(uri)
        assertTrue(route is ParsedRoute.ContactAddRoute)
        assertEquals("did:key:z6MkuTestAlice", route.proposal.did)
        assertEquals("Alice", route.proposal.name)
        assertEquals("abc123hex", route.proposal.nostrPubkeyHex)
        assertEquals("alice", route.proposal.handle)
        assertEquals("alice@iyou.me", route.proposal.nip05)

        // 2. Universal Link https://chat.iyou.me/?add=...
        val universalUri = "https://chat.iyou.me/?add=did:key:z6MkuTestBob&name=Bob&handle=@bob"
        val universalRoute = router.parse(universalUri)
        assertTrue(universalRoute is ParsedRoute.ContactAddRoute)
        assertEquals("did:key:z6MkuTestBob", universalRoute.proposal.did)
        assertEquals("Bob", universalRoute.proposal.name)
        assertEquals("@bob", universalRoute.proposal.handle)
        assertNull(universalRoute.proposal.nip05)
    }

    @Test
    fun testHomeSyncFlushServiceOnlineDrain() = runBlocking {
        val tempOutboxFile = File.createTempFile("test_outbox_online", ".json")
        tempOutboxFile.deleteOnExit()
        val outboxStore = FileHomeSyncOutboxStore(tempOutboxFile)
        val bridge = DeterministicMockDidRustBridge()
        val flushService = DeterministicMockHomeSyncFlushService(
            shouldFailOnline = false,
            outboxStore = outboxStore,
            cryptoBridge = bridge
        )

        // Enqueue 2 pending items
        outboxStore.enqueueItem(PendingSyncItem(kind = SyncItemKind.PERSONA_UPDATE, payloadJson = """{"label":"L2 Gaming"}"""))
        outboxStore.enqueueItem(PendingSyncItem(kind = SyncItemKind.CONTACT_UPSERT, payloadJson = """{"peer_id":"did:key:z6MkPeer"}"""))
        assertEquals(2, outboxStore.listPendingItems().size)

        val seedBuffer = SecureSeedBuffer(bridge.generateRootSeed())
        val result = flushService.flushOutbox(
            seed = seedBuffer,
            deviceDerivationIndex = 1L,
            relayEndpoints = listOf("wss://relay.iyou.me")
        )

        assertTrue(result.isOnlineSuccess)
        assertEquals(2, result.flushedCount)
        assertEquals(0, result.remainingCount)
        assertNull(result.offlinePayloadUri)
        assertEquals(0, outboxStore.listPendingItems().size)
    }

    @Test
    fun testHomeSyncFlushServiceOfflineFallback() = runBlocking {
        val tempOutboxFile = File.createTempFile("test_outbox_offline", ".json")
        tempOutboxFile.deleteOnExit()
        val outboxStore = FileHomeSyncOutboxStore(tempOutboxFile)
        val bridge = DeterministicMockDidRustBridge()
        val flushService = DeterministicMockHomeSyncFlushService(
            shouldFailOnline = true,
            outboxStore = outboxStore,
            cryptoBridge = bridge
        )

        outboxStore.enqueueItem(PendingSyncItem(kind = SyncItemKind.CONTACT_UPSERT, payloadJson = """{"peer_id":"did:key:z6MkOffline"}"""))
        assertEquals(1, outboxStore.listPendingItems().size)

        val seedBuffer = SecureSeedBuffer(bridge.generateRootSeed())
        val result = flushService.flushOutbox(
            seed = seedBuffer,
            deviceDerivationIndex = 1L,
            relayEndpoints = listOf("wss://relay.iyou.me")
        )

        assertFalse(result.isOnlineSuccess)
        assertEquals(0, result.flushedCount)
        assertEquals(1, result.remainingCount)
        assertNotNull(result.offlinePayloadUri)
        assertTrue(result.offlinePayloadUri!!.startsWith("iyouhome://sync?delta="))
        assertEquals(1, outboxStore.listPendingItems().size)
    }

    @Test
    fun testEnclaveStoreSyncIntentDispatch() = runBlocking {
        val seedStore = InMemorySeedStore()
        val bridge = DeterministicMockDidRustBridge()
        val tempOutboxFile = File.createTempFile("test_store_outbox", ".json")
        tempOutboxFile.deleteOnExit()
        val outboxStore = FileHomeSyncOutboxStore(tempOutboxFile)
        val flushService = DeterministicMockHomeSyncFlushService(
            shouldFailOnline = false,
            outboxStore = outboxStore,
            cryptoBridge = bridge
        )

        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = bridge,
            homeSyncOutboxStore = outboxStore,
            homeSyncFlushService = flushService,
            preferencesStore = InMemoryEnclavePreferencesStore()
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        assertEquals(0, store.getState().pendingSyncCount)

        // Pair against the existing root seed (same-root manifest) so the
        // Sync Now push leg is attempted instead of cleanly skipped.
        store.dispatch(
            EnclaveIntent.ImportManifest(
                manifest = PairedVaultManifest(
                    rootSeed = store.sessionManager.getUnlockedSeed().copyBytes(),
                    personas = emptyList()
                ),
                pairedHomeDeviceDid = "did:key:z6MkDesktopHome"
            )
        )

        // Create contextual persona: auto-enqueues sync item
        store.dispatch(EnclaveIntent.CreateContextualPersona(label = "Substack"))
        var s = store.getState()
        assertEquals(1, s.pendingSyncCount)

        // Flush outbox
        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)
        s = store.getState()
        assertEquals(0, s.pendingSyncCount)
        assertTrue(s.statusMessage?.contains("Synchronized") == true)

        // Generate offline QR when empty
        store.dispatch(EnclaveIntent.GenerateOfflineSyncQr)
        s = store.getState()
        assertNull(s.offlineSyncQrPayload)

        // Enqueue item and generate offline QR
        outboxStore.enqueueItem(PendingSyncItem(kind = SyncItemKind.GENERIC_ACTION, payloadJson = """{"action":"test"}"""))
        store.dispatch(EnclaveIntent.GenerateOfflineSyncQr)
        s = store.getState()
        assertNotNull(s.offlineSyncQrPayload)
        assertTrue(s.offlineSyncQrPayload!!.startsWith("iyouhome://sync?delta="))

        // Dismiss offline QR
        store.dispatch(EnclaveIntent.DismissOfflineSyncQr)
        s = store.getState()
        assertNull(s.offlineSyncQrPayload)
    }
}
