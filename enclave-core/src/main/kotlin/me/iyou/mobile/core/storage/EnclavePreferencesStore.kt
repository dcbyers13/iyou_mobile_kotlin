package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

interface EnclavePreferencesStore {
    suspend fun isSimpleMode(): Boolean
    suspend fun saveSimpleMode(enabled: Boolean)
    suspend fun getRelayEndpoints(): List<String>
    suspend fun saveRelayEndpoints(endpoints: List<String>)
}

class InMemoryEnclavePreferencesStore(
    private var simpleMode: Boolean = false,
    private val endpoints: MutableList<String> = mutableListOf("wss://relay.iyou.me")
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
}
