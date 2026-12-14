package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.Persona
import java.io.File

interface HomeSyncOutboxStore {
    suspend fun listPendingItems(): List<PendingSyncItem>
    suspend fun enqueueItem(item: PendingSyncItem)
    suspend fun enqueuePersonaUpdate(persona: Persona) {
        if (persona.isRootAnchor || persona.index <= 0L) {
            throw EnclaveError.RootAnchorRestricted
        }
        val item = PendingSyncItem.personaUpdate(
            derivationIndex = persona.index,
            level = persona.level,
            did = persona.didKey,
            label = persona.label,
            handle = persona.handle,
            nip05 = persona.nip05,
            profileId = persona.profileId,
            active = persona.active
        )
        enqueueItem(item)
    }
    suspend fun markItemDelivered(id: String)
    suspend fun clearOutbox()
}

class FileHomeSyncOutboxStore(
    private val storageFile: File? = null
) : HomeSyncOutboxStore {
    private val mutex = Mutex()
    private val items = mutableListOf<PendingSyncItem>()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        storageFile?.let { file ->
            if (file.exists()) {
                try {
                    val loaded = json.decodeFromString<List<PendingSyncItem>>(file.readText())
                    items.addAll(loaded)
                } catch (_: Exception) {}
            }
        }
    }

    override suspend fun listPendingItems(): List<PendingSyncItem> = mutex.withLock {
        items.toList()
    }

    override suspend fun enqueueItem(item: PendingSyncItem) = mutex.withLock {
        items.add(item)
        persist()
    }

    override suspend fun markItemDelivered(id: String) = mutex.withLock {
        items.removeAll { it.id == id }
        persist()
    }

    override suspend fun clearOutbox() = mutex.withLock {
        items.clear()
        persist()
    }

    private fun persist() {
        storageFile?.let { file ->
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(items.toList()))
        }
    }
}
