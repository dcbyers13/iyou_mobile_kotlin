package me.iyou.mobile.core.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.StoredCredential
import java.io.File

/**
 * Protocol for local portable Verifiable Credential storage.
 */
interface CredentialStore {
    suspend fun listCredentials(includeExpired: Boolean = false): List<StoredCredential>
    suspend fun addCredential(credential: StoredCredential, rootAnchorDid: String? = null)
    suspend fun removeCredential(id: String)
    suspend fun clearAll()
    suspend fun importCredentialsJson(jsonString: String, rootAnchorDid: String? = null): Int
    suspend fun exportCredentialsJson(): String
}

@Serializable
internal data class CredentialFileEnvelope(
    val credentials: List<StoredCredential> = emptyList()
)

/**
 * Thread-safe local file storage persisting portable W3C Verifiable Credentials to `credentials.json`
 * inside app internal storage (`no_backup` safe).
 * Strictly enforces Level 0 Air Gap Invariant (rejects Level 0 master anchor bindings).
 */
class FileCredentialStore(
    private val storageFile: File? = null
) : CredentialStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val credentials = mutableListOf<StoredCredential>()

    init {
        loadFromFile()
    }

    private fun loadFromFile() {
        synchronized(lock) {
            credentials.clear()
            if (storageFile != null && storageFile.exists()) {
                try {
                    val text = storageFile.readText()
                    val envelope = try {
                        json.decodeFromString<CredentialFileEnvelope>(text)
                    } catch (_: Exception) {
                        try {
                            val list = json.decodeFromString<List<StoredCredential>>(text)
                            CredentialFileEnvelope(list)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    if (envelope != null) {
                        credentials.addAll(envelope.credentials)
                    }
                } catch (_: Exception) {
                    // Ignore corrupted file
                }
            }
        }
    }

    override suspend fun listCredentials(includeExpired: Boolean): List<StoredCredential> {
        synchronized(lock) {
            if (includeExpired) return credentials.toList()
            val now = System.currentTimeMillis()
            return credentials.filter { cred ->
                val exp = cred.expiresAtEpochMs
                exp == null || exp > now
            }
        }
    }

    override suspend fun addCredential(credential: StoredCredential, rootAnchorDid: String?) {
        synchronized(lock) {
            // Enforce Level 0 Air Gap Invariant: Level 0 master anchor must NEVER be a credential subject
            if (!rootAnchorDid.isNullOrBlank()) {
                if (credential.subjectDid.trim().equals(rootAnchorDid.trim(), ignoreCase = true)) {
                    throw EnclaveError.AirGapViolation
                }
            }
            if (credential.subjectDid.lowercase().contains("level0")) {
                throw EnclaveError.AirGapViolation
            }

            val index = credentials.indexOfFirst { it.id == credential.id }
            if (index >= 0) {
                credentials[index] = credential
            } else {
                credentials.add(credential)
            }
            persist()
        }
    }

    override suspend fun removeCredential(id: String) {
        synchronized(lock) {
            credentials.removeAll { it.id == id }
            persist()
        }
    }

    override suspend fun clearAll() {
        synchronized(lock) {
            credentials.clear()
            persist()
        }
    }

    override suspend fun importCredentialsJson(jsonString: String, rootAnchorDid: String?): Int {
        val parsedList = try {
            val env = json.decodeFromString<CredentialFileEnvelope>(jsonString)
            env.credentials
        } catch (_: Exception) {
            try {
                json.decodeFromString<List<StoredCredential>>(jsonString)
            } catch (_: Exception) {
                try {
                    listOf(json.decodeFromString<StoredCredential>(jsonString))
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }

        var count = 0
        for (c in parsedList) {
            try {
                addCredential(c, rootAnchorDid)
                count++
            } catch (_: Exception) {
                // Skip rejected Level 0 or invalid credentials
            }
        }
        return count
    }

    override suspend fun exportCredentialsJson(): String {
        synchronized(lock) {
            return json.encodeToString(CredentialFileEnvelope(credentials.toList()))
        }
    }

    private fun persist() {
        if (storageFile != null) {
            try {
                storageFile.parentFile?.mkdirs()
                val serialized = json.encodeToString(CredentialFileEnvelope(credentials.toList()))
                storageFile.writeText(serialized)
            } catch (_: Exception) {
            }
        }
    }
}
