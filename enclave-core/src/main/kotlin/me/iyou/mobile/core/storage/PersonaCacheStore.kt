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

interface PersonaCacheStore {
    suspend fun loadCachedPersonas(): List<Persona>
    suspend fun saveCachedPersonas(personas: List<Persona>)
    suspend fun updatePersonaLabel(didKey: String, newLabel: String)
    suspend fun updatePersonaProfile(didKey: String, newLabel: String, handle: String?, nip05: String?)
    suspend fun upsertManifestPersonas(incoming: List<Persona>, replaceAll: Boolean = false): List<Persona>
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

    override suspend fun upsertManifestPersonas(
        incoming: List<Persona>,
        replaceAll: Boolean
    ): List<Persona> = mutex.withLock {
        val filteredIncoming = incoming.filter { !it.isRootAnchor && it.index > 0L }
        val merged = if (replaceAll) {
            mutableListOf()
        } else {
            loadCachedPersonasInternal().filter { !it.isRootAnchor && it.index > 0L }.toMutableList()
        }

        for (item in filteredIncoming) {
            // Match by stable profileId first: a re-indexed burner keeps its
            // profileId but moves derivation index (and therefore didKey), so
            // the old tentative slot must be dropped, not duplicated.
            var targetIdx = merged.indexOfFirst { it.profileId == item.profileId }
            if (targetIdx >= 0 && merged[targetIdx].index != item.index) {
                merged.removeAt(targetIdx)
                targetIdx = -1
            }
            if (targetIdx < 0) {
                targetIdx = merged.indexOfFirst { it.didKey == item.didKey || it.index == item.index }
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

        merged.sortBy { it.index }
        saveCachedPersonasInternal(merged)
        merged.toList()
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
