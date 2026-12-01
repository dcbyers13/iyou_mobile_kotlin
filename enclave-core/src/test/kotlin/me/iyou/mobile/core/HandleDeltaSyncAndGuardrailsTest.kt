package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandleDeltaSyncAndGuardrailsTest {

    @Test
    fun testHandleNormalizationValidationAndLevel0Blocking() {
        // Valid handle with leading @ strips prefix and derives <handle>@iyou.me
        val (h1, n1) = Persona.normalizeHandle("  @Alice_Dev-01  ")
        assertEquals("Alice_Dev-01", h1)
        assertEquals("Alice_Dev-01@iyou.me", n1)

        // Blank/null clears handle & nip05
        val (hBlank, nBlank) = Persona.normalizeHandle("   ")
        assertNull(hBlank)
        assertNull(nBlank)

        val (hAtOnly, nAtOnly) = Persona.normalizeHandle("@")
        assertNull(hAtOnly)
        assertNull(nAtOnly)

        // Too short (<3), too long (>30), or invalid characters rejected
        assertFailsWith<EnclaveError.InvalidHandle> { Persona.normalizeHandle("ab") }
        assertFailsWith<EnclaveError.InvalidHandle> { Persona.normalizeHandle("a".repeat(31)) }
        assertFailsWith<EnclaveError.InvalidHandle> { Persona.normalizeHandle("bad handle!") }
        assertFailsWith<EnclaveError.InvalidHandle> { Persona.normalizeHandle("alice.dev") }

        // PendingSyncItem.personaUpdate strictly blocks Level 0
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            PendingSyncItem.personaUpdate(
                derivationIndex = 0L,
                level = 0,
                did = "did:key:z6MkRoot",
                label = "Root",
                handle = "root_anchor"
            )
        }
    }

    @Test
    fun testLevel2PersonaCreateAndUpdateEnqueueHandleAndNip05Deltas() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cacheFile = File.createTempFile("persona_cache_deltas", ".json").apply { deleteOnExit() }
        val outboxFile = File.createTempFile("outbox_deltas", ".json").apply { deleteOnExit() }
        val cacheStore = FilePersonaCacheStore(cacheFile)
        val outboxStore = FileHomeSyncOutboxStore(outboxFile)
        val prefsStore = InMemoryEnclavePreferencesStore()

        val store = EnclaveStore(
            seedStore = seedStore,
            authenticator = MockBiometricAuthenticator(),
            cryptoBridge = DeterministicMockDidRustBridge(),
            personaCacheStore = cacheStore,
            homeSyncOutboxStore = outboxStore,
            preferencesStore = prefsStore
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        assertEquals(0, outboxStore.listPendingItems().size)

        // 1. Create L2+ persona with @handle -> queues PendingSyncItem with normalized handle & nip05
        store.dispatch(EnclaveIntent.CreateContextualPersona(label = "Work Profile", handle = "@alice_work"))
        var state = store.getState()
        val created = state.availablePersonas.firstOrNull { it.label == "Work Profile" }
        assertNotNull(created)
        assertEquals("alice_work", created.handle)
        assertEquals("alice_work@iyou.me", created.nip05)
        assertTrue(created.index >= 2L)

        val itemsAfterCreate = outboxStore.listPendingItems()
        assertEquals(1, itemsAfterCreate.size)
        assertEquals(SyncItemKind.PERSONA_UPDATE, itemsAfterCreate[0].kind)
        val createJson = Json.parseToJsonElement(itemsAfterCreate[0].payloadJson).jsonObject
        assertEquals(created.index, createJson["derivation_index"]?.jsonPrimitive?.long)
        assertEquals(created.level, createJson["level"]?.jsonPrimitive?.int)
        assertEquals(created.didKey, createJson["did"]?.jsonPrimitive?.content)
        assertEquals("Work Profile", createJson["display_name"]?.jsonPrimitive?.content)
        assertEquals("alice_work", createJson["handle"]?.jsonPrimitive?.content)
        assertEquals("alice_work@iyou.me", createJson["nip05"]?.jsonPrimitive?.content)

        // 2. Update L2+ persona label & handle -> enqueues updated delta carrying new handle & nip05
        store.dispatch(
            EnclaveIntent.UpdatePersonaProfile(
                didKey = created.didKey,
                newLabel = "Work HQ",
                handle = "alice_hq"
            )
        )
        state = store.getState()
        val updated = state.availablePersonas.first { it.didKey == created.didKey }
        assertEquals("Work HQ", updated.label)
        assertEquals("alice_hq", updated.handle)
        assertEquals("alice_hq@iyou.me", updated.nip05)

        val itemsAfterUpdate = outboxStore.listPendingItems()
        assertEquals(2, itemsAfterUpdate.size)
        val updateJson = Json.parseToJsonElement(itemsAfterUpdate[1].payloadJson).jsonObject
        assertEquals("Work HQ", updateJson["label"]?.jsonPrimitive?.content)
        assertEquals("alice_hq", updateJson["handle"]?.jsonPrimitive?.content)
        assertEquals("alice_hq@iyou.me", updateJson["nip05"]?.jsonPrimitive?.content)

        // 3. Reject invalid handle on update (leaves state intact with EnclaveError.InvalidHandle)
        store.dispatch(
            EnclaveIntent.UpdatePersonaHandle(
                didKey = created.didKey,
                handle = "no!"
            )
        )
        state = store.getState()
        assertTrue(state.error is EnclaveError.InvalidHandle)
        assertEquals("alice_hq", state.availablePersonas.first { it.didKey == created.didKey }.handle)

        // 4. Reject Level 0 DID profile update explicitly
        val rootDid = DeterministicMockDidRustBridge()
            .derivePersona(store.sessionManager.getUnlockedSeed(), 0L).didKey
        store.dispatch(
            EnclaveIntent.UpdatePersonaProfile(
                didKey = rootDid,
                newLabel = "Hacked Root",
                handle = "root_handle"
            )
        )
        state = store.getState()
        assertEquals(EnclaveError.RootAnchorRestricted, state.error)
    }

    @Test
    fun testInPlacePersonaCacheHydrationAndManifestRefresh() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cacheFile = File.createTempFile("persona_cache_refresh", ".json").apply { deleteOnExit() }
        val cacheStore = FilePersonaCacheStore(cacheFile)
        val prefsStore = InMemoryEnclavePreferencesStore()
        val bridge = DeterministicMockDidRustBridge()

        val store = EnclaveStore(
            seedStore = seedStore,
            authenticator = MockBiometricAuthenticator(),
            cryptoBridge = bridge,
            personaCacheStore = cacheStore,
            preferencesStore = prefsStore
        )

        val rootSeed = bridge.generateRootSeed()
        val initialManifest = PairedVaultManifest(
            rootSeed = rootSeed,
            personas = listOf(
                // Level 0 must be strictly excluded
                PairingManifestPersona(
                    profileId = "root-0",
                    name = "Master Anchor",
                    level = 0,
                    derivationIndex = 0,
                    active = false,
                    handle = "root_forbidden",
                    nip05 = "root_forbidden@iyou.me"
                ),
                PairingManifestPersona(
                    profileId = "default-persona",
                    name = "Alice Primary",
                    level = 1,
                    derivationIndex = 1,
                    active = true,
                    handle = "@alice_v1",
                    nip05 = null
                ),
                PairingManifestPersona(
                    profileId = "persona-2",
                    name = "Gaming",
                    level = 2,
                    derivationIndex = 2,
                    active = false,
                    handle = "alice_gg",
                    nip05 = "alice_gg@iyou.me"
                )
            )
        )

        store.dispatch(
            EnclaveIntent.ImportManifest(
                manifest = initialManifest,
                pairedHomeDeviceDid = "did:key:z6MkDesktopHome123"
            )
        )
        var state = store.getState()
        assertEquals("did:key:z6MkDesktopHome123", state.pairedHomeDeviceDid)
        assertFalse(state.isStandaloneUnpaired)
        assertTrue(state.availablePersonas.none { it.isRootAnchor || it.index == 0L })
        assertEquals("Alice Primary", state.activePersona.label)
        assertEquals("alice_v1", state.activePersona.handle)
        assertEquals("alice_v1@iyou.me", state.activePersona.nip05)

        // Newer manifest / delta refreshes existing personas in place (including activePersona & cache file)
        store.dispatch(
            EnclaveIntent.RefreshPersonasFromManifest(
                personas = listOf(
                    PairingManifestPersona(
                        profileId = "root-0",
                        name = "Still Forbidden",
                        level = 0,
                        derivationIndex = 0,
                        active = false,
                        handle = "nope"
                    ),
                    PairingManifestPersona(
                        profileId = "default-persona",
                        name = "Alice Sovereign",
                        level = 1,
                        derivationIndex = 1,
                        active = true,
                        handle = "alice_v2",
                        nip05 = "alice_v2@iyou.me"
                    ),
                    PairingManifestPersona(
                        profileId = "persona-3",
                        name = "Community",
                        level = 2,
                        derivationIndex = 3,
                        active = false,
                        handle = "alice_comm",
                        nip05 = null
                    )
                )
            )
        )

        state = store.getState()
        assertTrue(state.availablePersonas.none { it.isRootAnchor || it.index == 0L })
        assertEquals(3, state.availablePersonas.size)
        assertEquals("Alice Sovereign", state.activePersona.label)
        assertEquals("alice_v2", state.activePersona.handle)
        assertEquals("alice_v2@iyou.me", state.activePersona.nip05)

        // Existing index 2 persona preserved while index 1 refreshed and index 3 added
        val reloadedCache = FilePersonaCacheStore(cacheFile).loadCachedPersonas()
        assertEquals(3, reloadedCache.size)
        assertEquals("alice_v2", reloadedCache.first { it.index == 1L }.handle)
        assertEquals("alice_gg", reloadedCache.first { it.index == 2L }.handle)
        assertEquals("alice_comm", reloadedCache.first { it.index == 3L }.handle)
        assertEquals("alice_comm@iyou.me", reloadedCache.first { it.index == 3L }.nip05)
    }

    @Test
    fun testUnpairedMobileFirstLevel1DisplayNameAndHandleUpdate() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cacheFile = File.createTempFile("persona_cache_standalone", ".json").apply { deleteOnExit() }
        val outboxFile = File.createTempFile("outbox_standalone", ".json").apply { deleteOnExit() }
        val cacheStore = FilePersonaCacheStore(cacheFile)
        val outboxStore = FileHomeSyncOutboxStore(outboxFile)
        val prefsStore = InMemoryEnclavePreferencesStore()

        val store = EnclaveStore(
            seedStore = seedStore,
            authenticator = MockBiometricAuthenticator(),
            cryptoBridge = DeterministicMockDidRustBridge(),
            personaCacheStore = cacheStore,
            homeSyncOutboxStore = outboxStore,
            preferencesStore = prefsStore
        )

        // Fresh standalone vault is unpaired and unbacked
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        var state = store.getState()
        assertNull(state.pairedHomeDeviceDid)
        assertTrue(state.isStandaloneUnpaired)
        assertFalse(state.hasBackedUpVault)

        // Edit Level 1 display_name and @handle locally while unpaired
        val l1 = state.availablePersonas.first { it.isPublicPersona }
        store.dispatch(
            EnclaveIntent.UpdatePersonaProfile(
                didKey = l1.didKey,
                newLabel = "Elena Sovereign",
                handle = "@elena_mobile"
            )
        )
        state = store.getState()
        assertNull(state.error)
        assertEquals("Elena Sovereign", state.activePersona.label)
        assertEquals("elena_mobile", state.activePersona.handle)
        assertEquals("elena_mobile@iyou.me", state.activePersona.nip05)

        // Persisted in PersonaCacheStore across reload
        val cachedL1 = FilePersonaCacheStore(cacheFile).loadCachedPersonas().first { it.index == 1L }
        assertEquals("Elena Sovereign", cachedL1.label)
        assertEquals("elena_mobile", cachedL1.handle)
        assertEquals("elena_mobile@iyou.me", cachedL1.nip05)

        // Outbox does not enqueue L1 updates (only L2+ persona_update deltas target iyou_home)
        assertEquals(0, outboxStore.listPendingItems().size)
    }
}
