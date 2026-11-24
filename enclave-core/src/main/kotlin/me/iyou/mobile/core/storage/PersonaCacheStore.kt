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
    val profileId: String = "persona",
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
    val active: Boolean = true
)

class FilePersonaCacheStore(
    private val storageFile: File? = null
) : PersonaCacheStore {
    private val mutex = Mutex()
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
            val updated = current.toMutableList()
            updated[idx] = updated[idx].copy(label = newLabel.trim())
            saveCachedPersonasInternal(updated)
        }
    }

    override suspend fun clearCachedPersonas(): Unit = mutex.withLock {
        storageFile?.let {
            if (it.exists()) it.delete()
        }
    }

    private fun loadCachedPersonasInternal(): List<Persona> {
        val file = storageFile ?: return emptyList()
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
                        active = item.active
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
        val file = storageFile ?: return
        file.parentFile?.mkdirs()
        val envelope = PersonaCacheEnvelope(
            cachedPersonas = personas.map { p ->
                CachedPersonaItem(
                    profileId = if (p.isPublicPersona) "default-persona" else "persona-${p.index}",
                    name = p.label,
                    handle = p.handle,
                    nip05 = p.nip05,
                    level = p.level,
                    derivationIndex = p.index,
                    didKey = p.didKey,
                    nostrPubkeyHex = p.nostrPubkeyHex,
                    isDependentLeaf = p.isDependentLeaf,
                    active = p.active
                )
            }
        )
        file.writeText(json.encodeToString(envelope))
    }
}
