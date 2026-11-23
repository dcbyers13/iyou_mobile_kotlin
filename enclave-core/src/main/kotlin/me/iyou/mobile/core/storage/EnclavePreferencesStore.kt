package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

interface EnclavePreferencesStore {
    suspend fun isSimpleMode(): Boolean
    suspend fun saveSimpleMode(enabled: Boolean)
    suspend fun getRelayEndpoints(): List<String>
    suspend fun saveRelayEndpoints(endpoints: List<String>)
    suspend fun hasCompletedGraceWindowSetup(): Boolean = false
    suspend fun saveCompletedGraceWindowSetup(completed: Boolean) {}
}

@Serializable
data class EnclavePreferencesModel(
    @SerialName("simple_mode")
    val simpleMode: Boolean = false,
    @SerialName("relay_endpoints")
    val relayEndpoints: List<String> = listOf("wss://relay.iyou.me"),
    @SerialName("has_completed_grace_window_setup")
    val hasCompletedGraceWindowSetup: Boolean = false
)

class InMemoryEnclavePreferencesStore(
    private var simpleMode: Boolean = false,
    private val endpoints: MutableList<String> = mutableListOf("wss://relay.iyou.me"),
    private var graceWindowSetupCompleted: Boolean = false
) : EnclavePreferencesStore {
    private val mutex = Mutex()

    override suspend fun isSimpleMode(): Boolean = mutex.withLock { simpleMode }

    override suspend fun saveSimpleMode(enabled: Boolean) = mutex.withLock {
        simpleMode = enabled
    }

    override suspend fun getRelayEndpoints(): List<String> = mutex.withLock {
        endpoints.toList()
    }

    override suspend fun saveRelayEndpoints(newEndpoints: List<String>) = mutex.withLock {
        endpoints.clear()
        endpoints.addAll(newEndpoints)
    }

    override suspend fun hasCompletedGraceWindowSetup(): Boolean = mutex.withLock {
        graceWindowSetupCompleted
    }

    override suspend fun saveCompletedGraceWindowSetup(completed: Boolean) = mutex.withLock {
        graceWindowSetupCompleted = completed
    }
}

class FileEnclavePreferencesStore(
    private val storageFile: File? = null
) : EnclavePreferencesStore {
    private val mutex = Mutex()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun isSimpleMode(): Boolean = mutex.withLock {
        loadModel().simpleMode
    }

    override suspend fun saveSimpleMode(enabled: Boolean) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(simpleMode = enabled))
    }

    override suspend fun getRelayEndpoints(): List<String> = mutex.withLock {
        loadModel().relayEndpoints
    }

    override suspend fun saveRelayEndpoints(endpoints: List<String>) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(relayEndpoints = endpoints))
    }

    override suspend fun hasCompletedGraceWindowSetup(): Boolean = mutex.withLock {
        loadModel().hasCompletedGraceWindowSetup
    }

    override suspend fun saveCompletedGraceWindowSetup(completed: Boolean) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(hasCompletedGraceWindowSetup = completed))
    }

    private fun loadModel(): EnclavePreferencesModel {
        val file = storageFile ?: return EnclavePreferencesModel()
        if (!file.exists()) return EnclavePreferencesModel()
        return try {
            json.decodeFromString<EnclavePreferencesModel>(file.readText())
        } catch (_: Exception) {
            EnclavePreferencesModel()
        }
    }

    private fun saveModel(model: EnclavePreferencesModel) {
        val file = storageFile ?: return
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(model))
    }
}
