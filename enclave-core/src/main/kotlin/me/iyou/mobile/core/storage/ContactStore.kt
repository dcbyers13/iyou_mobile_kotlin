package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.ContactFileEnvelope
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PeerContact
import java.io.File

interface ContactStore {
    suspend fun listContacts(): List<PeerContact>
    suspend fun addContact(contact: PeerContact)
    suspend fun removeContact(peerId: String)
    suspend fun revokeContact(peerId: String)
    suspend fun clearAll()
    suspend fun mutualContacts(): List<PeerContact>
    suspend fun contact(peerId: String): PeerContact?
    suspend fun importContactsJson(jsonString: String): Int
    suspend fun exportContactsJson(): String
}

class FileContactStore(
    private val storageFile: File? = null
) : ContactStore {
    private val mutex = Mutex()
    private val contacts = mutableListOf<PeerContact>()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        storageFile?.let { file ->
            if (file.exists()) {
                try {
                    val envelope = json.decodeFromString<ContactFileEnvelope>(file.readText())
                    contacts.addAll(envelope.contacts)
                } catch (_: Exception) {}
            }
        }
    }

    override suspend fun listContacts(): List<PeerContact> = mutex.withLock {
        contacts.toList()
    }

    override suspend fun mutualContacts(): List<PeerContact> = mutex.withLock {
        contacts.filter { it.isMutual }
    }

    override suspend fun contact(peerId: String): PeerContact? = mutex.withLock {
        val norm = peerId.trim()
        contacts.firstOrNull { it.peerId == norm }
    }

    override suspend fun addContact(contact: PeerContact) = mutex.withLock {
        val norm = contact.peerId.trim()
        if (norm.isEmpty()) {
            throw EnclaveError.InvalidChallengeUri("Peer ID must not be empty")
        }
        val idx = contacts.indexOfFirst { it.peerId == norm }
        if (idx >= 0) {
            contacts[idx] = contact
        } else {
            contacts.add(contact)
        }
        persist()
    }

    override suspend fun removeContact(peerId: String) = mutex.withLock {
        val norm = peerId.trim()
        contacts.removeAll { it.peerId == norm }
        persist()
    }

    override suspend fun revokeContact(peerId: String) = mutex.withLock {
        val norm = peerId.trim()
        val idx = contacts.indexOfFirst { it.peerId == norm }
        if (idx >= 0) {
            val existing = contacts[idx]
            val now = System.currentTimeMillis() / 1000
            contacts[idx] = existing.copy(revokedAt = now, updatedAt = now)
            persist()
        }
    }

    override suspend fun clearAll() = mutex.withLock {
        contacts.clear()
        persist()
    }

    override suspend fun importContactsJson(jsonString: String): Int = mutex.withLock {
        val envelope = json.decodeFromString<ContactFileEnvelope>(jsonString)
        var addedCount = 0
        for (incoming in envelope.contacts) {
            val norm = incoming.peerId.trim()
            if (norm.isEmpty()) continue
            val idx = contacts.indexOfFirst { it.peerId == norm }
            if (idx >= 0) {
                contacts[idx] = incoming
            } else {
                contacts.add(incoming)
                addedCount++
            }
        }
        persist()
        addedCount
    }

    override suspend fun exportContactsJson(): String = mutex.withLock {
        val envelope = ContactFileEnvelope(contacts = contacts.toList())
        json.encodeToString(envelope)
    }

    private fun persist() {
        storageFile?.let { file ->
            file.parentFile?.mkdirs()
            val envelope = ContactFileEnvelope(contacts = contacts.toList())
            val text = json.encodeToString(envelope)
            file.writeText(text)
        }
    }
}
