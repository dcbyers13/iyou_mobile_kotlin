package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonaArchiveRestoreTest {

    private fun tempFile(label: String): File =
        File.createTempFile("archive_${label}_${UUID.randomUUID().toString().take(8)}", ".json")
            .also { it.deleteOnExit() }

    private fun makeStore(): Triple<EnclaveStore, File, FileHomeSyncOutboxStore> {
        val personaFile = tempFile("personas")
        val outboxFile = tempFile("outbox")
        val personaCache = FilePersonaCacheStore(personaFile)
        val outbox = FileHomeSyncOutboxStore(outboxFile)
        val bridge = DeterministicMockDidRustBridge()
        val store = EnclaveStore(
            seedStore = InMemorySeedStore(),
            cryptoBridge = bridge,
            personaCacheStore = personaCache,
            homeSyncOutboxStore = outbox,
            preferencesStore = InMemoryEnclavePreferencesStore()
        )
        return Triple(store, personaFile, outbox)
    }

    @Test
    fun testLevel0AndLevel1ArchiveAndRestoreStrictlyBlocked(): Unit = runBlocking {
        val (store, personaFile, outbox) = makeStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val seed = store.sessionManager.getUnlockedSeed()
        val l0 = store.cryptoBridge.derivePersona(seed, 0)
        val l1 = store.getState().availablePersonas.first { it.isPublicPersona }

        // 1. Level 0 archive & restore strictly blocked with RootAnchorRestricted
        store.dispatch(EnclaveIntent.ArchivePersona(l0.didKey))
        assertTrue(store.getState().error is EnclaveError.RootAnchorRestricted)
        assertEquals(0, outbox.listPendingItems().size)

        store.dispatch(EnclaveIntent.RestorePersona(l0.didKey))
        assertTrue(store.getState().error is EnclaveError.RootAnchorRestricted)
        assertEquals(0, outbox.listPendingItems().size)

        // 2. Level 1 archive & restore strictly blocked
        store.dispatch(EnclaveIntent.ArchivePersona(l1.didKey))
        assertNotNull(store.getState().error)
        assertTrue(store.getState().availablePersonas.first { it.index == 1L }.active)
        assertEquals(0, outbox.listPendingItems().size)

        store.dispatch(EnclaveIntent.RestorePersona(l1.didKey))
        assertNotNull(store.getState().error)
        assertTrue(FilePersonaCacheStore(personaFile).loadCachedPersonas().first { it.index == 1L }.active)
        assertEquals(0, outbox.listPendingItems().size)
    }

    @Test
    fun testArchiveLevel2PersonaFallsBackToLevel1PersistsAndEnqueuesDelta(): Unit = runBlocking {
        val (store, personaFile, outbox) = makeStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val l1 = store.getState().availablePersonas.first { it.index == 1L }
        val l2 = store.getState().availablePersonas.first { it.index == 2L }

        // Select Level 2 persona as the active signer before archiving it
        store.dispatch(EnclaveIntent.SelectPersona(l2))
        assertEquals(l2.didKey, store.getState().activePersona.didKey)

        // Archive Level 2 persona
        store.dispatch(EnclaveIntent.ArchivePersona(l2.didKey))

        val state = store.getState()
        assertNull(state.error)
        // Active signer resets back to Level 1 Public Persona
        assertEquals(l1.didKey, state.activePersona.didKey)
        assertEquals(1L, state.activePersona.index)

        // Active/archived partitions reflect active == false
        assertEquals(listOf(1L), state.activePersonas.map { it.index })
        assertEquals(listOf(2L), state.archivedPersonas.map { it.index })
        assertFalse(state.availablePersonas.first { it.index == 2L }.active)

        // Persisted active == false survives disk reload
        val reloaded = FilePersonaCacheStore(personaFile).loadCachedPersonas()
        assertTrue(reloaded.first { it.index == 1L }.active)
        assertFalse(reloaded.first { it.index == 2L }.active)

        // Enqueued PendingSyncItem delta carries active = false
        val outboxItems = outbox.listPendingItems()
        assertEquals(1, outboxItems.size)
        assertEquals(SyncItemKind.PERSONA_UPDATE, outboxItems[0].kind)
        val payload = Json.parseToJsonElement(outboxItems[0].payloadJson).jsonObject
        assertEquals(l2.profileId, payload["profile_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(2L, payload["derivation_index"]?.jsonPrimitive?.long)
        assertEquals(false, payload["active"]?.jsonPrimitive?.boolean)

        // Selecting an archived persona is rejected until restored
        store.dispatch(EnclaveIntent.SelectPersonaById(l2.didKey))
        assertEquals(l1.didKey, store.getState().activePersona.didKey)
        assertNotNull(store.getState().error)
        Unit
    }

    @Test
    fun testIndexMonotonicityNeverRecyclesArchivedDerivationIndex(): Unit = runBlocking {
        val (store, personaFile, _) = makeStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        // Create index 3 burner, then archive both index 2 and index 3
        store.dispatch(EnclaveIntent.CreateContextualPersona(label = "Burner Three", handle = "burner3"))
        val l2 = store.getState().availablePersonas.first { it.index == 2L }
        val l3 = store.getState().availablePersonas.first { it.index == 3L }
        store.dispatch(EnclaveIntent.ArchivePersona(l2.didKey))
        store.dispatch(EnclaveIntent.ArchivePersona(l3.didKey))

        assertEquals(listOf(1L), store.getState().activePersonas.map { it.index })
        assertEquals(listOf(2L, 3L), store.getState().archivedPersonas.map { it.index })

        // Creating a new contextual persona must allocate max(derivationIndex) + 1 = 4 (never 2 or 3)
        store.dispatch(EnclaveIntent.CreateContextualPersona(label = "Burner Four", handle = "burner4"))

        val state = store.getState()
        assertEquals(listOf(1L, 4L), state.activePersonas.map { it.index })
        assertEquals(listOf(2L, 3L), state.archivedPersonas.map { it.index })
        assertEquals(listOf(1L, 2L, 3L, 4L), state.availablePersonas.map { it.index })
        assertEquals(
            listOf(1L, 2L, 3L, 4L),
            FilePersonaCacheStore(personaFile).loadCachedPersonas().map { it.index }
        )
    }

    @Test
    fun testRestoreArchivedPersonaPersistsAndEnqueuesActiveTrueDelta(): Unit = runBlocking {
        val (store, personaFile, outbox) = makeStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val l2 = store.getState().availablePersonas.first { it.index == 2L }
        store.dispatch(EnclaveIntent.ArchivePersona(l2.didKey))
        outbox.clearOutbox()

        // Restore Level 2 persona
        store.dispatch(EnclaveIntent.RestorePersona(l2.didKey))

        val state = store.getState()
        assertNull(state.error)
        assertTrue(state.archivedPersonas.isEmpty())
        assertEquals(listOf(1L, 2L), state.activePersonas.map { it.index })
        assertTrue(state.availablePersonas.first { it.index == 2L }.active)

        // Persisted active == true survives disk reload
        val reloaded = FilePersonaCacheStore(personaFile).loadCachedPersonas()
        assertTrue(reloaded.first { it.index == 2L }.active)

        // Outbox delta carries active = true
        val outboxItems = outbox.listPendingItems()
        assertEquals(1, outboxItems.size)
        val payload = Json.parseToJsonElement(outboxItems[0].payloadJson).jsonObject
        assertEquals(l2.profileId, payload["profile_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(2L, payload["derivation_index"]?.jsonPrimitive?.long)
        assertEquals(true, payload["active"]?.jsonPrimitive?.boolean)

        // Restored persona can be selected again
        val restored = state.availablePersonas.first { it.index == 2L }
        store.dispatch(EnclaveIntent.SelectPersona(restored))
        assertEquals(restored.didKey, store.getState().activePersona.didKey)
        assertNull(store.getState().error)
    }
}
