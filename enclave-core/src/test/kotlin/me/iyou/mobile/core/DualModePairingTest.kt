package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DualModePairingTest {

    @Test
    fun testNostrRelayEventHelpers() {
        val bridge = DeterministicMockDidRustBridge()
        val frameId = "test-frame-789"
        val eventJson = bridge.buildPairingRelayEvent(
            frameId = frameId,
            mobileX25519PubHex = "deadbeef01020304deadbeef01020304deadbeef01020304deadbeef01020304",
            deviceDid = "did:key:z6MkMobile",
            deviceName = "Pixel 9 Pro",
            verificationCode = "A6JD3R"
        )

        assertTrue(eventJson.contains("\"kind\":24133"))
        assertTrue(eventJson.contains("test-frame-789"))
        assertTrue(eventJson.contains("\"sig\""))
        assertTrue(eventJson.contains("\"pubkey\""))

        val mockReplyJson = """
            {
                "id": "reply_id",
                "pubkey": "desktop_pubkey",
                "created_at": 1700000000,
                "kind": 24133,
                "tags": [["d", "test-frame-789"]],
                "content": "{\"frame_id\":\"test-frame-789\",\"device_did\":\"did:key:z6MkMobile\",\"iv_b64\":\"dGVzdF9pdl8xMg==\",\"ciphertext_b64\":\"dGVzdF9jdF8zMg==\"}",
                "sig": "mock_sig"
            }
        """.trimIndent()

        val envelope = bridge.extractSealedEnvelopeFromRelayEvent(mockReplyJson)
        assertEquals("dGVzdF9pdl8xMg==", envelope.ivB64)
        assertEquals("dGVzdF9jdF8zMg==", envelope.ciphertextB64)
    }

    @Test
    fun testSyncOutboxLifecycle() = runBlocking {
        val tempFile = File.createTempFile("test_sync_outbox", ".json")
        tempFile.deleteOnExit()
        val store = FileHomeSyncOutboxStore(tempFile)

        assertEquals(0, store.listPendingItems().size)

        val item1 = PendingSyncItem(id = "item-1", kind = SyncItemKind.CONTACT_UPSERT, payloadJson = "{\"test\":1}")
        val item2 = PendingSyncItem(id = "item-2", kind = SyncItemKind.PERSONA_UPDATE, payloadJson = "{\"label\":\"Work\"}")

        store.enqueueItem(item1)
        store.enqueueItem(item2)

        val items = store.listPendingItems()
        assertEquals(2, items.size)

        store.markItemDelivered("item-1")
        val remaining = store.listPendingItems()
        assertEquals(1, remaining.size)
        assertEquals("item-2", remaining.first().id)

        store.clearOutbox()
        assertEquals(0, store.listPendingItems().size)
    }
}
