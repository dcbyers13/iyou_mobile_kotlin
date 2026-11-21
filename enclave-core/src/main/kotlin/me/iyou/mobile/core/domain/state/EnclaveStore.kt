package me.iyou.mobile.core.domain.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.crypto.SeedStore
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.usecases.DefaultPairDesktopEnclaveUseCase
import me.iyou.mobile.core.domain.usecases.DefaultRedeemInviteUseCase
import me.iyou.mobile.core.domain.usecases.DefaultSignChallengeUseCase
import me.iyou.mobile.core.domain.usecases.PairDesktopEnclaveUseCase
import me.iyou.mobile.core.domain.usecases.RedeemInviteUseCase
import me.iyou.mobile.core.domain.usecases.SignChallengeUseCase
import me.iyou.mobile.core.network.DefaultIdpVerifyClient
import me.iyou.mobile.core.network.DefaultRelayProber
import me.iyou.mobile.core.network.IdpVerifyClient
import me.iyou.mobile.core.network.RelayProber
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.ContactStore
import me.iyou.mobile.core.storage.EnclavePreferencesStore
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import me.iyou.mobile.core.storage.PersonaCacheStore

/**
 * Platform-agnostic state machine and business logic orchestrator for the Sovereign Pocket Enclave.
 * Strictly 100% free of Android UI frameworks for pure JVM verification and 1:1 Swift parity.
 */
class EnclaveStore(
    val sessionManager: EnclaveSessionManager = EnclaveSessionManager(GraceWindowDuration.FIVE_MINUTES),
    val seedStore: SeedStore,
    val authenticator: me.iyou.mobile.core.crypto.BiometricAuthenticator = MockBiometricAuthenticator(),
    val cryptoBridge: DidRustBridge = DeterministicMockDidRustBridge(),
    val idpClient: IdpVerifyClient = DefaultIdpVerifyClient(),
    val deepLinkRouter: DeepLinkRouter = DeepLinkRouter(),
    val contactStore: ContactStore = FileContactStore(),
    val personaCacheStore: PersonaCacheStore = FilePersonaCacheStore(),
    val relayProber: RelayProber = DefaultRelayProber(),
    val preferencesStore: EnclavePreferencesStore = InMemoryEnclavePreferencesStore(),
    val relayUrl: String = "wss://relay.iyou.me"
) {
    val signChallengeUseCase: SignChallengeUseCase = DefaultSignChallengeUseCase(
        sessionManager = sessionManager,
        cryptoBridge = cryptoBridge,
        idpClient = idpClient
    )
    val pairDesktopEnclaveUseCase: PairDesktopEnclaveUseCase = DefaultPairDesktopEnclaveUseCase(
        seedStore = seedStore,
        cryptoBridge = cryptoBridge
    )
    val redeemInviteUseCase: RedeemInviteUseCase = DefaultRedeemInviteUseCase(
        cryptoBridge = cryptoBridge
    )

    private val mutex = Mutex()
    private val _state = MutableStateFlow(
        EnclaveViewState(
            status = EnclaveStatus.Booting,
            graceWindow = GraceWindowDuration.FIVE_MINUTES,
            relayEndpoints = listOf(relayUrl),
            activeRelayUrl = relayUrl
        )
    )
    val state: StateFlow<EnclaveViewState> = _state.asStateFlow()

    suspend fun getState(): EnclaveViewState = mutex.withLock { _state.value }

    suspend fun dispatch(intent: EnclaveIntent) = mutex.withLock {
        when (intent) {
            is EnclaveIntent.Bootstrap, is EnclaveIntent.CheckInitialization -> {
                bootstrap()
            }
            is EnclaveIntent.CreateNewEnclave -> {
                try {
                    val rawSeed = cryptoBridge.generateRootSeed()
                    importSeedInternal(rawSeed)
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Unknown error"))
                }
            }
            is EnclaveIntent.ImportSeedBytes -> {
                try {
                    importSeedInternal(intent.bytes)
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Unknown error"))
                }
            }
            is EnclaveIntent.PairDesktop -> {
                try {
                    val seedBytes = cryptoBridge.decryptPairingPayload(intent.payloadUri, intent.pin)
                    importSeedInternal(seedBytes)
                    _state.value = _state.value.copy(
                        pendingPairingUri = null,
                        statusMessage = "Desktop Enclave Paired Successfully",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.PairingDecryptionFailed(e.message ?: "Pairing failed"))
                }
            }
            is EnclaveIntent.DismissPairing -> {
                _state.value = _state.value.copy(pendingPairingUri = null)
            }
            is EnclaveIntent.UnlockEnclave, is EnclaveIntent.UnlockWithBiometrics -> {
                unlockEnclaveInternal()
            }
            is EnclaveIntent.UnlockWithPassphrase -> {
                try {
                    sessionManager.unlockWithPassphrase(
                        passphrase = intent.passphrase,
                        seedStore = seedStore,
                        authenticator = authenticator,
                        cryptoBridge = cryptoBridge
                    )
                    val seed = sessionManager.getUnlockedSeed()
                    loadPersonasInternal(seed)
                    val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
                    _state.value = _state.value.copy(
                        status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
                        statusMessage = "Enclave Unlocked",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.PairingDecryptionFailed(e.message ?: "Unlock failed"))
                }
            }
            is EnclaveIntent.SetUnlockMode -> {
                try {
                    sessionManager.switchUnlockMode(
                        newMode = intent.newMode,
                        currentPassphrase = intent.currentPassphrase,
                        newPassphrase = intent.newPassphrase,
                        seedStore = seedStore,
                        cryptoBridge = cryptoBridge,
                        authenticator = authenticator
                    )
                    _state.value = _state.value.copy(
                        unlockMode = intent.newMode,
                        statusMessage = "Unlock Gate: ${intent.newMode.displayName}",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Mode switch failed"))
                }
            }
            is EnclaveIntent.UpdatePersonaLabel -> {
                try {
                    personaCacheStore.updatePersonaLabel(intent.didKey, intent.newLabel)
                    val updatedPersonas = _state.value.availablePersonas.map { p ->
                        if (p.didKey == intent.didKey) p.copy(label = intent.newLabel.trim()) else p
                    }
                    val updatedActive = if (_state.value.activePersona.didKey == intent.didKey) {
                        _state.value.activePersona.copy(label = intent.newLabel.trim())
                    } else {
                        _state.value.activePersona
                    }
                    _state.value = _state.value.copy(
                        availablePersonas = updatedPersonas,
                        activePersona = updatedActive,
                        statusMessage = "Persona Label Updated",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Update label failed"))
                }
            }
            is EnclaveIntent.SetSimpleMode -> {
                _state.value = _state.value.copy(isSimpleMode = intent.enabled)
                preferencesStore.saveSimpleMode(intent.enabled)
            }
            is EnclaveIntent.AddRelayEndpoint -> {
                val current = _state.value.relayEndpoints
                if (!current.contains(intent.endpointUrl)) {
                    val updated = current + intent.endpointUrl
                    _state.value = _state.value.copy(relayEndpoints = updated)
                    preferencesStore.saveRelayEndpoints(updated)
                }
            }
            is EnclaveIntent.RemoveRelayEndpoint -> {
                val current = _state.value.relayEndpoints
                if (current.size > 1) {
                    val updated = current.filter { it != intent.endpointUrl }
                    val newActive = if (_state.value.activeRelayUrl == intent.endpointUrl) {
                        updated.firstOrNull() ?: relayUrl
                    } else {
                        _state.value.activeRelayUrl
                    }
                    _state.value = _state.value.copy(
                        relayEndpoints = updated,
                        activeRelayUrl = newActive
                    )
                    preferencesStore.saveRelayEndpoints(updated)
                }
            }
            is EnclaveIntent.SelectRelayEndpoint -> {
                _state.value = _state.value.copy(activeRelayUrl = intent.endpointUrl)
                val status = relayProber.probe(intent.endpointUrl)
                _state.value = _state.value.copy(relayStatus = status)
            }
            is EnclaveIntent.LockNow, is EnclaveIntent.LockImmediately -> {
                sessionManager.lockImmediately()
                _state.value = _state.value.copy(
                    status = EnclaveStatus.Locked,
                    statusMessage = "Enclave Locked",
                    error = null
                )
            }
            is EnclaveIntent.SetGraceWindow -> {
                sessionManager.setGraceWindow(intent.duration)
                val newStatus = if (_state.value.status is EnclaveStatus.Unlocked) {
                    val expiresAt = System.currentTimeMillis() + intent.duration.seconds * 1000L
                    EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt)
                } else {
                    _state.value.status
                }
                _state.value = _state.value.copy(
                    graceWindow = intent.duration,
                    status = newStatus
                )
            }
            is EnclaveIntent.SelectPersona -> {
                if (intent.persona.isRootAnchor) {
                    _state.value = _state.value.copy(error = EnclaveError.RootAnchorRestricted)
                } else {
                    _state.value = _state.value.copy(activePersona = intent.persona)
                }
            }
            is EnclaveIntent.HandleScannedUri -> {
                try {
                    when (val route = deepLinkRouter.parse(intent.uriString)) {
                        is ParsedRoute.AuthChallengeRoute -> {
                            _state.value = _state.value.copy(pendingChallenge = route.challenge, error = null)
                        }
                        is ParsedRoute.AirlockInviteRoute -> {
                            _state.value = _state.value.copy(pendingInvite = route.invite, error = null)
                        }
                        is ParsedRoute.PairingRoute -> {
                            _state.value = _state.value.copy(
                                pendingPairingUri = route.payload,
                                statusMessage = "Desktop Pairing QR Scanned",
                                error = null
                            )
                        }
                        is ParsedRoute.PairingFrame1Route -> {
                            _state.value = _state.value.copy(
                                pendingPairingUri = route.frame.rawUri,
                                statusMessage = "Desktop Pairing QR Scanned",
                                error = null
                            )
                        }
                        is ParsedRoute.PairingFrame3Route -> {
                            _state.value = _state.value.copy(
                                pendingPairingUri = route.sealed.rawUri,
                                statusMessage = "Sealed Pairing Envelope Scanned",
                                error = null
                            )
                        }
                        is ParsedRoute.UnrecognizedRoute -> {
                            _state.value = _state.value.copy(
                                error = EnclaveError.InvalidChallengeUri("Unrecognized route: ${route.uriString}")
                            )
                        }
                    }
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.InvalidChallengeUri(e.message ?: "Parse error"))
                }
            }
            is EnclaveIntent.ApproveChallenge -> {
                try {
                    val response = signChallengeUseCase.execute(intent.challenge, intent.persona)
                    if (response.solved) {
                        _state.value = _state.value.copy(
                            pendingChallenge = null,
                            status = EnclaveStatus.ChallengeSuccess(intent.challenge.nextUrlString),
                            statusMessage = "Authentication Solved: Sovereign Tier Promoted",
                            error = null
                        )
                    }
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Sign error"))
                }
            }
            is EnclaveIntent.RejectChallenge -> {
                _state.value = _state.value.copy(
                    pendingChallenge = null,
                    statusMessage = "Challenge Rejected"
                )
            }
            is EnclaveIntent.RedeemInvite -> {
                try {
                    val validated = redeemInviteUseCase.execute(intent.invite.rawToken)
                    _state.value = _state.value.copy(
                        pendingInvite = null,
                        statusMessage = "Airlock Token Validated: ${validated.rawToken.take(12)}...",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.AirlockBlocked(e.message ?: "Redeem error"))
                }
            }
            is EnclaveIntent.DismissChallengeSuccess -> {
                val nextStatus = if (sessionManager.isUnlocked()) {
                    val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
                    EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt)
                } else {
                    EnclaveStatus.Locked
                }
                _state.value = _state.value.copy(status = nextStatus)
            }
            is EnclaveIntent.ProbeRelay -> {
                val status = relayProber.probe(_state.value.activeRelayUrl)
                _state.value = _state.value.copy(relayStatus = status)
            }
            is EnclaveIntent.PurgeMemory -> {
                sessionManager.purgeOnBackground()
                if (_state.value.status is EnclaveStatus.Unlocked) {
                    _state.value = _state.value.copy(status = EnclaveStatus.Locked)
                }
            }
        }
    }

    private suspend fun bootstrap() {
        val hasSeed = seedStore.hasStoredSeed()
        val endpoints = preferencesStore.getRelayEndpoints()
        val simple = preferencesStore.isSimpleMode()
        val mode = seedStore.getUnlockMode()

        if (!hasSeed) {
            _state.value = _state.value.copy(
                status = EnclaveStatus.Uninitialized,
                unlockMode = mode,
                isSimpleMode = simple,
                relayEndpoints = endpoints,
                activeRelayUrl = endpoints.firstOrNull() ?: relayUrl
            )
        } else {
            val cachedPersonas = personaCacheStore.loadCachedPersonas()
            val active = cachedPersonas.firstOrNull { it.isPublicPersona }
                ?: cachedPersonas.firstOrNull { !it.isRootAnchor }
                ?: Persona(level = 1, index = 1, didKey = "did:key:z6MkuLockedPlaceholder", label = "Public Persona")

            _state.value = _state.value.copy(
                status = EnclaveStatus.Locked,
                availablePersonas = cachedPersonas,
                activePersona = active,
                unlockMode = mode,
                isSimpleMode = simple,
                relayEndpoints = endpoints,
                activeRelayUrl = endpoints.firstOrNull() ?: relayUrl
            )
        }

        val relayHealth = relayProber.probe(_state.value.activeRelayUrl)
        _state.value = _state.value.copy(relayStatus = relayHealth)
    }

    private suspend fun unlockEnclaveInternal() {
        try {
            sessionManager.unlock(seedStore, authenticator)
            val seed = sessionManager.getUnlockedSeed()
            loadPersonasInternal(seed)
            val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
            _state.value = _state.value.copy(
                status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
                statusMessage = "Enclave Unlocked",
                error = null
            )
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = EnclaveError.BiometricFailed(e.message ?: "Authentication failed"))
        }
    }

    private suspend fun importSeedInternal(bytes: ByteArray) {
        val seedBuffer = SecureSeedBuffer(bytes)
        sessionManager.storeSeed(seedBuffer, seedStore)
        loadPersonasInternal(seedBuffer)
        val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
        _state.value = _state.value.copy(
            status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
            statusMessage = "Enclave Initialized Successfully",
            error = null
        )
    }

    private suspend fun loadPersonasInternal(seed: SecureSeedBuffer) {
        val l0 = cryptoBridge.derivePersona(seed, 0)
        val l1 = cryptoBridge.derivePersona(seed, 1)
        val l2 = cryptoBridge.derivePersona(seed, 2)
        val personas = listOf(l0, l1, l2)

        personaCacheStore.saveCachedPersonas(personas)
        _state.value = _state.value.copy(
            availablePersonas = personas,
            activePersona = l1
        )
    }
}
