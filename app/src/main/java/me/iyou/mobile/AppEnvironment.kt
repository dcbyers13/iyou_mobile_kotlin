package me.iyou.mobile

import android.app.Application
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.network.DefaultIdpVerifyClient
import me.iyou.mobile.core.network.DefaultRelayProber
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.storage.ContactStore
import me.iyou.mobile.core.storage.CredentialStore
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileCredentialStore
import me.iyou.mobile.core.storage.FileEnclavePreferencesStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.HomeSyncOutboxStore
import me.iyou.mobile.crypto.AndroidBiometricAuthenticator
import me.iyou.mobile.crypto.KeystoreSeedStore
import me.iyou.mobile.crypto.LiveDidRustBridge
import me.iyou.mobile.ui.screens.SocialRecoveryActions
import java.io.File
import java.lang.ref.WeakReference

/**
 * Composition Root for iyou_mobile_kotlin.
 */
class AppEnvironment(val application: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var currentActivity: WeakReference<FragmentActivity>? = null

    fun setActivity(activity: FragmentActivity?) {
        currentActivity = activity?.let { WeakReference(it) }
    }

    val seedStore: KeystoreSeedStore by lazy {
        KeystoreSeedStore(application)
    }

    val authenticator: AndroidBiometricAuthenticator by lazy {
        AndroidBiometricAuthenticator { currentActivity?.get() }
    }

    val cryptoBridge: DidRustBridge by lazy {
        try {
            LiveDidRustBridge()
        } catch (_: Throwable) {
            // Fallback to deterministic mock if JNI .so libraries are not loaded on host
            DeterministicMockDidRustBridge()
        }
    }

    val sessionManager: EnclaveSessionManager by lazy {
        EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES)
    }

    val contactStore: ContactStore by lazy {
        val contactsFile = File(application.filesDir, "contacts.json")
        FileContactStore(contactsFile)
    }

    val homeSyncOutboxStore: HomeSyncOutboxStore by lazy {
        val syncFile = File(application.filesDir, "sync_outbox.json")
        FileHomeSyncOutboxStore(syncFile)
    }

    val credentialStore: CredentialStore by lazy {
        val credsFile = File(application.filesDir, "credentials.json")
        FileCredentialStore(credsFile)
    }

    val enclaveStore: EnclaveStore by lazy {
        val personaCacheFile = File(application.filesDir, "persona_cache.json")
        val preferencesFile = File(application.filesDir, "enclave_preferences.json")

        EnclaveStore(
            sessionManager = sessionManager,
            seedStore = seedStore,
            authenticator = authenticator,
            cryptoBridge = cryptoBridge,
            idpClient = DefaultIdpVerifyClient(),
            // Release builds are strict HTTPS/WSS: loopback cleartext
            // allowances exist only in debug builds (BuildConfig.DEBUG).
            deepLinkRouter = DeepLinkRouter(allowLoopbackHttp = BuildConfig.DEBUG),
            contactStore = contactStore,
            credentialStore = credentialStore,
            personaCacheStore = FilePersonaCacheStore(personaCacheFile),
            homeSyncOutboxStore = homeSyncOutboxStore,
            relayProber = DefaultRelayProber(),
            preferencesStore = FileEnclavePreferencesStore(
                preferencesFile,
                allowLoopbackHttp = BuildConfig.DEBUG
            ),
            relayUrl = "wss://relay.iyou.me"
        )
    }

    val state: StateFlow<EnclaveViewState>
        get() = enclaveStore.state

    fun dispatch(intent: EnclaveIntent) {
        scope.launch {
            enclaveStore.dispatch(intent)
        }
    }

    fun handleIncomingUri(uriString: String) {
        dispatch(EnclaveIntent.HandleScannedUri(uriString))
    }

    fun bootstrap() {
        dispatch(EnclaveIntent.Bootstrap)
    }

    fun onStop() {
        dispatch(EnclaveIntent.PurgeMemory)
    }

    suspend fun getContacts(): List<PeerContact> {
        return contactStore.listContacts()
    }

    suspend fun revokeContact(peerId: String) {
        contactStore.revokeContact(peerId)
    }

    suspend fun signDisclosureCard(
        trustTier: String,
        disclosedIndices: List<Long>,
        recipientDid: String?
    ): String {
        val seed = sessionManager.getUnlockedSeed()
        return cryptoBridge.signDisclosureCard(seed, trustTier, disclosedIndices, recipientDid)
    }

    suspend fun exportVaultBackup(passphrase: String): String {
        val seed = sessionManager.getUnlockedSeed()
        val personas = enclaveStore.personaCacheStore.loadCachedPersonas()
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val personasJson = json.encodeToString(personas)
        val contactsJson = contactStore.exportContactsJson()
        return cryptoBridge.exportVaultBackup(seed, personasJson, contactsJson, passphrase)
    }

    fun importVaultBackup(payload: String, passphrase: String): PairedVaultManifest {
        return cryptoBridge.importVaultBackup(payload, passphrase)
    }

    /**
     * 2-of-3 Inner Circle social recovery. All Shamir/AES/Ed25519 work stays in did_rust;
     * this object only supplies the authenticated seed and the Level 0 guardian DIDs.
     */
    val socialRecoveryActions = object : SocialRecoveryActions {
        override suspend fun reauthenticate(): Boolean =
            authenticator.authenticate("Re-authenticate to issue 2-of-3 recovery shards")

        override suspend fun level0GuardianDids(): List<String> = contactStore.listContacts()
            .filter { it.trustLevel == PeerTrustLevel.LEVEL0 && !it.isRevoked && it.peerId.isNotBlank() }
            .map { it.peerId }

        override suspend fun issueShards(guardianDids: List<String>): List<String> {
            val seed = sessionManager.getUnlockedSeed()
            return cryptoBridge.splitRootSeedShards(seed, guardianDids)
        }

        override suspend fun reconstruct(shards: List<String>): ByteArray =
            cryptoBridge.reconstructRootSeedFromShards(shards)
    }
}
