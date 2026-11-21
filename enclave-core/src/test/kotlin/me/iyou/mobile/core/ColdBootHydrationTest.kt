package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColdBootHydrationTest {

    @Test
    fun testColdBootUninitialized() = runBlocking {
        val seedStore = InMemorySeedStore()
        val store = EnclaveStore(seedStore = seedStore)

        store.dispatch(EnclaveIntent.Bootstrap)
        val state = store.getState()
        assertEquals(EnclaveStatus.Uninitialized, state.status)
    }

    @Test
    fun testColdBootHydratesCachedPersonasWithoutBiometrics() = runBlocking {
        val seedStore = InMemorySeedStore()
        val dummyBytes = ByteArray(32) { 0x88.toByte() }
        seedStore.saveSeed(SecureSeedBuffer(dummyBytes))

        val tempCacheFile = File.createTempFile("cold_persona_cache", ".json")
        tempCacheFile.deleteOnExit()
        val cacheStore = FilePersonaCacheStore(tempCacheFile)

        val cachedPersonas = listOf(
            Persona(level = 0, index = 0, didKey = "did:key:z6MkRootAnchor", label = "Master Anchor"),
            Persona(level = 1, index = 1, didKey = "did:key:z6MkPublicPersona", label = "Public Identity"),
            Persona(level = 2, index = 2, didKey = "did:key:z6MkContextual", label = "Poly Persona")
        )
        cacheStore.saveCachedPersonas(cachedPersonas)

        val store = EnclaveStore(
            seedStore = seedStore,
            personaCacheStore = cacheStore
        )

        store.dispatch(EnclaveIntent.Bootstrap)
        val state = store.getState()
        assertEquals(EnclaveStatus.Locked, state.status)
        assertEquals(3, state.availablePersonas.size)
        assertEquals("did:key:z6MkPublicPersona", state.activePersona.didKey)
        assertEquals("Public Identity", state.activePersona.label)

        // Unlock
        store.dispatch(EnclaveIntent.UnlockEnclave)
        val unlockedState = store.getState()
        assertTrue(unlockedState.isUnlocked)
    }
}
