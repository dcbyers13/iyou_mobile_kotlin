package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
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

    /**
     * Ingests a signed Nostr `kind: 9113` attestation revocation event and
     * transitions the matching peer to `isRevoked == true`. Returns the
     * revoked contact, or `null` when no stored peer matches. Default keeps
     * lightweight test doubles source-compatible; [FileContactStore]
     * implements the full canonical validation.
     */
    suspend fun ingestRevocationEvent(eventJson: String): PeerContact? = null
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

    /**
     * Ingests a signed Nostr `kind: 9113` attestation revocation event.
     *
     * Validates canonical NIP-01 structure (`kind == 9113`, 64-hex `id`,
     * 64-hex `pubkey`, 128-hex BIP-340 `sig`, positive `created_at`) and
     * transitions the matching peer to `isRevoked == true`
     * (`revokedAt = created_at`), persisting immediately. Fail-closed:
     * malformed or wrong-kind events throw and never mutate contacts.
     */
    override suspend fun ingestRevocationEvent(eventJson: String): PeerContact? = mutex.withLock {
        val obj = try {
            Json.parseToJsonElement(eventJson.trim()) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: throw EnclaveError.InvalidChallengeUri("Malformed Nostr revocation event JSON")

        fun intField(key: String): Long? {
            val prim = obj[key] as? JsonPrimitive ?: return null
            if (prim.isString) return null
            return prim.longOrNull
        }

        if (intField("kind") != 9113L) {
            throw EnclaveError.InvalidChallengeUri("Expected Nostr kind 9113 attestation revocation event")
        }
        val eventId = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val pubkey = (obj["pubkey"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val sig = (obj["sig"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val createdAt = intField("created_at")
        if (eventId == null || !isHexOfLength(eventId, 64) ||
            pubkey == null || !isHexOfLength(pubkey, 64) ||
            sig == null || !isHexOfLength(sig, 128) ||
            createdAt == null || createdAt <= 0L
        ) {
            throw EnclaveError.InvalidChallengeUri("Unsigned or malformed Nostr kind 9113 revocation event")
        }

        val authorPubkey = pubkey!!.lowercase()
        val referencedDids = mutableSetOf<String>()
        val referencedPubkeys = mutableSetOf<String>()
        val referencedReceipts = mutableSetOf<String>()

        val tags = obj["tags"] as? JsonArray
        if (tags != null) {
            for (rowEl in tags) {
                val row = rowEl as? JsonArray ?: continue
                val strings = row.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                if (strings.size < 2) continue
                val value = strings[1].trim()
                if (value.isEmpty()) continue
                when (strings[0]) {
                    "d", "did" -> referencedDids.add(value)
                    "p" -> if (value.startsWith("did:")) {
                        referencedDids.add(value)
                    } else {
                        referencedPubkeys.add(value.lowercase())
                    }
                    "e", "receipt" -> referencedReceipts.add(value)
                }
            }
        }

        val contentStr = (obj["content"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (!contentStr.isNullOrEmpty()) {
            val contentObj = try {
                Json.parseToJsonElement(contentStr) as? JsonObject
            } catch (_: Exception) {
                null
            }
            if (contentObj != null) {
                fun contentField(key: String): String? =
                    (contentObj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                for (field in listOf("peer_id", "revoked_did", "target_did", "issuer_did")) {
                    contentField(field)?.let { referencedDids.add(it) }
                }
                for (field in listOf("receipt_id", "attestation_id", "card_id")) {
                    contentField(field)?.let { referencedReceipts.add(it) }
                }
                val contentPub = contentField("nostr_pubkey_hex")
                if (contentPub != null && isHexOfLength(contentPub, 64)) {
                    referencedPubkeys.add(contentPub.lowercase())
                }
            }
        }

        val matchIndex = contacts.indexOfFirst { contact ->
            val contactPub = contact.nostrPubkeyHex?.lowercase()?.takeIf { it.isNotEmpty() }
            if (contactPub != null && (contactPub == authorPubkey || referencedPubkeys.contains(contactPub))) {
                return@indexOfFirst true
            }
            if (referencedDids.contains(contact.peerId)) {
                return@indexOfFirst true
            }
            val receipt = contact.attestationReceipt
            if (!receipt.isNullOrEmpty() && referencedReceipts.any { receipt.contains(it) }) {
                return@indexOfFirst true
            }
            false
        }
        if (matchIndex < 0) return@withLock null

        val updated = contacts[matchIndex].copy(
            revokedAt = createdAt,
            updatedAt = System.currentTimeMillis() / 1000
        )
        contacts[matchIndex] = updated
        persist()
        updated
    }

    private fun isHexOfLength(value: String, length: Int): Boolean {
        val lower = value.lowercase()
        return lower.length == length && lower.all { it in '0'..'9' || it in 'a'..'f' }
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
