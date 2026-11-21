package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EnclaveSessionManagerTest {

    @Test
    fun testImmediateGraceWindowExpiry() = runBlocking {
        val manager = EnclaveSessionManager(GraceWindowDuration.IMMEDIATE)
        val seedStore = InMemorySeedStore()
        val dummyBytes = ByteArray(32) { 0x42.toByte() }
        val buffer = SecureSeedBuffer(dummyBytes)
        manager.storeSeed(buffer, seedStore)

        // Valid immediately
        val now = System.currentTimeMillis()
        assertTrue(manager.isUnlocked(now))

        // Expired after 2 seconds
        val twoSecondsLater = now + 2000L
        assertFalse(manager.isUnlocked(twoSecondsLater))
        assertFailsWith<EnclaveError.SessionLocked> {
            manager.getUnlockedSeed(twoSecondsLater)
        }
    }

    @Test
    fun testFiveMinuteGraceWindow() = runBlocking {
        val manager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val seedStore = InMemorySeedStore()
        val dummyBytes = ByteArray(32) { 0x55.toByte() }
        val buffer = SecureSeedBuffer(dummyBytes)
        manager.storeSeed(buffer, seedStore)

        val now = System.currentTimeMillis()
        // Within 4 minutes
        assertTrue(manager.isUnlocked(now + 240_000L))
        val seed = manager.getUnlockedSeed(now + 240_000L)
        assertTrue(seed.isValid)

        // Expired after 301 seconds
        val expiredTime = now + 301_000L
        assertFalse(manager.isUnlocked(expiredTime))
        assertFailsWith<EnclaveError.SessionLocked> {
            manager.getUnlockedSeed(expiredTime)
        }
    }

    @Test
    fun testBackgroundPurgeZeroization() = runBlocking {
        val manager = EnclaveSessionManager(GraceWindowDuration.FIFTEEN_MINUTES)
        val seedStore = InMemorySeedStore()
        val dummyBytes = ByteArray(32) { 0x77.toByte() }
        val buffer = SecureSeedBuffer(dummyBytes)
        manager.storeSeed(buffer, seedStore)

        assertTrue(manager.isUnlocked())

        // App goes to background
        manager.purgeOnBackground()

        assertFalse(manager.isUnlocked())
        assertFailsWith<EnclaveError.SessionLocked> {
            manager.getUnlockedSeed()
        }
    }

    @Test
    fun testUnlockWithBiometricAuthenticator() = runBlocking {
        val manager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
        val seedStore = InMemorySeedStore()
        val dummyBytes = ByteArray(32) { 0x11.toByte() }
        seedStore.saveSeed(SecureSeedBuffer(dummyBytes))

        val auth = MockBiometricAuthenticator(shouldSucceed = true)
        manager.unlock(seedStore, auth)
        assertTrue(manager.isUnlocked())

        // Rejection test
        manager.lockImmediately()
        auth.shouldSucceed = false
        assertFailsWith<EnclaveError.BiometricFailed> {
            manager.unlock(seedStore, auth)
        }
        assertFalse(manager.isUnlocked())
    }
}
