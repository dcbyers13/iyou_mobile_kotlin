package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona
import java.io.File

/**
 * Result of merging an incoming desktop manifest into the local persona cache.
 *
 * @property personas Full post-merge persona list persisted in the cache (Level 0 excluded).
 * @property unsyncedLocalPersonas Local `Level 2+` (`index >= 2`) personas whose `profileId`
 *   is absent from the incoming desktop manifest and not listed in `removedProfileIds`.
 */
data class ManifestUpsertResult(
    val personas: List<Persona>,
    val unsyncedLocalPersonas: List<Persona> = emptyList()
)

interface PersonaCacheStore {
    suspend fun loadCachedPersonas(): List<Persona>
    suspend fun saveCachedPersonas(personas: List<Persona>)
    suspend fun updatePersonaLabel(didKey: String, newLabel: String)
    suspend fun updatePersonaProfile(didKey: String, newLabel: String, handle: String?, nip05: String?)
    suspend fun setPersonaActive(didKey: String, active: Boolean)
    suspend fun upsertManifestPersonas(
        incoming: List<Persona>,
        replaceAll: Boolean = false,
        removedProfileIds: List<String> = emptyList()
    ): ManifestUpsertResult
    suspend fun removePersonas(profileIds: List<String>): List<Persona>
    suspend fun clearCachedPersonas()
}

@Serializable
data class PersonaCacheEnvelope(
    @SerialName("cached_personas")
    val cachedPersonas: List<CachedPersonaItem>
)

@Serializable
data class CachedPersonaItem(
    @SerialName("profile_id")
    val profileId: String = "",
    @SerialName("name")
    val name: String = "",
    @SerialName("level")
    val level: Int = 1,
    @SerialName("derivation_index")
    val derivationIndex: Long = 1L,
    @SerialName("did_key")
    val didKey: String = "",
    @SerialName("nostr_pubkey_hex")
    val nostrPubkeyHex: String? = null,
    val handle: String? = null,
    val nip05: String? = null,
    @SerialName("is_dependent_leaf")
    val isDependentLeaf: Boolean = false,
    @SerialName("active")
    val active: Boolean = true,
    @SerialName("is_system_reserved")
    val isSystemReserved: Boolean = false
)

class FilePersonaCacheStore(
    private val storageFile: File? = null
) : PersonaCacheStore {
    private val mutex = Mutex()
    private val inMemoryCache = mutableListOf<Persona>()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun loadCachedPersonas(): List<Persona> = mutex.withLock {
        loadCachedPersonasInternal()
    }

    override suspend fun saveCachedPersonas(personas: List<Persona>) = mutex.withLock {
        saveCachedPersonasInternal(personas)
    }

    override suspend fun updatePersonaLabel(didKey: String, newLabel: String) = mutex.withLock {
        val current = loadCachedPersonasInternal()
        val idx = current.indexOfFirst { it.didKey == didKey }
        if (idx >= 0) {
            if (current[idx].isRootAnchor) {
                throw EnclaveError.RootAnchorRestricted
            }
            val cleanLabel = newLabel.trim()
            val updated = current.toMutableList()
            updated[idx] = updated[idx].copy(label = if (cleanLabel.isEmpty()) updated[idx].label else cleanLabel)
            saveCachedPersonasInternal(updated)
        }
    }

    override suspend fun updatePersonaProfile(
        didKey: String,
        newLabel: String,
        handle: String?,
        nip05: String?
    ) = mutex.withLock {
        val current = loadCachedPersonasInternal()
        val idx = current.indexOfFirst { it.didKey == didKey }
        if (idx >= 0) {
            if (current[idx].isRootAnchor) {
                throw EnclaveError.RootAnchorRestricted
            }
            val existing = current[idx]
            val cleanLabel = newLabel.trim()
            val updated = current.toMutableList()
            updated[idx] = existing.copy(
                label = if (cleanLabel.isEmpty()) existing.label else cleanLabel,
                handle = handle,
                nip05 = nip05
            )
            saveCachedPersonasInternal(updated)
        }
    }

    override suspend fun setPersonaActive(didKey: String, active: Boolean) = mutex.withLock {
        val current = loadCachedPersonasInternal()
        val idx = current.indexOfFirst { it.didKey == didKey }
        if (idx >= 0) {
            val existing = current[idx]
            if (existing.isRootAnchor || existing.index == 0L || existing.level == 0) {
                throw EnclaveError.RootAnchorRestricted
            }
            if (existing.isPublicPersona || existing.index == 1L || existing.level == 1) {
                throw EnclaveError.CryptoBridgeFailed("Primary Identity (Level 1) cannot be archived.")
            }
            val updated = current.toMutableList()
            updated[idx] = existing.copy(active = active)
            saveCachedPersonasInternal(updated)
        }
    }

    override suspend fun upsertManifestPersonas(
        incoming: List<Persona>,
        replaceAll: Boolean,
        removedProfileIds: List<String>
    ): ManifestUpsertResult = mutex.withLock {
        val filteredIncoming = incoming.filter { !it.isRootAnchor && it.index > 0L && it.level > 0 }
        val removedSet = removedProfileIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val merged = if (replaceAll) {
            mutableListOf()
        } else {
            loadCachedPersonasInternal()
                .filter { !it.isRootAnchor && it.index > 0L && it.level > 0 }
                .toMutableList()
        }

        for (item in filteredIncoming) {
            // Strictly profileId-safe reconciliation: match by stable profileId first,
            // plus index == 1 for Primary Identity. Never overwrite an existing local
            // Level 2+ persona with a different profileId just because it shares
            // derivationIndex or didKey with an incoming desktop persona.
            var targetIdx = merged.indexOfFirst { it.profileId == item.profileId }
            if (targetIdx < 0 && item.index == 1L) {
                targetIdx = merged.indexOfFirst { it.index == 1L }
            }
            if (targetIdx >= 0) {
                val existing = merged[targetIdx]
                merged[targetIdx] = Persona(
                    level = item.level,
                    index = item.index,
                    didKey = item.didKey,
                    label = item.label.ifEmpty { existing.label },
                    handle = item.handle,
                    nip05 = item.nip05,
                    isDependentLeaf = item.isDependentLeaf,
                    nostrPubkeyHex = item.nostrPubkeyHex ?: existing.nostrPubkeyHex,
                    active = item.active,
                    isSystemReserved = item.isSystemReserved || existing.isSystemReserved,
                    profileId = item.profileId
                )
            } else {
                merged.add(item)
            }
        }

        if (removedSet.isNotEmpty()) {
            merged.removeAll { it.index > 1L && it.level > 0 && it.profileId in removedSet }
        }

        val incomingProfileIds = filteredIncoming.map { it.profileId }.toSet()
        val unsyncedLocal = if (!replaceAll && filteredIncoming.isNotEmpty()) {
            merged.filter {
                !it.isRootAnchor &&
                    it.level > 0 &&
                    it.index >= 2L &&
                    it.profileId !in incomingProfileIds &&
                    it.profileId !in removedSet
            }
        } else {
            emptyList()
        }

        merged.sortWith(
            compareBy<Persona> { it.index }
                .thenBy { if (it.profileId in incomingProfileIds) 0 else 1 }
                .thenBy { it.profileId }
        )
        saveCachedPersonasInternal(merged)
        ManifestUpsertResult(
            personas = merged.toList(),
            unsyncedLocalPersonas = unsyncedLocal
        )
    }

    /**
     * Drops Level 2+ personas whose stable `profileId` is listed in a manifest
     * sync `removed_profile_ids` payload. Level 0 and index 1 are never removed.
     */
    override suspend fun removePersonas(profileIds: List<String>): List<Persona> = mutex.withLock {
        val targets = profileIds.toSet()
        val current = loadCachedPersonasInternal()
        if (targets.isEmpty()) return@withLock current
        val kept = current.filter { !(it.index > 1L && it.level > 0 && targets.contains(it.profileId)) }
        saveCachedPersonasInternal(kept)
        kept
    }

    override suspend fun clearCachedPersonas(): Unit = mutex.withLock {
        inMemoryCache.clear()
        storageFile?.let {
            if (it.exists()) it.delete()
        }
    }

    private fun loadCachedPersonasInternal(): List<Persona> {
        val file = storageFile ?: return inMemoryCache.toList()
        if (!file.exists()) return emptyList()
        val text = file.readText().trim()
        if (text.isEmpty()) return emptyList()
        return try {
            if (text.startsWith("{")) {
                val envelope = json.decodeFromString<PersonaCacheEnvelope>(text)
                envelope.cachedPersonas.map { item ->
                    Persona(
                        level = item.level,
                        index = item.derivationIndex,
                        didKey = item.didKey,
                        label = item.name,
                        handle = item.handle,
                        nip05 = item.nip05,
                        isDependentLeaf = item.isDependentLeaf,
                        nostrPubkeyHex = item.nostrPubkeyHex,
                        active = item.active,
                        isSystemReserved = item.isSystemReserved,
                        profileId = item.profileId.trim().takeIf { it.isNotEmpty() }
                            ?: Persona.defaultProfileId(item.derivationIndex)
                    )
                }
            } else {
                json.decodeFromString<List<Persona>>(text)
            }
        } catch (_: Exception) {
            try {
                json.decodeFromString<List<Persona>>(text)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    private fun saveCachedPersonasInternal(personas: List<Persona>) {
        val file = storageFile
        if (file == null) {
            inMemoryCache.clear()
            inMemoryCache.addAll(personas)
            return
        }
        file.parentFile?.mkdirs()
        val envelope = PersonaCacheEnvelope(
            cachedPersonas = personas.map { p ->
                CachedPersonaItem(
                    profileId = p.profileId,
                    name = p.label,
                    handle = p.handle,
                    nip05 = p.nip05,
                    level = p.level,
                    derivationIndex = p.index,
                    didKey = p.didKey,
                    nostrPubkeyHex = p.nostrPubkeyHex,
                    isDependentLeaf = p.isDependentLeaf,
                    active = p.active,
                    isSystemReserved = p.isSystemReserved
                )
            }
        )
        file.writeText(json.encodeToString(envelope))
    }
}
