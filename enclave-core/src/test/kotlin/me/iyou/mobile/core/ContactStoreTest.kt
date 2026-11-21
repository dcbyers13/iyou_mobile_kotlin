package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.storage.FileContactStore
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContactStoreTest {

    @Test
    fun testContactStoreCrudAndPersistence() = runBlocking {
        val tempFile = File.createTempFile("test_contacts", ".json")
        tempFile.deleteOnExit()
        val store = FileContactStore(tempFile)

        val contact1 = PeerContact(
            peerId = "did:key:z6MkuPeerOne",
            displayName = "Alice",
            trustLevel = PeerTrustLevel.LEVEL0,
            isMutual = true
        )
        val contact2 = PeerContact(
            peerId = "did:key:z6MkuPeerTwo",
            displayName = "Bob",
            trustLevel = PeerTrustLevel.LEVEL1,
            isMutual = false
        )

        store.addContact(contact1)
        store.addContact(contact2)

        val list = store.listContacts()
        assertEquals(2, list.size)

        val mutual = store.mutualContacts()
        assertEquals(1, mutual.size)
        assertEquals("Alice", mutual.first().displayName)

        val retrieved = store.contact("did:key:z6MkuPeerOne")
        assertNotNull(retrieved)
        assertEquals("Alice", retrieved.displayName)

        // Remove contact
        store.removeContact("did:key:z6MkuPeerOne")
        assertNull(store.contact("did:key:z6MkuPeerOne"))
        assertEquals(1, store.listContacts().size)

        // Test export & import JSON
        val exportedJson = store.exportContactsJson()
        assertTrue(exportedJson.contains("did:key:z6MkuPeerTwo"))

        val newTempFile = File.createTempFile("test_import_contacts", ".json")
        newTempFile.deleteOnExit()
        val newStore = FileContactStore(newTempFile)
        val addedCount = newStore.importContactsJson(exportedJson)
        assertEquals(1, addedCount)
        assertEquals(1, newStore.listContacts().size)
    }

    @Test
    fun testContactRevocation() = runBlocking {
        val tempFile = File.createTempFile("test_contacts_revoke", ".json")
        tempFile.deleteOnExit()
        val store = FileContactStore(tempFile)

        val contact = PeerContact(
            peerId = "did:key:z6MkuRevokeTarget",
            displayName = "Charlie",
            trustLevel = PeerTrustLevel.LEVEL1
        )
        store.addContact(contact)

        val before = store.contact("did:key:z6MkuRevokeTarget")
        assertNotNull(before)
        assertFalse(before.isRevoked)
        assertNull(before.revokedAt)

        store.revokeContact("did:key:z6MkuRevokeTarget")

        val after = store.contact("did:key:z6MkuRevokeTarget")
        assertNotNull(after)
        assertTrue(after.isRevoked)
        assertNotNull(after.revokedAt)
    }
}
