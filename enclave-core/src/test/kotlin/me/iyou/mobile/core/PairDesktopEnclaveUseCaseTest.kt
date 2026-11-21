package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.usecases.DefaultPairDesktopEnclaveUseCase
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PairDesktopEnclaveUseCaseTest {

    @Test
    fun testPairDesktopSuccess() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val useCase = DefaultPairDesktopEnclaveUseCase(seedStore, cryptoBridge)

        val uri = "iyouhome://pair?frame_id=abc-123&x25519=deadbeef&nonce=010203"
        val pin = "123456"

        val persona = useCase.execute(uri, pin)
        assertEquals(1, persona.level)
        assertEquals(1L, persona.index)
        assertTrue(persona.isPublicPersona)
        assertTrue(seedStore.hasStoredSeed())
    }

    @Test
    fun testEmptyPayloadOrPinRejection() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val useCase = DefaultPairDesktopEnclaveUseCase(seedStore, cryptoBridge)

        assertFailsWith<EnclaveError.MissingPairingPayload> {
            useCase.execute("", "123456")
        }

        assertFailsWith<EnclaveError.InvalidPairingPin> {
            useCase.execute("iyouhome://pair", "")
        }
    }

    @Test
    fun testDecryptionFailure() = runBlocking {
        val seedStore = InMemorySeedStore()
        val cryptoBridge = DeterministicMockDidRustBridge()
        val useCase = DefaultPairDesktopEnclaveUseCase(seedStore, cryptoBridge)

        assertFailsWith<EnclaveError.PairingDecryptionFailed> {
            useCase.execute("iyouhome://pair", "000000")
        }
    }
}
