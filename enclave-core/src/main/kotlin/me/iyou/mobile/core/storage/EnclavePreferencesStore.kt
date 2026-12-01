package me.iyou.mobile.core.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import java.io.File
import java.util.UUID

interface EnclavePreferencesStore {
    suspend fun isSimpleMode(): Boolean
    suspend fun saveSimpleMode(enabled: Boolean)
    suspend fun getRelayEndpoints(): List<String>
    suspend fun saveRelayEndpoints(endpoints: List<String>)
    suspend fun hasCompletedGraceWindowSetup(): Boolean = false
    suspend fun saveCompletedGraceWindowSetup(completed: Boolean) {}

    suspend fun loadThemeMode(): EnclaveThemeMode = EnclaveThemeMode.OBSIDIAN_DARK
    suspend fun saveThemeMode(mode: EnclaveThemeMode) {}
    suspend fun loadAccentColor(): EnclaveAccentColor = EnclaveAccentColor.VIOLET
    suspend fun saveAccentColor(color: EnclaveAccentColor) {}
    suspend fun loadBackgroundImageFilename(): String? = null
    suspend fun saveBackgroundImageFilename(filename: String?) {}
    suspend fun saveBackgroundImageData(bytes: ByteArray): String? = null
    suspend fun clearBackgroundImage() {}
    suspend fun isSyncAppIconToTheme(): Boolean = false
    suspend fun loadSyncAppIconToTheme(): Boolean = isSyncAppIconToTheme()
    suspend fun saveSyncAppIconToTheme(enabled: Boolean) {}
    suspend fun isStepUpLockActive(): Boolean = false
    suspend fun saveStepUpLockActive(active: Boolean) {}
    suspend fun loadPairedHomeDeviceDid(): String? = null
    suspend fun savePairedHomeDeviceDid(deviceDid: String?) {}
}

@Serializable
data class EnclavePreferencesModel(
    @SerialName("simple_mode")
    val simpleMode: Boolean = true,
    @SerialName("relay_endpoints")
    val relayEndpoints: List<String> = listOf("wss://relay.iyou.me"),
    @SerialName("has_completed_grace_window_setup")
    val hasCompletedGraceWindowSetup: Boolean = false,
    @SerialName("theme_mode")
    val themeMode: EnclaveThemeMode = EnclaveThemeMode.OBSIDIAN_DARK,
    @SerialName("accent_color")
    val accentColor: EnclaveAccentColor = EnclaveAccentColor.VIOLET,
    @SerialName("background_image_filename")
    val backgroundImageFilename: String? = null,
    @SerialName("sync_app_icon_to_theme")
    val syncAppIconToTheme: Boolean = false,
    @SerialName("is_step_up_lock_active")
    val isStepUpLockActive: Boolean = false,
    @SerialName("paired_home_device_did")
    val pairedHomeDeviceDid: String? = null
)

class InMemoryEnclavePreferencesStore(
    private var simpleMode: Boolean = true,
    private val endpoints: MutableList<String> = mutableListOf("wss://relay.iyou.me"),
    private var graceWindowSetupCompleted: Boolean = false,
    private var themeMode: EnclaveThemeMode = EnclaveThemeMode.OBSIDIAN_DARK,
    private var accentColor: EnclaveAccentColor = EnclaveAccentColor.VIOLET,
    private var backgroundImageFilename: String? = null,
    private var syncAppIconToTheme: Boolean = false,
    private var stepUpLockActive: Boolean = false,
    private var pairedHomeDeviceDid: String? = null
) : EnclavePreferencesStore {
    private val mutex = Mutex()
    private val inMemoryWallpaperBytes = mutableMapOf<String, ByteArray>()

    override suspend fun isSimpleMode(): Boolean = mutex.withLock { simpleMode }

    override suspend fun saveSimpleMode(enabled: Boolean) = mutex.withLock {
        simpleMode = enabled
    }

    override suspend fun getRelayEndpoints(): List<String> = mutex.withLock {
        endpoints.toList()
    }

    override suspend fun saveRelayEndpoints(newEndpoints: List<String>): Unit = mutex.withLock {
        endpoints.clear()
        endpoints.addAll(newEndpoints)
    }

    override suspend fun hasCompletedGraceWindowSetup(): Boolean = mutex.withLock {
        graceWindowSetupCompleted
    }

    override suspend fun saveCompletedGraceWindowSetup(completed: Boolean) = mutex.withLock {
        graceWindowSetupCompleted = completed
    }

    override suspend fun loadThemeMode(): EnclaveThemeMode = mutex.withLock { themeMode }

    override suspend fun saveThemeMode(mode: EnclaveThemeMode) = mutex.withLock {
        themeMode = mode
    }

    override suspend fun loadAccentColor(): EnclaveAccentColor = mutex.withLock { accentColor }

    override suspend fun saveAccentColor(color: EnclaveAccentColor) = mutex.withLock {
        accentColor = color
    }

    override suspend fun loadBackgroundImageFilename(): String? = mutex.withLock { backgroundImageFilename }

    override suspend fun saveBackgroundImageFilename(filename: String?) = mutex.withLock {
        backgroundImageFilename = filename
    }

    override suspend fun saveBackgroundImageData(bytes: ByteArray): String? = mutex.withLock {
        val filename = "wallpaper_${UUID.randomUUID()}.jpg"
        inMemoryWallpaperBytes[filename] = bytes
        backgroundImageFilename = filename
        filename
    }

    override suspend fun clearBackgroundImage() = mutex.withLock {
        backgroundImageFilename = null
        inMemoryWallpaperBytes.clear()
    }

    override suspend fun isSyncAppIconToTheme(): Boolean = mutex.withLock { syncAppIconToTheme }

    override suspend fun saveSyncAppIconToTheme(enabled: Boolean) = mutex.withLock {
        syncAppIconToTheme = enabled
    }

    override suspend fun isStepUpLockActive(): Boolean = mutex.withLock { stepUpLockActive }

    override suspend fun saveStepUpLockActive(active: Boolean) = mutex.withLock {
        stepUpLockActive = active
    }

    override suspend fun loadPairedHomeDeviceDid(): String? = mutex.withLock { pairedHomeDeviceDid }

    override suspend fun savePairedHomeDeviceDid(deviceDid: String?) = mutex.withLock {
        pairedHomeDeviceDid = deviceDid?.trim()?.takeIf { it.isNotEmpty() }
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

    private val wallpapersDir: File?
        get() = storageFile?.parentFile?.let { File(it, "wallpapers") }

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

    override suspend fun loadThemeMode(): EnclaveThemeMode = mutex.withLock {
        loadModel().themeMode
    }

    override suspend fun saveThemeMode(mode: EnclaveThemeMode) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(themeMode = mode))
    }

    override suspend fun loadAccentColor(): EnclaveAccentColor = mutex.withLock {
        loadModel().accentColor
    }

    override suspend fun saveAccentColor(color: EnclaveAccentColor) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(accentColor = color))
    }

    override suspend fun loadBackgroundImageFilename(): String? = mutex.withLock {
        loadModel().backgroundImageFilename
    }

    override suspend fun saveBackgroundImageFilename(filename: String?) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(backgroundImageFilename = filename))
    }

    override suspend fun saveBackgroundImageData(bytes: ByteArray): String? = mutex.withLock {
        val dir = wallpapersDir ?: return@withLock null
        dir.mkdirs()
        // Remove previous wallpaper file if present
        loadModel().backgroundImageFilename?.let { old ->
            val oldFile = File(dir, old)
            if (oldFile.exists()) oldFile.delete()
        }
        val filename = "wallpaper_${UUID.randomUUID()}.jpg"
        val newFile = File(dir, filename)
        newFile.writeBytes(bytes)
        saveModel(loadModel().copy(backgroundImageFilename = filename))
        filename
    }

    override suspend fun clearBackgroundImage() = mutex.withLock {
        val dir = wallpapersDir
        loadModel().backgroundImageFilename?.let { current ->
            if (dir != null) {
                val f = File(dir, current)
                if (f.exists()) f.delete()
            }
        }
        saveModel(loadModel().copy(backgroundImageFilename = null))
    }

    override suspend fun isSyncAppIconToTheme(): Boolean = mutex.withLock {
        loadModel().syncAppIconToTheme
    }

    override suspend fun saveSyncAppIconToTheme(enabled: Boolean) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(syncAppIconToTheme = enabled))
    }

    override suspend fun isStepUpLockActive(): Boolean = mutex.withLock {
        loadModel().isStepUpLockActive
    }

    override suspend fun saveStepUpLockActive(active: Boolean) = mutex.withLock {
        val current = loadModel()
        saveModel(current.copy(isStepUpLockActive = active))
    }

    override suspend fun loadPairedHomeDeviceDid(): String? = mutex.withLock {
        loadModel().pairedHomeDeviceDid
    }

    override suspend fun savePairedHomeDeviceDid(deviceDid: String?) = mutex.withLock {
        val current = loadModel()
        val normalized = deviceDid?.trim()?.takeIf { it.isNotEmpty() }
        saveModel(current.copy(pairedHomeDeviceDid = normalized))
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
