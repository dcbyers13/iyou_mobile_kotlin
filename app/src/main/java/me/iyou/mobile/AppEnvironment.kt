package me.iyou.mobile

import android.app.Application
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.network.DefaultIdpVerifyClient
import me.iyou.mobile.core.network.DefaultRelayProber
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import me.iyou.mobile.crypto.AndroidBiometricAuthenticator
import me.iyou.mobile.crypto.KeystoreSeedStore
import me.iyou.mobile.crypto.LiveDidRustBridge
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

    val enclaveStore: EnclaveStore by lazy {
        val contactsFile = File(application.filesDir, "contacts.json")
        val personaCacheFile = File(application.filesDir, "persona_cache.json")

        EnclaveStore(
            sessionManager = sessionManager,
            seedStore = seedStore,
            authenticator = authenticator,
            cryptoBridge = cryptoBridge,
            idpClient = DefaultIdpVerifyClient(),
            deepLinkRouter = DeepLinkRouter(),
            contactStore = FileContactStore(contactsFile),
            personaCacheStore = FilePersonaCacheStore(personaCacheFile),
            relayProber = DefaultRelayProber(),
            preferencesStore = InMemoryEnclavePreferencesStore(),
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
}
