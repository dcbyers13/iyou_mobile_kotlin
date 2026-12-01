package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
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
import java.security.MessageDigest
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

        // Simple Mode is the default experience on fresh installs
        assertTrue(s.isSimpleMode)
        assertTrue(prefsStore.isSimpleMode())

        // Advanced Mode toggle disables Simple Mode; toggling off restores Simple Mode
        store.dispatch(EnclaveIntent.SetSimpleMode(false))
        s = store.getState()
        assertFalse(s.isSimpleMode)
        assertFalse(prefsStore.isSimpleMode())

        store.dispatch(EnclaveIntent.SetSimpleMode(true))
        s = store.getState()
        assertTrue(s.isSimpleMode)
        assertTrue(prefsStore.isSimpleMode())

        // Verify FileEnclavePreferencesStore defaults isSimpleMode to true on fresh file
        val tempSimplePrefsFile = File.createTempFile("prefs_simple_default", ".json")
        tempSimplePrefsFile.delete()
        tempSimplePrefsFile.deleteOnExit()
        val fileSimplePrefs = FileEnclavePreferencesStore(tempSimplePrefsFile)
        assertTrue(fileSimplePrefs.isSimpleMode())
        fileSimplePrefs.saveSimpleMode(false)
        assertFalse(FileEnclavePreferencesStore(tempSimplePrefsFile).isSimpleMode())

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

    @Test
    fun testAppearanceAndWallpaperLifecycle() = runBlocking {
        val tempPrefsFile = File.createTempFile("test_prefs_appearance", ".json")
        tempPrefsFile.deleteOnExit()
        val filePrefs = FileEnclavePreferencesStore(tempPrefsFile)

        // 1. Initial appearance defaults
        assertEquals(EnclaveThemeMode.OBSIDIAN_DARK, filePrefs.loadThemeMode())
        assertEquals(EnclaveAccentColor.VIOLET, filePrefs.loadAccentColor())
        assertEquals(null, filePrefs.loadBackgroundImageFilename())

        // 2. Direct save on preferences store persists and rehydrates
        filePrefs.saveThemeMode(EnclaveThemeMode.AUDITOR_DAYLIGHT)
        filePrefs.saveAccentColor(EnclaveAccentColor.EMERALD)
        assertEquals(EnclaveThemeMode.AUDITOR_DAYLIGHT, filePrefs.loadThemeMode())
        assertEquals(EnclaveAccentColor.EMERALD, filePrefs.loadAccentColor())

        // Test saving background image data
        val dummyPngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val savedPath = filePrefs.saveBackgroundImageData(dummyPngBytes)
        assertEquals(savedPath, filePrefs.loadBackgroundImageFilename())
        val savedFile = File(tempPrefsFile.parentFile, "wallpapers/$savedPath")
        assertTrue(savedFile.exists())
        assertEquals(dummyPngBytes.size.toLong(), savedFile.length())

        // Reload fresh preferences store instance pointing to same file
        val reloadedPrefs = FileEnclavePreferencesStore(tempPrefsFile)
        assertEquals(EnclaveThemeMode.AUDITOR_DAYLIGHT, reloadedPrefs.loadThemeMode())
        assertEquals(EnclaveAccentColor.EMERALD, reloadedPrefs.loadAccentColor())
        assertEquals(savedPath, reloadedPrefs.loadBackgroundImageFilename())

        // Clear background image
        filePrefs.clearBackgroundImage()
        assertEquals(null, filePrefs.loadBackgroundImageFilename())
        assertFalse(File(savedPath).exists())

        // 3. Integration with EnclaveStore
        val seedStore = InMemorySeedStore()
        val unconfiguredPrefs = InMemoryEnclavePreferencesStore()
        val store = EnclaveStore(
            seedStore = seedStore,
            preferencesStore = unconfiguredPrefs
        )

        // Bootstrap: initial state reflects default appearance
        store.dispatch(EnclaveIntent.Bootstrap)
        var s = store.getState()
        assertEquals(EnclaveThemeMode.OBSIDIAN_DARK, s.themeMode)
        assertEquals(EnclaveAccentColor.VIOLET, s.accentColor)
        assertEquals(null, s.backgroundImageFilename)

        // Dispatch SetThemeMode
        store.dispatch(EnclaveIntent.SetThemeMode(EnclaveThemeMode.AUDITOR_DAYLIGHT))
        s = store.getState()
        assertEquals(EnclaveThemeMode.AUDITOR_DAYLIGHT, s.themeMode)
        assertEquals(EnclaveThemeMode.AUDITOR_DAYLIGHT, unconfiguredPrefs.loadThemeMode())

        // Dispatch SetAccentColor
        store.dispatch(EnclaveIntent.SetAccentColor(EnclaveAccentColor.AMBER))
        s = store.getState()
        assertEquals(EnclaveAccentColor.AMBER, s.accentColor)
        assertEquals(EnclaveAccentColor.AMBER, unconfiguredPrefs.loadAccentColor())

        // Dispatch SetBackgroundImageData
        val wallpaperBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        store.dispatch(EnclaveIntent.SetBackgroundImageData(wallpaperBytes))
        s = store.getState()
        assertTrue(s.backgroundImageFilename != null)
        assertEquals("Wallpaper Updated", s.statusMessage)

        // Dispatch ClearBackgroundImage
        store.dispatch(EnclaveIntent.ClearBackgroundImage)
        s = store.getState()
        assertEquals(null, s.backgroundImageFilename)
        assertEquals("Wallpaper Cleared", s.statusMessage)
    }

    @Test
    fun testSyncAppIconToThemePreferencesAndIntent() = runBlocking {
        // 1. FileEnclavePreferencesStore persistence
        val tempPrefsFile = File.createTempFile("prefs_icon_sync", ".json")
        tempPrefsFile.deleteOnExit()
        val filePrefs = FileEnclavePreferencesStore(tempPrefsFile)

        // Default should be false (Classic B&W opt-in default)
        assertFalse(filePrefs.loadSyncAppIconToTheme())

        // Save true and verify reload
        filePrefs.saveSyncAppIconToTheme(true)
        assertTrue(filePrefs.loadSyncAppIconToTheme())

        val reloadedPrefs = FileEnclavePreferencesStore(tempPrefsFile)
        assertTrue(reloadedPrefs.loadSyncAppIconToTheme())

        // 2. EnclaveStore integration
        val prefs = InMemoryEnclavePreferencesStore()
        val store = EnclaveStore(
            preferencesStore = prefs,
            seedStore = InMemorySeedStore()
        )

        // Bootstrap: default syncAppIconToTheme is false
        store.dispatch(EnclaveIntent.Bootstrap)
        var s = store.getState()
        assertFalse(s.syncAppIconToTheme)

        // Dispatch SetSyncAppIconToTheme(true)
        store.dispatch(EnclaveIntent.SetSyncAppIconToTheme(true))
        s = store.getState()
        assertTrue(s.syncAppIconToTheme)
        assertTrue(prefs.loadSyncAppIconToTheme())

        // Dispatch SetSyncAppIconToTheme(false)
        store.dispatch(EnclaveIntent.SetSyncAppIconToTheme(false))
        s = store.getState()
        assertFalse(s.syncAppIconToTheme)
        assertFalse(prefs.loadSyncAppIconToTheme())
    }

    @Test
    fun testStepUpPanicLockAndFailClosedEnforcement() = runBlocking {
        val seedStore = InMemorySeedStore()
        val prefs = InMemoryEnclavePreferencesStore()
        val bridge = DeterministicMockDidRustBridge()
        val auth = MockBiometricAuthenticator()

        val store = EnclaveStore(
            seedStore = seedStore,
            preferencesStore = prefs,
            cryptoBridge = bridge,
            authenticator = auth
        )

        // 1. Initialize enclave and set PIN unlock mode
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        store.dispatch(
            EnclaveIntent.SetUnlockMode(
                newMode = EnclaveUnlockMode.BIOMETRIC_PLUS_PASSPHRASE,
                currentPassphrase = null,
                newPassphrase = "MasterPassword123"
            )
        )

        var s = store.getState()
        assertTrue(s.isUnlocked)
        assertFalse(s.isLocked)
        assertTrue(s.hasConfiguredPin)
        assertFalse(s.isStepUpLockActive)

        // 2. Trigger Panic Lock
        store.dispatch(EnclaveIntent.PanicLock)
        s = store.getState()
        assertFalse(s.isUnlocked)
        assertTrue(s.isLocked)
        assertTrue(s.isStepUpLockActive)
        assertEquals("Enclave Locked (Panic Lock Active)", s.statusMessage)

        // 3. Attempt biometric-only unlock -> must fail-closed due to active Step-Up lock
        store.dispatch(EnclaveIntent.UnlockEnclave)
        s = store.getState()
        assertFalse(s.isUnlocked)
        assertTrue(s.error is EnclaveError.CryptoBridgeFailed)
        assertTrue((s.error as EnclaveError.CryptoBridgeFailed).message.contains("Step-Up Protection Active"))

        // 4. Passphrase unlock clears Step-Up protection
        store.dispatch(EnclaveIntent.UnlockWithPassphrase("MasterPassword123"))
        s = store.getState()
        assertTrue(s.isUnlocked)
        assertFalse(s.isStepUpLockActive)
        assertFalse(prefs.isStepUpLockActive())

        // 5. Elevate Step-Up lock manually
        store.dispatch(EnclaveIntent.LockNow)
        store.dispatch(EnclaveIntent.ElevateStepUpLock)
        s = store.getState()
        assertTrue(s.isStepUpLockActive)
        assertTrue(prefs.isStepUpLockActive())
    }

    @Test
    fun testSymmetricalCompanionUnpairAndWipe() = runBlocking {
        val seedStore = InMemorySeedStore()
        val prefs = InMemoryEnclavePreferencesStore()
        val bridge = DeterministicMockDidRustBridge()
        val auth = MockBiometricAuthenticator()

        val store = EnclaveStore(
            seedStore = seedStore,
            preferencesStore = prefs,
            cryptoBridge = bridge,
            authenticator = auth
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        var s = store.getState()
        assertTrue(s.isUnlocked)
        assertTrue(seedStore.hasSeed())

        // Trigger Unpair & Wipe Companion
        store.dispatch(EnclaveIntent.UnpairAndWipeCompanion)
        s = store.getState()

        // Verify full state reset to uninitialized onboarding state
        assertEquals(me.iyou.mobile.core.domain.state.EnclaveStatus.Uninitialized, s.status)
        assertFalse(s.isUnlocked)
        assertTrue(s.availablePersonas.isEmpty())
        assertFalse(seedStore.hasSeed())
        assertFalse(s.isStepUpLockActive)
        assertEquals("Enclave Unpaired & Wiped", s.statusMessage)
    }

    @Test
    fun testDeviceUnpairEventDeviceSigWireParity() = runBlocking {
        val seedStore = InMemorySeedStore()
        val session = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val bridge = DeterministicMockDidRustBridge()
        val store = EnclaveStore(
            seedStore = seedStore,
            preferencesStore = InMemoryEnclavePreferencesStore(),
            cryptoBridge = bridge,
            authenticator = MockBiometricAuthenticator(),
            sessionManager = session
        )

        store.dispatch(EnclaveIntent.CreateNewEnclave)
        val seed = session.getUnlockedSeed()
        val deviceDid = bridge.derivePersona(seed, 1L).didKey
        val event = Json.parseToJsonElement(bridge.buildDeviceUnpairEvent(seed, deviceDid)).jsonObject

        assertEquals(24133L, event["kind"]!!.jsonPrimitive.long)

        val tags = event["tags"]!!.jsonArray.map { tag ->
            tag.jsonArray.map { it.jsonPrimitive.content }
        }
        assertTrue(listOf("t", "iyou-device-unpair") in tags)
        assertTrue(listOf("d", deviceDid) in tags)

        val deviceSig = tags.first { it.first() == "device_sig" }[1]
        val createdAt = event["created_at"]!!.jsonPrimitive.long
        val message = "iyou-device-unpair:$deviceDid:$createdAt"
        val expectedHash = sha256Hex(message)
        assertEquals(128, deviceSig.length)
        assertEquals(expectedHash + expectedHash, deviceSig)

        val content = Json.parseToJsonElement(event["content"]!!.jsonPrimitive.content).jsonObject
        assertEquals("unpair_device", content["action"]!!.jsonPrimitive.content)
        assertEquals(deviceDid, content["device_did"]!!.jsonPrimitive.content)
        // The signed message is exactly "iyou-device-unpair:<device_did>:<created_at>".
        assertEquals(message, content["device_sig_message"]!!.jsonPrimitive.content)
        assertEquals(expectedHash, content["device_sig_hash"]!!.jsonPrimitive.content)
    }

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
