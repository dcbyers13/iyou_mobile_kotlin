package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        val file = storageFile ?: return@withLock emptyList()
        if (!file.exists()) return@withLock emptyList()
        try {
            json.decodeFromString<List<Persona>>(file.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun saveCachedPersonas(personas: List<Persona>) = mutex.withLock {
        val file = storageFile ?: return@withLock
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(personas))
    }

    override suspend fun updatePersonaLabel(didKey: String, newLabel: String) = mutex.withLock {
        val file = storageFile ?: return@withLock
        if (!file.exists()) return@withLock
        val personas = try {
            json.decodeFromString<List<Persona>>(file.readText()).toMutableList()
        } catch (_: Exception) {
            return@withLock
        }
        val idx = personas.indexOfFirst { it.didKey == didKey }
        if (idx >= 0) {
            if (personas[idx].isRootAnchor) {
                throw EnclaveError.RootAnchorRestricted
            }
            personas[idx] = personas[idx].copy(label = newLabel.trim())
            file.writeText(json.encodeToString(personas))
        }
    }

    override suspend fun clearCachedPersonas() = mutex.withLock {
        storageFile?.let {
            if (it.exists()) it.delete()
        }
    }
}
