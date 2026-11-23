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
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.storage.FileEnclavePreferencesStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MultiModeUnlockAndSettingsTest {

    @Test
    fun testSwitchUnlockModesAndUnwrap() = runBlocking {
        val manager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val seedStore = InMemorySeedStore()
        val bridge = DeterministicMockDidRustBridge()
        val auth = MockBiometricAuthenticator()

        val dummyBytes = ByteArray(32) { 0x33.toByte() }
        seedStore.saveSeed(SecureSeedBuffer(dummyBytes))
        manager.unlock(seedStore, auth)

        // Switch to Passphrase Only
        manager.switchUnlockMode(
            newMode = EnclaveUnlockMode.PASSPHRASE_ONLY,
            currentPassphrase = null,
            newPassphrase = "SecretPassphrase123",
            seedStore = seedStore,
            cryptoBridge = bridge,
            authenticator = auth
        )

        assertEquals(EnclaveUnlockMode.PASSPHRASE_ONLY, seedStore.getUnlockMode())

        // Lock and unlock with passphrase
        manager.lockImmediately()
        assertFalse(manager.isUnlocked())

        manager.unlockWithPassphrase("SecretPassphrase123", seedStore, auth, bridge)
        assertTrue(manager.isUnlocked())

        // Reject bad passphrase
        manager.lockImmediately()
        assertFailsWith<EnclaveError.PairingDecryptionFailed> {
            manager.unlockWithPassphrase("wrong-pin", seedStore, auth, bridge)
        }
    }

    @Test
    fun testEnclaveStoreSettingsAndCustomLabels() = runBlocking {
        val seedStore = InMemorySeedStore()
        val tempCacheFile = File.createTempFile("persona_cache", ".json")
        tempCacheFile.deleteOnExit()
        val cacheStore = FilePersonaCacheStore(tempCacheFile)
        val prefsStore = InMemoryEnclavePreferencesStore()

        val store = EnclaveStore(
            seedStore = seedStore,
            personaCacheStore = cacheStore,
            preferencesStore = prefsStore
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        var s = store.getState()
        assertTrue(s.isUnlocked)

        // Update Persona Label
        val l1Key = s.activePersona.didKey
        store.dispatch(EnclaveIntent.UpdatePersonaLabel(l1Key, "Chief Identity Officer"))
        s = store.getState()
        assertEquals("Chief Identity Officer", s.activePersona.label)

        // Simple mode toggle
        store.dispatch(EnclaveIntent.SetSimpleMode(true))
        s = store.getState()
        assertTrue(s.isSimpleMode)

        // Grace window update
        store.dispatch(EnclaveIntent.SetGraceWindow(GraceWindowDuration.FIFTEEN_MINUTES))
        s = store.getState()
        assertEquals(GraceWindowDuration.FIFTEEN_MINUTES, s.graceWindow)

        // Verify personas accessor
        assertEquals(s.availablePersonas, s.personas)
        val l2Persona = s.personas.first { it.level > 1 || it.index > 1L }

        // Select persona by object
        store.dispatch(EnclaveIntent.SelectPersona(l2Persona))
        s = store.getState()
        assertEquals(l2Persona.id, s.activePersona.id)

        // Select persona by id / didKey string
        store.dispatch(EnclaveIntent.SelectPersona(l1Key))
        s = store.getState()
        assertEquals(l1Key, s.activePersona.id)

        store.dispatch(EnclaveIntent.SelectPersonaById(l2Persona.id))
        s = store.getState()
        assertEquals(l2Persona.id, s.activePersona.id)
    }

    @Test
    fun testFirstUseGraceWindowSetupPersistence() = runBlocking {
        val tempPrefsFile = File.createTempFile("test_prefs", ".json")
        tempPrefsFile.deleteOnExit()
        val filePrefs = FileEnclavePreferencesStore(tempPrefsFile)

        // 1. Initial state defaults to false
        assertFalse(filePrefs.hasCompletedGraceWindowSetup())

        // 2. Direct save on preferences store persists true
        filePrefs.saveCompletedGraceWindowSetup(true)
        assertTrue(filePrefs.hasCompletedGraceWindowSetup())

        // Reload fresh preferences store instance pointing to same file
        val reloadedPrefs = FileEnclavePreferencesStore(tempPrefsFile)
        assertTrue(reloadedPrefs.hasCompletedGraceWindowSetup())

        // 3. Integration with EnclaveStore
        val unconfiguredPrefs = InMemoryEnclavePreferencesStore()
        val seedStore = InMemorySeedStore()
        val bridge = DeterministicMockDidRustBridge()
        val tempCacheFile = File.createTempFile("test_cache", ".json")
        tempCacheFile.deleteOnExit()
        val personaCache = FilePersonaCacheStore(tempCacheFile)

        val enclaveStore = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = bridge,
            personaCacheStore = personaCache,
            preferencesStore = unconfiguredPrefs
        )

        // Bootstrap: initial state hasCompletedGraceWindowSetup is false
        enclaveStore.dispatch(EnclaveIntent.Bootstrap)
        var state = enclaveStore.getState()
        assertFalse(state.hasCompletedGraceWindowSetup)
        assertEquals(GraceWindowDuration.FIVE_MINUTES, state.graceWindow)

        // Dispatch CompleteInitialGraceWindowSetup
        enclaveStore.dispatch(EnclaveIntent.CompleteInitialGraceWindowSetup(GraceWindowDuration.FIFTEEN_MINUTES))
        state = enclaveStore.getState()
        assertTrue(state.hasCompletedGraceWindowSetup)
        assertEquals(GraceWindowDuration.FIFTEEN_MINUTES, state.graceWindow)
        assertTrue(unconfiguredPrefs.hasCompletedGraceWindowSetup())

        // Verify with Immediate (0m) as well
        enclaveStore.dispatch(EnclaveIntent.CompleteInitialGraceWindowSetup(GraceWindowDuration.IMMEDIATE))
        state = enclaveStore.getState()
        assertTrue(state.hasCompletedGraceWindowSetup)
        assertEquals(GraceWindowDuration.IMMEDIATE, state.graceWindow)
    }
}
