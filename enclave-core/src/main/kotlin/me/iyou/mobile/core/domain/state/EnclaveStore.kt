package me.iyou.mobile.core.domain.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.EnclaveSessionManager
import me.iyou.mobile.core.crypto.MockBiometricAuthenticator
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.crypto.SeedStore
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import me.iyou.mobile.core.domain.models.NostrEventSignRequest
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.SignedNostrEventResult
import me.iyou.mobile.core.domain.models.StoredCredential
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.usecases.DefaultManualSignChallengeUseCase
import me.iyou.mobile.core.domain.usecases.DefaultPairDesktopEnclaveUseCase
import me.iyou.mobile.core.domain.usecases.DefaultRedeemInviteUseCase
import me.iyou.mobile.core.domain.usecases.DefaultSignChallengeUseCase
import me.iyou.mobile.core.domain.usecases.ManualSignChallengeUseCase
import me.iyou.mobile.core.domain.usecases.PairDesktopEnclaveUseCase
import me.iyou.mobile.core.domain.usecases.RedeemInviteUseCase
import me.iyou.mobile.core.domain.usecases.SignChallengeUseCase
import me.iyou.mobile.core.network.DefaultHomeSyncFlushService
import me.iyou.mobile.core.network.DefaultIdpVerifyClient
import me.iyou.mobile.core.network.DefaultRelayProber
import me.iyou.mobile.core.network.HomeSyncFlushService
import me.iyou.mobile.core.network.IdpVerifyClient
import me.iyou.mobile.core.network.RelayProber
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.DependentProvisioningBundle
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.ContactStore
import me.iyou.mobile.core.storage.CredentialStore
import me.iyou.mobile.core.storage.EnclavePreferencesStore
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileCredentialStore
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.HomeSyncOutboxStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import me.iyou.mobile.core.storage.PersonaCacheStore
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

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
    val credentialStore: CredentialStore = FileCredentialStore(),
    val personaCacheStore: PersonaCacheStore = FilePersonaCacheStore(),
    val homeSyncOutboxStore: HomeSyncOutboxStore = FileHomeSyncOutboxStore(),
    val relayProber: RelayProber = DefaultRelayProber(),
    val preferencesStore: EnclavePreferencesStore = InMemoryEnclavePreferencesStore(),
    val homeSyncFlushService: HomeSyncFlushService = DefaultHomeSyncFlushService(homeSyncOutboxStore, cryptoBridge),
    val relayUrl: String = "wss://relay.iyou.me"
) {
    val signChallengeUseCase: SignChallengeUseCase = DefaultSignChallengeUseCase(
        sessionManager = sessionManager,
        cryptoBridge = cryptoBridge,
        idpClient = idpClient
    )
    val manualSignChallengeUseCase: DefaultManualSignChallengeUseCase = DefaultManualSignChallengeUseCase(
        sessionManager = sessionManager,
        cryptoBridge = cryptoBridge,
        idpClient = idpClient,
        deepLinkRouter = deepLinkRouter
    )
    val pairDesktopEnclaveUseCase: PairDesktopEnclaveUseCase = DefaultPairDesktopEnclaveUseCase(
        seedStore = seedStore,
        cryptoBridge = cryptoBridge
    )
    val redeemInviteUseCase: RedeemInviteUseCase = DefaultRedeemInviteUseCase(
        cryptoBridge = cryptoBridge
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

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
                    // RFC-005: a dependent custody leaf holds no root seed and
                    // must never consolidate a full root (greenfield or import).
                    if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
                    val rawSeed = cryptoBridge.generateRootSeed()
                    importSeedInternal(rawSeed)
                    preferencesStore.savePairedHomeDeviceDid(null)
                    _state.value = _state.value.copy(
                        hasBackedUpVault = false,
                        isDependentLeaf = false,
                        isUnbackedBannerDismissed = false,
                        pairedHomeDeviceDid = null,
                        pendingMergeCandidates = emptyList()
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Unknown error"))
                }
            }
            is EnclaveIntent.ImportSeedBytes -> {
                try {
                    if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
                    importSeedInternal(intent.bytes)
                    _state.value = _state.value.copy(
                        hasBackedUpVault = true,
                        isDependentLeaf = false
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Unknown error"))
                }
            }
            is EnclaveIntent.ImportManifest -> {
                try {
                    if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
                    importManifestInternal(intent.manifest, intent.pairedHomeDeviceDid)
                    _state.value = _state.value.copy(
                        hasBackedUpVault = true,
                        isDependentLeaf = false
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Import manifest failed"))
                }
            }
            is EnclaveIntent.ImportDependentLeaf -> {
                try {
                    importDependentLeafInternal(intent.bundle)
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Import dependent leaf failed"))
                }
            }
            is EnclaveIntent.DismissUnbackedBanner -> {
                _state.value = _state.value.copy(isUnbackedBannerDismissed = true)
            }
            is EnclaveIntent.MarkVaultBackedUp -> {
                _state.value = _state.value.copy(hasBackedUpVault = true)
            }
            is EnclaveIntent.PairDesktop -> {
                try {
                    if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
                    val seedBytes = cryptoBridge.decryptPairingPayload(intent.payloadUri, intent.pin)
                    importSeedInternal(seedBytes)
                    _state.value = _state.value.copy(
                        pendingPairingUri = null,
                        hasBackedUpVault = true,
                        isDependentLeaf = false,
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
                unlockWithPassphraseInternal(intent.passphrase)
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
                    val hasWrapped = try { seedStore.loadWrappedPayload("check") != null } catch (_: Exception) { false }
                    val hasConfiguredPin = intent.newMode.requiresPassphrase || hasWrapped
                    _state.value = _state.value.copy(
                        unlockMode = intent.newMode,
                        hasConfiguredPin = hasConfiguredPin,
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
                    val existing = _state.value.availablePersonas.firstOrNull { it.didKey == intent.didKey }
                        ?: personaCacheStore.loadCachedPersonas().firstOrNull { it.didKey == intent.didKey }
                    if (existing != null && existing.isRootAnchor) {
                        throw EnclaveError.RootAnchorRestricted
                    }
                    val cleanLabel = intent.newLabel.trim()
                    personaCacheStore.updatePersonaLabel(intent.didKey, cleanLabel)
                    var updatedTarget: Persona? = null
                    val updatedPersonas = _state.value.availablePersonas.map { p ->
                        if (p.didKey == intent.didKey) {
                            p.copy(label = if (cleanLabel.isEmpty()) p.label else cleanLabel).also { updatedTarget = it }
                        } else p
                    }
                    val updatedActive = if (_state.value.activePersona.didKey == intent.didKey && updatedTarget != null) {
                        updatedTarget!!
                    } else {
                        _state.value.activePersona
                    }
                    if (updatedTarget != null && updatedTarget!!.index >= 2L) {
                        homeSyncOutboxStore.enqueuePersonaUpdate(updatedTarget!!)
                    }
                    _state.value = _state.value.copy(
                        availablePersonas = updatedPersonas,
                        activePersona = updatedActive,
                        pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                        statusMessage = "Persona Label Updated",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Update label failed"))
                }
            }
            is EnclaveIntent.UpdatePersonaProfile -> {
                updatePersonaProfileInternal(
                    didKey = intent.didKey,
                    newLabel = intent.newLabel,
                    handle = intent.handle
                )
            }
            is EnclaveIntent.UpdatePersonaHandle -> {
                val existingLabel = _state.value.availablePersonas.firstOrNull { it.didKey == intent.didKey }?.label ?: ""
                updatePersonaProfileInternal(
                    didKey = intent.didKey,
                    newLabel = existingLabel,
                    handle = intent.handle
                )
            }
            is EnclaveIntent.ArchivePersona -> {
                setPersonaActiveInternal(didKey = intent.didKey, targetActive = false)
            }
            is EnclaveIntent.RestorePersona -> {
                setPersonaActiveInternal(didKey = intent.didKey, targetActive = true)
            }
            is EnclaveIntent.RefreshPersonasFromManifest -> {
                refreshPersonasFromManifestInternal(intent.personas, intent.removedProfileIds)
            }
            is EnclaveIntent.CreateContextualPersona -> {
                try {
                    if (_state.value.isDependentLeaf) {
                        throw EnclaveError.CryptoBridgeFailed("Dependent leaf is restricted to their delegated persona and cannot derive root subkeys.")
                    }
                    val (cleanHandle, derivedNip05) = Persona.normalizeHandle(intent.handle)
                    val seed = sessionManager.getUnlockedSeed()
                    val cachedIndices = try {
                        personaCacheStore.loadCachedPersonas().map { it.index }
                    } catch (_: Exception) {
                        emptyList()
                    }
                    // Compute max(derivationIndex) + 1 across both active and archived personas
                    // so archived indices are never recycled.
                    val maxIndex = (_state.value.availablePersonas.map { it.index } + cachedIndices).maxOrNull() ?: 1L
                    val nextIndex = maxOf(maxIndex + 1L, 2L)
                    val derived = cryptoBridge.derivePersona(seed, nextIndex)
                    val customLabel = intent.label?.trim()
                    val finalLabel = if (!customLabel.isNullOrEmpty()) customLabel else "Contextual Persona (L$nextIndex)"
                    val newPersona = Persona(
                        level = derived.level,
                        index = derived.index,
                        didKey = derived.didKey,
                        label = finalLabel,
                        handle = cleanHandle,
                        nip05 = derivedNip05,
                        nostrPubkeyHex = derived.nostrPubkeyHex,
                        profileId = "burner-${UUID.randomUUID().toString().lowercase()}"
                    )

                    val updatedList = _state.value.availablePersonas + newPersona
                    personaCacheStore.saveCachedPersonas(updatedList)
                    homeSyncOutboxStore.enqueuePersonaUpdate(newPersona)

                    _state.value = _state.value.copy(
                        availablePersonas = updatedList,
                        pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                        statusMessage = "Created $finalLabel",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Persona derivation failed"))
                }
            }
            is EnclaveIntent.ConfirmAddContact -> {
                try {
                    val proposal = intent.proposal
                    val newContact = PeerContact(
                        peerId = proposal.did,
                        displayName = proposal.name,
                        handle = proposal.handle,
                        nip05 = proposal.nip05,
                        trustLevel = PeerTrustLevel.LEVEL1,
                        nostrPubkeyHex = proposal.nostrPubkeyHex
                    )
                    contactStore.addContact(newContact)

                    val syncPayload = """{"peer_id":"${newContact.peerId}","display_name":"${newContact.displayName}","handle":"${proposal.handle.orEmpty()}","nip05":"${proposal.nip05.orEmpty()}","trust_level":"Level1","nostr_pubkey_hex":"${proposal.nostrPubkeyHex.orEmpty()}"}"""
                    val syncItem = PendingSyncItem(
                        kind = SyncItemKind.CONTACT_UPSERT,
                        payloadJson = syncPayload
                    )
                    homeSyncOutboxStore.enqueueItem(syncItem)

                    _state.value = _state.value.copy(
                        pendingContactProposal = null,
                        pendingSyncCount = _state.value.pendingSyncCount + 1,
                        statusMessage = "Added ${proposal.name} as Level 1 Peer",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Add contact failed"))
                }
            }
            is EnclaveIntent.DismissContactProposal -> {
                _state.value = _state.value.copy(pendingContactProposal = null)
            }
            is EnclaveIntent.ClaimDisclosureCard -> {
                try {
                    val verified = cryptoBridge.verifyDisclosureCard(intent.cardJson)
                    val trustLevel = if (verified.trustTier == "Level0") PeerTrustLevel.LEVEL0 else PeerTrustLevel.LEVEL0_5
                    val newContact = PeerContact(
                        peerId = verified.issuerDid,
                        displayName = "${verified.trustTier} Peer",
                        trustLevel = trustLevel,
                        disclosedAliases = verified.disclosedAliases,
                        attestationReceipt = intent.cardJson,
                        badge = verified.trustTier
                    )
                    contactStore.addContact(newContact)

                    val aliasesStr = verified.disclosedAliases.joinToString(separator = "\",\"")
                    val syncPayload = """{"peer_id":"${newContact.peerId}","trust_level":"${verified.trustTier}","disclosed_aliases":["$aliasesStr"]}"""
                    val syncItem = PendingSyncItem(
                        kind = SyncItemKind.CONTACT_UPSERT,
                        payloadJson = syncPayload
                    )
                    homeSyncOutboxStore.enqueueItem(syncItem)

                    _state.value = _state.value.copy(
                        pendingDisclosureCard = null,
                        statusMessage = "Claimed ${verified.trustTier} Identity Card",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Claim disclosure card failed"))
                }
            }
            is EnclaveIntent.DismissDisclosureCard -> {
                _state.value = _state.value.copy(pendingDisclosureCard = null)
            }
            is EnclaveIntent.SetSimpleMode -> {
                _state.value = _state.value.copy(isSimpleMode = intent.enabled)
                preferencesStore.saveSimpleMode(intent.enabled)
            }
            is EnclaveIntent.SetThemeMode -> {
                preferencesStore.saveThemeMode(intent.mode)
                _state.value = _state.value.copy(themeMode = intent.mode)
            }
            is EnclaveIntent.SetAccentColor -> {
                preferencesStore.saveAccentColor(intent.accent)
                _state.value = _state.value.copy(accentColor = intent.accent)
            }
            is EnclaveIntent.SetSyncAppIconToTheme -> {
                preferencesStore.saveSyncAppIconToTheme(intent.enabled)
                _state.value = _state.value.copy(syncAppIconToTheme = intent.enabled)
            }
            is EnclaveIntent.SetBackgroundImage -> {
                preferencesStore.saveBackgroundImageFilename(intent.filename)
                _state.value = _state.value.copy(
                    backgroundImageFilename = intent.filename,
                    statusMessage = "Wallpaper Updated"
                )
            }
            is EnclaveIntent.SetBackgroundImageData -> {
                val savedFilename = preferencesStore.saveBackgroundImageData(intent.bytes)
                _state.value = _state.value.copy(
                    backgroundImageFilename = savedFilename,
                    statusMessage = "Wallpaper Updated"
                )
            }
            is EnclaveIntent.ClearBackgroundImage -> {
                preferencesStore.clearBackgroundImage()
                _state.value = _state.value.copy(
                    backgroundImageFilename = null,
                    statusMessage = "Wallpaper Cleared"
                )
            }
            is EnclaveIntent.AddRelayEndpoint -> {
                try {
                    val endpointUri = try {
                        java.net.URI.create(intent.endpointUrl.trim())
                    } catch (_: Exception) {
                        throw EnclaveError.InvalidOrigin("Malformed relay endpoint: ${intent.endpointUrl}")
                    }
                    DeepLinkRouter.validateRelayUrl(endpointUri, deepLinkRouter.allowLoopbackHttp)
                    val current = _state.value.relayEndpoints
                    if (!current.contains(intent.endpointUrl)) {
                        val updated = current + intent.endpointUrl
                        preferencesStore.saveRelayEndpoints(updated)
                        _state.value = _state.value.copy(relayEndpoints = updated, error = null)
                    } else {
                        _state.value = _state.value.copy(error = null)
                    }
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.InvalidOrigin(e.message ?: "Invalid relay endpoint")
                    )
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
                    try {
                        preferencesStore.saveRelayEndpoints(updated)
                        _state.value = _state.value.copy(
                            relayEndpoints = updated,
                            activeRelayUrl = newActive,
                            error = null
                        )
                    } catch (e: Exception) {
                        _state.value = _state.value.copy(
                            error = if (e is EnclaveError) e else EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to save relay endpoints")
                        )
                    }
                }
            }
            is EnclaveIntent.SelectRelayEndpoint -> {
                try {
                    val endpointUri = try {
                        java.net.URI.create(intent.endpointUrl.trim())
                    } catch (_: Exception) {
                        throw EnclaveError.InvalidOrigin("Malformed relay endpoint: ${intent.endpointUrl}")
                    }
                    DeepLinkRouter.validateRelayUrl(endpointUri, deepLinkRouter.allowLoopbackHttp)
                    _state.value = _state.value.copy(activeRelayUrl = intent.endpointUrl, error = null)
                    val status = relayProber.probe(intent.endpointUrl)
                    _state.value = _state.value.copy(relayStatus = status)
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.InvalidOrigin(e.message ?: "Invalid relay endpoint")
                    )
                }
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
            is EnclaveIntent.CompleteInitialGraceWindowSetup -> {
                sessionManager.setGraceWindow(intent.duration)
                preferencesStore.saveCompletedGraceWindowSetup(true)
                val newStatus = if (_state.value.status is EnclaveStatus.Unlocked) {
                    val expiresAt = System.currentTimeMillis() + intent.duration.seconds * 1000L
                    EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt)
                } else {
                    _state.value.status
                }
                _state.value = _state.value.copy(
                    graceWindow = intent.duration,
                    hasCompletedGraceWindowSetup = true,
                    status = newStatus
                )
            }
            is EnclaveIntent.SelectPersona -> {
                val target = if (intent.persona.label.isEmpty()) {
                    _state.value.availablePersonas.firstOrNull { it.id == intent.persona.id || it.didKey == intent.persona.didKey } ?: intent.persona
                } else {
                    intent.persona
                }
                if (target.isRootAnchor) {
                    _state.value = _state.value.copy(error = EnclaveError.RootAnchorRestricted)
                } else if (!target.active) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.CryptoBridgeFailed("Archived persona must be restored before selecting.")
                    )
                } else {
                    _state.value = _state.value.copy(activePersona = target)
                }
            }
            is EnclaveIntent.SelectPersonaById -> {
                val target = _state.value.availablePersonas.firstOrNull { it.id == intent.personaId || it.didKey == intent.personaId }
                if (target != null) {
                    if (target.isRootAnchor) {
                        _state.value = _state.value.copy(error = EnclaveError.RootAnchorRestricted)
                    } else if (!target.active) {
                        _state.value = _state.value.copy(
                            error = EnclaveError.CryptoBridgeFailed("Archived persona must be restored before selecting.")
                        )
                    } else {
                        _state.value = _state.value.copy(activePersona = target)
                    }
                }
            }
            is EnclaveIntent.HandleScannedUri -> {
                try {
                    // No vault yet: stash sign/contact/credential deep links instead of
                    // opening their dialogs on an empty keystore; they auto-resume
                    // immediately after onboarding establishes a vault.
                    val stashForOnboarding = isUninitializedForDeepLink()
                    when (val route = deepLinkRouter.parse(intent.uriString)) {
                        is ParsedRoute.AuthChallengeRoute -> {
                            if (stashForOnboarding) {
                                _state.value = _state.value.copy(
                                    pendingPostOnboardingDeepLink = DeepLinkAction.AuthChallengeAction(route.challenge),
                                    pendingChallenge = null,
                                    postChallengeReturnUrl = null,
                                    error = null
                                )
                            } else {
                                _state.value = _state.value.copy(
                                    pendingChallenge = route.challenge,
                                    postChallengeReturnUrl = null,
                                    error = null
                                )
                            }
                        }
                        is ParsedRoute.SignEventRoute -> {
                            if (stashForOnboarding) {
                                _state.value = _state.value.copy(
                                    pendingPostOnboardingDeepLink = DeepLinkAction.SignEventAction(route.request),
                                    pendingEventSignRequest = null,
                                    error = null
                                )
                            } else {
                                _state.value = _state.value.copy(
                                    pendingEventSignRequest = route.request,
                                    lastSignedEventResult = null,
                                    error = null
                                )
                            }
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
                        is ParsedRoute.ContactAddRoute -> {
                            if (stashForOnboarding) {
                                _state.value = _state.value.copy(
                                    pendingPostOnboardingDeepLink = DeepLinkAction.ContactAddAction(route.proposal),
                                    pendingContactProposal = null,
                                    error = null
                                )
                            } else {
                                _state.value = _state.value.copy(
                                    pendingContactProposal = route.proposal,
                                    statusMessage = "Public Contact QR Scanned",
                                    error = null
                                )
                            }
                        }
                        is ParsedRoute.DisclosureCardRoute -> {
                            _state.value = _state.value.copy(
                                pendingDisclosureCard = route.cardJson,
                                statusMessage = "Project Zero Disclosure Card Scanned",
                                error = null
                            )
                        }
                        is ParsedRoute.DependentLeafRoute -> {
                            importDependentLeafInternal(route.bundle)
                        }
                        is ParsedRoute.CredentialImportRoute -> {
                            if (stashForOnboarding) {
                                _state.value = _state.value.copy(
                                    pendingPostOnboardingDeepLink = DeepLinkAction.CredentialImportAction(route.proposal),
                                    pendingCredentialImport = null,
                                    error = null
                                )
                            } else {
                                _state.value = _state.value.copy(
                                    pendingCredentialImport = route.proposal,
                                    statusMessage = "Verifiable Credential Import Scanned",
                                    error = null
                                )
                            }
                        }
                        is ParsedRoute.CredentialPresentRoute -> {
                            if (stashForOnboarding) {
                                _state.value = _state.value.copy(
                                    pendingPostOnboardingDeepLink = DeepLinkAction.CredentialPresentAction(route.request),
                                    pendingCredentialPresentation = null,
                                    error = null
                                )
                            } else {
                                _state.value = _state.value.copy(
                                    pendingCredentialPresentation = route.request,
                                    statusMessage = "Presentation Request Scanned",
                                    error = null
                                )
                            }
                        }
                        is ParsedRoute.ManifestSyncRoute -> {
                            applyManifestSyncPayloadUriInternal(route.payload)
                        }
                        is ParsedRoute.RecoveryShardRoute -> {
                            _state.value = _state.value.copy(
                                statusMessage = "Recovery Shard Captured",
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
                if (isUninitializedForDeepLink()) {
                    // Never sign with an empty keystore: stash the request so it
                    // auto-resumes (as a fresh approval prompt) after onboarding.
                    _state.value = _state.value.copy(
                        pendingPostOnboardingDeepLink = DeepLinkAction.AuthChallengeAction(intent.challenge),
                        pendingChallenge = null,
                        statusMessage = "Set Up Pocket Enclave First",
                        error = null
                    )
                } else if (unlockForChallengeInternal()) {
                    // Inline biometric unlock (when locked) completes first, then
                    // signing + POST /auth/mobile-verify/ proceed in the same dispatch.
                    executeApprovedChallengeInternal(intent.challenge, intent.persona)
                }
                // Unlock declined/failed: error already recorded, nothing is signed,
                // and the pending challenge stays available for a retry.
            }
            is EnclaveIntent.ApproveChallengeWithPassphrase -> {
                if (isUninitializedForDeepLink()) {
                    _state.value = _state.value.copy(
                        pendingPostOnboardingDeepLink = DeepLinkAction.AuthChallengeAction(intent.challenge),
                        pendingChallenge = null,
                        statusMessage = "Set Up Pocket Enclave First",
                        error = null
                    )
                } else if (unlockWithPassphraseInternal(intent.passphrase)) {
                    executeApprovedChallengeInternal(intent.challenge, intent.persona)
                }
            }
            is EnclaveIntent.SignManualChallenge -> {
                try {
                    val vp = manualSignChallengeUseCase.sign(intent.input, intent.persona)
                    _state.value = _state.value.copy(
                        manualSignerVpJson = manualSignChallengeUseCase.encodeVpJson(vp),
                        manualSignerStatusMessage = "VP signed for challenge ${vp.challenge} — copy it or submit with a full iyouauth://sign URI",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(
                        manualSignerVpJson = null,
                        manualSignerStatusMessage = e.message,
                        error = e
                    )
                } catch (e: Exception) {
                    val failure = EnclaveError.CryptoBridgeFailed(e.message ?: "Manual signing failed")
                    _state.value = _state.value.copy(
                        manualSignerVpJson = null,
                        manualSignerStatusMessage = failure.message,
                        error = failure
                    )
                }
            }
            is EnclaveIntent.SubmitManualChallenge -> {
                try {
                    val submission = manualSignChallengeUseCase.signAndSubmit(intent.input, intent.persona)
                    _state.value = _state.value.copy(
                        manualSignerVpJson = manualSignChallengeUseCase.encodeVpJson(submission.presentation),
                        manualSignerStatusMessage = if (submission.response.solved) {
                            "Submitted to /auth/mobile-verify/ — authentication solved"
                        } else {
                            "Submitted to /auth/mobile-verify/ — not solved"
                        },
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(
                        manualSignerVpJson = null,
                        manualSignerStatusMessage = e.message,
                        error = e
                    )
                } catch (e: Exception) {
                    val failure = EnclaveError.CryptoBridgeFailed(e.message ?: "Manual submit failed")
                    _state.value = _state.value.copy(
                        manualSignerVpJson = null,
                        manualSignerStatusMessage = failure.message,
                        error = failure
                    )
                }
            }
            is EnclaveIntent.DismissManualSignerResult -> {
                _state.value = _state.value.copy(
                    manualSignerVpJson = null,
                    manualSignerStatusMessage = null
                )
            }
            is EnclaveIntent.RejectChallenge -> {
                _state.value = _state.value.copy(
                    pendingChallenge = null,
                    postChallengeReturnUrl = null,
                    statusMessage = "Challenge Rejected"
                )
            }
            is EnclaveIntent.ClearPostChallengeReturnUrl -> {
                _state.value = _state.value.copy(postChallengeReturnUrl = null)
            }
            is EnclaveIntent.ApproveEventSign -> {
                if (isUninitializedForDeepLink()) {
                    _state.value = _state.value.copy(
                        pendingPostOnboardingDeepLink = DeepLinkAction.SignEventAction(intent.request),
                        pendingEventSignRequest = null,
                        statusMessage = "Set Up Pocket Enclave First",
                        error = null
                    )
                } else if (intent.persona.isRootAnchor || intent.persona.index <= 0L || intent.persona.level <= 0) {
                    _state.value = _state.value.copy(error = EnclaveError.RootAnchorRestricted)
                } else if (!intent.persona.active) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.InvalidChallengeUri("Cannot sign Nostr event with an archived persona")
                    )
                } else if (unlockForChallengeInternal()) {
                    executeApprovedEventSignInternal(intent.request, intent.persona)
                }
            }
            is EnclaveIntent.ApproveEventSignWithPassphrase -> {
                if (isUninitializedForDeepLink()) {
                    _state.value = _state.value.copy(
                        pendingPostOnboardingDeepLink = DeepLinkAction.SignEventAction(intent.request),
                        pendingEventSignRequest = null,
                        statusMessage = "Set Up Pocket Enclave First",
                        error = null
                    )
                } else if (intent.persona.isRootAnchor || intent.persona.index <= 0L || intent.persona.level <= 0) {
                    _state.value = _state.value.copy(error = EnclaveError.RootAnchorRestricted)
                } else if (!intent.persona.active) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.InvalidChallengeUri("Cannot sign Nostr event with an archived persona")
                    )
                } else if (unlockWithPassphraseInternal(intent.passphrase)) {
                    executeApprovedEventSignInternal(intent.request, intent.persona)
                }
            }
            is EnclaveIntent.RejectEventSign -> {
                _state.value = _state.value.copy(
                    pendingEventSignRequest = null,
                    statusMessage = "Event Signing Rejected"
                )
            }
            is EnclaveIntent.DismissEventSignResult -> {
                _state.value = _state.value.copy(lastSignedEventResult = null)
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
                _state.value = _state.value.copy(
                    status = nextStatus,
                    postChallengeReturnUrl = null,
                    lastApprovedChallengeReturnUrl = null,
                    lastApprovalWasStandalonePwaCaller = false
                )
            }
            is EnclaveIntent.ProbeRelay -> {
                val status = relayProber.probe(_state.value.activeRelayUrl)
                _state.value = _state.value.copy(relayStatus = status)
            }
            is EnclaveIntent.PurgeMemory -> {
                // `ON_STOP` continuity: an unexpired 5m/15m grace window (step-up
                // inactive) retains the session; immediate/expired/step-up zeroizes.
                val retained = sessionManager.purgeOnBackground()
                if (!retained && _state.value.status is EnclaveStatus.Unlocked) {
                    _state.value = _state.value.copy(status = EnclaveStatus.Locked)
                }
            }
            is EnclaveIntent.FlushHomeSyncOutbox -> {
                flushHomeSyncOutboxInternal()
            }
            is EnclaveIntent.ConfirmPersonaMerge -> {
                confirmPersonaMergeInternal(intent.selectedProfileIds)
            }
            is EnclaveIntent.DismissPersonaMerge -> {
                _state.value = _state.value.copy(pendingMergeCandidates = emptyList())
            }
            is EnclaveIntent.GenerateOfflineSyncQr -> {
                try {
                    val seed = sessionManager.getUnlockedSeed()
                    val payload = homeSyncFlushService.generateOfflineSyncQrPayload(
                        seed,
                        1L,
                        _state.value.pairedHomeDeviceDid?.trim().orEmpty()
                    )
                    if (payload != null) {
                        _state.value = _state.value.copy(
                            offlineSyncQrPayload = payload,
                            statusMessage = "Offline Sync QR Ready"
                        )
                    } else {
                        _state.value = _state.value.copy(
                            statusMessage = "Outbox is empty. No offline deltas."
                        )
                    }
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to generate offline QR"))
                }
            }
            is EnclaveIntent.DismissOfflineSyncQr -> {
                _state.value = _state.value.copy(offlineSyncQrPayload = null)
            }
            is EnclaveIntent.ImportCredential -> {
                try {
                    val cred = StoredCredential.parse(intent.vcJson)
                    val rootAnchorPersona = _state.value.availablePersonas.firstOrNull { it.isRootAnchor || it.index == 0L }
                    credentialStore.addCredential(cred, rootAnchorPersona?.didKey)

                    val syncItem = PendingSyncItem(
                        kind = SyncItemKind.CREDENTIAL_IMPORT,
                        payloadJson = cred.rawVcJson
                    )
                    homeSyncOutboxStore.enqueueItem(syncItem)

                    val updatedCreds = credentialStore.listCredentials(includeExpired = false)
                    _state.value = _state.value.copy(
                        pendingCredentialImport = null,
                        storedCredentials = updatedCreds,
                        pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                        statusMessage = "Verifiable Credential Imported",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to import credential"))
                }
            }
            is EnclaveIntent.DismissCredentialImport -> {
                _state.value = _state.value.copy(pendingCredentialImport = null)
            }
            is EnclaveIntent.DeleteStoredCredential -> {
                try {
                    credentialStore.removeCredential(intent.id)
                    val syncItem = PendingSyncItem(
                        kind = SyncItemKind.CREDENTIAL_DELETE,
                        payloadJson = intent.id
                    )
                    homeSyncOutboxStore.enqueueItem(syncItem)
                    val updatedCreds = credentialStore.listCredentials(includeExpired = false)
                    _state.value = _state.value.copy(
                        storedCredentials = updatedCreds,
                        pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                        statusMessage = "Credential Deleted",
                        error = null
                    )
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to delete credential"))
                }
            }
            is EnclaveIntent.LoadStoredCredentials -> {
                val creds = credentialStore.listCredentials(includeExpired = false)
                _state.value = _state.value.copy(storedCredentials = creds)
            }
            is EnclaveIntent.ApproveCredentialPresentation -> {
                try {
                    val persona = intent.persona
                    if (persona.isRootAnchor || persona.index == 0L) {
                        throw EnclaveError.AirGapViolation
                    }
                    val req = if (intent.request.challenge.isNotEmpty()) intent.request else _state.value.pendingCredentialPresentation
                        ?: throw EnclaveError.InvalidChallengeUri("No active presentation request")

                    val seed = sessionManager.getUnlockedSeed()
                    val matchingCred = credentialStore.listCredentials(includeExpired = false).firstOrNull {
                        it.credentialType == req.credentialType || it.credentialType.contains(req.credentialType)
                    }
                    val vcJson = matchingCred?.rawVcJson ?: """{"@context":["https://www.w3.org/2018/credentials/v1"],"type":["VerifiableCredential","${req.credentialType}"],"issuer":"${persona.didKey}","credentialSubject":{"id":"${persona.didKey}"}}"""

                    val signedVp = cryptoBridge.signCredentialPresentation(
                        rootSeed = seed,
                        derivationIndex = persona.index,
                        vcJson = vcJson,
                        challenge = req.challenge,
                        audience = req.callbackUrl
                    )

                    // Dispatch to callback URL if valid HTTP(S) URL
                    if (req.callbackUrl.startsWith("http://") || req.callbackUrl.startsWith("https://")) {
                        withContext(Dispatchers.IO) {
                            try {
                                val url = URL(req.callbackUrl)
                                val conn = (url.openConnection() as HttpURLConnection).apply {
                                    requestMethod = "POST"
                                    connectTimeout = 4000
                                    readTimeout = 4000
                                    doOutput = true
                                    setRequestProperty("Content-Type", "application/json")
                                }
                                val bodyJson = """{"vp":${json.encodeToString(signedVp)},"presentation":${json.encodeToString(signedVp)}}"""
                                conn.outputStream.use { os ->
                                    os.write(bodyJson.toByteArray(StandardCharsets.UTF_8))
                                }
                                conn.responseCode
                            } catch (_: Exception) {}
                        }
                    }

                    _state.value = _state.value.copy(
                        pendingCredentialPresentation = null,
                        statusMessage = "Presentation Dispatched to Callback",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Failed to sign presentation"))
                }
            }
            is EnclaveIntent.RejectCredentialPresentation -> {
                _state.value = _state.value.copy(pendingCredentialPresentation = null)
            }
            is EnclaveIntent.RevokeActiveWebSessions -> {
                _state.value = _state.value.copy(isRevokingSessions = true)
                try {
                    revokeActiveWebSessionsInternal(intent.passphrase)
                    _state.value = _state.value.copy(
                        isRevokingSessions = false,
                        sessionRevokeSuccess = true,
                        statusMessage = "All active web sessions revoked"
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(isRevokingSessions = false, error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(isRevokingSessions = false, error = EnclaveError.CryptoBridgeFailed(e.message ?: "Session revocation failed"))
                }
            }
            is EnclaveIntent.DismissSessionRevokeSuccess -> {
                _state.value = _state.value.copy(sessionRevokeSuccess = false)
            }
            is EnclaveIntent.PanicLock -> {
                panicLock()
            }
            is EnclaveIntent.ElevateStepUpLock -> {
                elevateStepUpLock()
            }
            is EnclaveIntent.UnpairAndWipeCompanion -> {
                unpairAndWipeCompanion()
            }
            is EnclaveIntent.IssueRecoveryShards -> {
                try {
                    val bundles = issueRecoveryShardsInternal(intent.passphrase)
                    _state.value = _state.value.copy(
                        recoveryShardBundles = bundles,
                        statusMessage = "Recovery Shards Issued",
                        error = null
                    )
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.CryptoBridgeFailed(e.message ?: "Shard issuance failed")
                    )
                }
            }
            is EnclaveIntent.RecoverFromShards -> {
                try {
                    recoverFromShardsInternal(intent.shareUris)
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.CryptoBridgeFailed(e.message ?: "Shard recovery failed")
                    )
                }
            }
            is EnclaveIntent.DismissRecoveryShards -> {
                _state.value = _state.value.copy(recoveryShardBundles = emptyList())
            }
            is EnclaveIntent.IngestRevocationEvent -> {
                try {
                    ingestRevocationEventInternal(intent.eventJson)
                } catch (e: EnclaveError) {
                    _state.value = _state.value.copy(error = e)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(
                        error = EnclaveError.InvalidChallengeUri(e.message ?: "Revocation ingestion failed")
                    )
                }
            }
        }
    }

    /**
     * True when no vault exists yet: explicitly [EnclaveStatus.Uninitialized], or still
     * [EnclaveStatus.Booting] (deep link landed before cold boot) with no seed stored.
     */
    private suspend fun isUninitializedForDeepLink(): Boolean {
        if (_state.value.status is EnclaveStatus.Uninitialized) return true
        if (_state.value.status !is EnclaveStatus.Booting) return false
        return try {
            !seedStore.hasStoredSeed()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Re-dispatch a deep link stashed during onboarding now that a vault exists.
     * Called at the end of every vault-establishing path (greenfield creation,
     * seed/manifest import, desktop pairing, dependent provisioning) so the
     * stashed payload opens its normal dialog exactly once. No-op when empty.
     */
    private fun resumePendingPostOnboardingDeepLinkInternal() {
        val action = _state.value.pendingPostOnboardingDeepLink ?: return
        _state.value = when (action) {
            is DeepLinkAction.AuthChallengeAction -> _state.value.copy(
                pendingPostOnboardingDeepLink = null,
                pendingChallenge = action.challenge,
                postChallengeReturnUrl = null,
                statusMessage = "Resumed sign-in request after Pocket Enclave setup",
                error = null
            )
            is DeepLinkAction.ContactAddAction -> _state.value.copy(
                pendingPostOnboardingDeepLink = null,
                pendingContactProposal = action.proposal,
                statusMessage = "Resumed contact request after Pocket Enclave setup",
                error = null
            )
            is DeepLinkAction.CredentialImportAction -> _state.value.copy(
                pendingPostOnboardingDeepLink = null,
                pendingCredentialImport = action.proposal,
                statusMessage = "Resumed credential import after Pocket Enclave setup",
                error = null
            )
            is DeepLinkAction.CredentialPresentAction -> _state.value.copy(
                pendingPostOnboardingDeepLink = null,
                pendingCredentialPresentation = action.request,
                statusMessage = "Resumed presentation request after Pocket Enclave setup",
                error = null
            )
            is DeepLinkAction.SignEventAction -> _state.value.copy(
                pendingPostOnboardingDeepLink = null,
                pendingEventSignRequest = action.request,
                lastSignedEventResult = null,
                statusMessage = "Resumed Nostr event signing request after Pocket Enclave setup",
                error = null
            )
        }
    }

    private suspend fun bootstrap() {
        val hasSeed = seedStore.hasStoredSeed()
        val endpoints = preferencesStore.getRelayEndpoints()
        val simple = preferencesStore.isSimpleMode()
        val hasCompletedGraceSetup = preferencesStore.hasCompletedGraceWindowSetup()
        val theme = preferencesStore.loadThemeMode()
        val accent = preferencesStore.loadAccentColor()
        val wallpaper = preferencesStore.loadBackgroundImageFilename()
        val pendingCount = homeSyncOutboxStore.listPendingItems().size
        val mode = seedStore.getUnlockMode()
        val storedCreds = credentialStore.listCredentials(includeExpired = false)
        val syncAppIcon = preferencesStore.isSyncAppIconToTheme()
        val isStepUpActive = preferencesStore.isStepUpLockActive()
        val pairedHomeDid = preferencesStore.loadPairedHomeDeviceDid()
        val hasWrapped = try { seedStore.loadWrappedPayload("check") != null } catch (_: Exception) { false }
        val hasConfiguredPin = mode.requiresPassphrase || hasWrapped
        sessionManager.setStepUpLockActive(isStepUpActive)

        // Cold-boot invariant: no root seed in the keystore means Uninitialized,
        // unless a delegated dependent leaf was provisioned without one (its
        // cached persona restores the Locked posture below, per spec §4.2).
        val hasDependentLeafCache = if (hasSeed) {
            _state.value.isDependentLeaf
        } else {
            _state.value.isDependentLeaf ||
                try {
                    personaCacheStore.loadCachedPersonas().any { it.isDependentLeaf }
                } catch (_: Exception) {
                    false
                }
        }

        if (!hasSeed && !hasDependentLeafCache) {
            _state.value = _state.value.copy(
                status = EnclaveStatus.Uninitialized,
                // Dialog-bound pendings must not surface on an empty keystore; a
                // deep link stashed pre-bootstrap survives via pendingPostOnboardingDeepLink.
                pendingChallenge = null,
                pendingEventSignRequest = null,
                lastSignedEventResult = null,
                pendingInvite = null,
                pendingContactProposal = null,
                pendingDisclosureCard = null,
                pendingCredentialImport = null,
                pendingCredentialPresentation = null,
                pendingMergeCandidates = emptyList(),
                unlockMode = mode,
                isSimpleMode = simple,
                hasCompletedGraceWindowSetup = hasCompletedGraceSetup,
                themeMode = theme,
                accentColor = accent,
                syncAppIconToTheme = syncAppIcon,
                isStepUpLockActive = isStepUpActive,
                hasConfiguredPin = hasConfiguredPin,
                pairedHomeDeviceDid = pairedHomeDid,
                backgroundImageFilename = wallpaper,
                pendingSyncCount = pendingCount,
                storedCredentials = storedCreds,
                relayEndpoints = endpoints,
                activeRelayUrl = endpoints.firstOrNull() ?: relayUrl
            )
        } else {
            val cachedPersonas = personaCacheStore.loadCachedPersonas()
            val hasDependentLeaf = cachedPersonas.any { it.isDependentLeaf }
            val active = cachedPersonas.firstOrNull { it.isPublicPersona }
                ?: cachedPersonas.firstOrNull { !it.isRootAnchor && it.active }
                ?: cachedPersonas.firstOrNull { !it.isRootAnchor }
                ?: Persona(level = 1, index = 1, didKey = "did:key:z6MkuLockedPlaceholder", label = "Public Persona")

            _state.value = _state.value.copy(
                status = EnclaveStatus.Locked,
                isDependentLeaf = if (hasDependentLeaf) true else _state.value.isDependentLeaf,
                hasBackedUpVault = if (hasDependentLeaf) true else _state.value.hasBackedUpVault,
                isUnbackedBannerDismissed = if (hasDependentLeaf) true else _state.value.isUnbackedBannerDismissed,
                hasCompletedGraceWindowSetup = hasCompletedGraceSetup,
                themeMode = theme,
                accentColor = accent,
                syncAppIconToTheme = syncAppIcon,
                isStepUpLockActive = isStepUpActive,
                hasConfiguredPin = hasConfiguredPin,
                pairedHomeDeviceDid = pairedHomeDid,
                backgroundImageFilename = wallpaper,
                pendingSyncCount = pendingCount,
                storedCredentials = storedCreds,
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

    /** PIN unlock ceremony shared by `UnlockWithPassphrase` and inline challenge approval. */
    private suspend fun unlockWithPassphraseInternal(passphrase: String): Boolean {
        return try {
            sessionManager.unlockWithPassphrase(
                passphrase = passphrase,
                seedStore = seedStore,
                authenticator = authenticator,
                cryptoBridge = cryptoBridge
            )
            val seed = sessionManager.getUnlockedSeed()
            loadPersonasInternal(seed)
            sessionManager.setStepUpLockActive(false)
            preferencesStore.saveStepUpLockActive(false)
            val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
            _state.value = _state.value.copy(
                status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
                isStepUpLockActive = false,
                statusMessage = "Enclave Unlocked",
                error = null
            )
            true
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
            false
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = EnclaveError.PairingDecryptionFailed(e.message ?: "Unlock failed"))
            false
        }
    }

    /**
     * Inline unlock ceremony for OOB challenge approval from a locked state.
     * An already-live session inside its grace window needs no ceremony; a
     * step-up/PIN-gated vault cannot be bypassed biometrically (the dialog
     * collects the PIN and uses `ApproveChallengeWithPassphrase` instead).
     */
    private suspend fun unlockForChallengeInternal(): Boolean {
        if (_state.value.status is EnclaveStatus.Unlocked && sessionManager.isUnlocked()) {
            return true
        }
        if (_state.value.isStepUpLockActive && _state.value.hasConfiguredPin) {
            _state.value = _state.value.copy(
                error = EnclaveError.CryptoBridgeFailed("Step-Up Protection Active: Passphrase required to unlock")
            )
            return false
        }
        if (_state.value.unlockMode.requiresPassphrase) {
            _state.value = _state.value.copy(
                error = EnclaveError.CryptoBridgeFailed("Passphrase required to unlock enclave")
            )
            return false
        }
        unlockEnclaveInternal()
        return _state.value.status is EnclaveStatus.Unlocked && _state.value.error == null
    }

    /** Signs an approved challenge and POSTs it; caller has already ensured an unlocked session. */
    private suspend fun executeApprovedChallengeInternal(challenge: AuthChallenge, persona: Persona) {
        try {
            val response = signChallengeUseCase.execute(challenge, persona)
            if (response.solved) {
                val returnUrl = buildPostChallengeReturnUrl(
                    challenge = challenge,
                    allowLoopbackHttp = deepLinkRouter.allowLoopbackHttp
                )
                _state.value = _state.value.copy(
                    pendingChallenge = null,
                    postChallengeReturnUrl = returnUrl,
                    lastApprovedChallengeReturnUrl = returnUrl,
                    // Standalone PWA callers get a manual "Open in Browser"
                    // fallback: the UI suppresses the auto-open (the PWA is
                    // already polling on its own isolated cookie jar) but the
                    // return URL survives.
                    lastApprovalWasStandalonePwaCaller = challenge.isStandalonePwaCaller,
                    status = EnclaveStatus.ChallengeSuccess(challenge.nextUrlString),
                    statusMessage = if (challenge.isStandalonePwaCaller) {
                        "Authentication Solved: Swipe back to your Home Screen app"
                    } else {
                        "Authentication Solved: Sovereign Tier Promoted"
                    },
                    error = null
                )
            }
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Sign error"))
        }
    }

    /** Signs an approved Nostr event, broadcasts to relay, and records SignedNostrEventResult. */
    private suspend fun executeApprovedEventSignInternal(
        request: NostrEventSignRequest,
        persona: Persona
    ) {
        try {
            if (persona.isRootAnchor || persona.index <= 0L || persona.level <= 0) {
                throw EnclaveError.RootAnchorRestricted
            }
            if (!persona.active) {
                throw EnclaveError.InvalidChallengeUri("Cannot sign Nostr event with an archived persona")
            }

            val seed = sessionManager.getUnlockedSeed()
            val signedEventJson = cryptoBridge.signNostrEvent(
                rootSeed = seed,
                derivationIndex = persona.index,
                unsignedEventJson = request.unsignedEventJson
            )
            val signedEventId = try {
                Json.parseToJsonElement(signedEventJson)
                    .jsonObject["id"]?.jsonPrimitive?.contentOrNull
                    ?.trim()?.takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            } ?: throw EnclaveError.CryptoBridgeFailed("Signed Nostr event missing canonical NIP-01 id")

            val targetRelays = request.relayUrl?.toString()?.let { listOf(it) }
                ?: _state.value.relayEndpoints.ifEmpty { listOf("wss://relay.iyou.me") }
            val published = homeSyncFlushService.broadcastEventAcrossRelays(
                eventJson = signedEventJson,
                relayEndpoints = targetRelays,
                timeoutSeconds = 4.0
            )

            val callbackUrl = request.returnUrlAppendingSignedEventId(signedEventId)
            val result = SignedNostrEventResult(
                signedEventJson = signedEventJson,
                signedEventId = signedEventId,
                returnUrl = callbackUrl,
                publishedToRelay = published
            )

            _state.value = _state.value.copy(
                pendingEventSignRequest = null,
                lastSignedEventResult = result,
                statusMessage = if (published) {
                    "Signed & Published ${request.kindDisplayTitle}"
                } else {
                    "Signed ${request.kindDisplayTitle}"
                },
                error = null
            )
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = EnclaveError.CryptoBridgeFailed(e.message ?: "Nostr event signing failed")
            )
        }
    }

    private suspend fun unlockEnclaveInternal() {
        if (_state.value.isStepUpLockActive && _state.value.hasConfiguredPin) {
            _state.value = _state.value.copy(
                error = EnclaveError.CryptoBridgeFailed("Step-Up Protection Active: Passphrase required to unlock")
            )
            return
        }
        try {
            if (_state.value.isDependentLeaf) {
                val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
                _state.value = _state.value.copy(
                    status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
                    isStepUpLockActive = false,
                    statusMessage = "Enclave Unlocked",
                    error = null
                )
                sessionManager.setStepUpLockActive(false)
                preferencesStore.saveStepUpLockActive(false)
                return
            }
            sessionManager.unlock(seedStore, authenticator)
            val seed = sessionManager.getUnlockedSeed()
            loadPersonasInternal(seed)
            sessionManager.setStepUpLockActive(false)
            preferencesStore.saveStepUpLockActive(false)
            val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
            _state.value = _state.value.copy(
                status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
                isStepUpLockActive = false,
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
        // Greenfield creation, `.iyoubackup`/social-recovery seed import, and
        // desktop pairing all funnel through here: resume any stashed deep link.
        resumePendingPostOnboardingDeepLinkInternal()
    }

    // MARK: - RFC-005 Guarded High-Stakes Operations (Disclosure Cards, Backup Export & Revocation)

    /**
     * Signs a Project Zero disclosure card (`Level0` or `Level0_5`).
     * Strictly fails closed with [EnclaveError.RootAnchorRestricted] when
     * operating as an RFC-005 dependent custody leaf (`isDependentLeaf`).
     */
    suspend fun signDisclosureCard(
        trustTier: String,
        disclosedIndices: List<Long>,
        recipientDid: String? = null
    ): String {
        if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
        val seed = sessionManager.getUnlockedSeed()
        return cryptoBridge.signDisclosureCard(
            rootSeed = seed,
            trustTier = trustTier,
            disclosedIndices = disclosedIndices,
            recipientDid = recipientDid
        )
    }

    /**
     * Exports an encrypted `.iyoubackup` master seed & vault archive.
     * Strictly fails closed with [EnclaveError.RootAnchorRestricted] when
     * operating as an RFC-005 dependent custody leaf (`isDependentLeaf`).
     */
    suspend fun exportVaultBackup(passphrase: String): String {
        if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
        val seed = sessionManager.getUnlockedSeed()
        val personasJson = json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(Persona.serializer()),
            _state.value.availablePersonas.sortedBy { it.index }
        )
        val contactsJson = contactStore.exportContactsJson()
        val encrypted = cryptoBridge.exportVaultBackup(
            rootSeed = seed,
            personasJson = personasJson,
            contactsJson = contactsJson,
            passphrase = passphrase
        )
        _state.value = _state.value.copy(hasBackedUpVault = true)
        return encrypted
    }

    /**
     * Ingests a signed Nostr `kind: 9113` attestation revocation event into
     * [ContactStore]. Throws on malformed/wrong-kind events (fail-closed).
     */
    suspend fun ingestRevocationEvent(eventJson: String): me.iyou.mobile.core.domain.models.PeerContact? =
        ingestRevocationEventInternal(eventJson)

    private suspend fun ingestRevocationEventInternal(eventJson: String): me.iyou.mobile.core.domain.models.PeerContact? {
        val revoked = contactStore.ingestRevocationEvent(eventJson)
        _state.value = _state.value.copy(
            statusMessage = revoked?.let { "Attestation Revoked: ${it.displayName}" } ?: _state.value.statusMessage,
            error = null
        )
        return revoked
    }

    // MARK: - 2-of-3 Inner Circle Social Recovery

    /**
     * Split the root seed into 3 sealed guardian shards. Requires >= 3
     * Level 0 Inner Circle contacts. Fails closed as a dependent leaf.
     * The unlocked in-memory seed is the sole source of shard material;
     * [passphrase] is accepted for parity with the step-up-authenticated UI
     * ceremony and is not mixed into the Shamir shares (Rust owns the math).
     */
    suspend fun issueRecoveryShards(passphrase: String? = null): List<RecoveryShardBundle> {
        val bundles = issueRecoveryShardsInternal(passphrase)
        _state.value = _state.value.copy(recoveryShardBundles = bundles)
        return bundles
    }

    private suspend fun issueRecoveryShardsInternal(passphrase: String?): List<RecoveryShardBundle> {
        if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
        val guardians = contactStore.listContacts()
            .filter { it.trustLevel == me.iyou.mobile.core.domain.models.PeerTrustLevel.LEVEL0 && !it.isRevoked }
        if (guardians.size < 3) {
            throw EnclaveError.CryptoBridgeFailed(
                "Recovery requires at least 3 active Inner Circle (Level 0) contacts."
            )
        }
        val seed = sessionManager.getUnlockedSeed()
        val selected = guardians.take(3)
        val shares = cryptoBridge.splitRootSeedShards(seed, selected.map { it.peerId })
        return selected.mapIndexed { index, guardian ->
            val bundle = shares[index]
            RecoveryShardBundle(
                guardianDid = guardian.peerId,
                encryptedBundle = bundle,
                shareUri = "iyourecover://shard?bundle=$bundle"
            )
        }
    }

    /**
     * Reconstruct the 32-byte root seed from any 2 presented guardian shards
     * and import it as the active vault. Fails closed as a dependent leaf,
     * on fewer than 2 shards, and on malformed/tampered/inconsistent shares.
     */
    suspend fun recoverFromShards(shareUris: List<String>) {
        recoverFromShardsInternal(shareUris)
    }

    private suspend fun recoverFromShardsInternal(shareUris: List<String>) {
        if (_state.value.isDependentLeaf) throw EnclaveError.RootAnchorRestricted
        if (shareUris.size < 2) {
            throw EnclaveError.CryptoBridgeFailed("At least 2 guardian shards are required")
        }
        val seedBytes = cryptoBridge.reconstructRootSeedFromShards(shareUris)
        importSeedInternal(seedBytes)
    }

    private suspend fun updatePersonaProfileInternal(
        didKey: String,
        newLabel: String,
        handle: String?
    ) {
        try {
            var existing = _state.value.availablePersonas.firstOrNull { it.didKey == didKey }
            if (existing == null) {
                existing = personaCacheStore.loadCachedPersonas().firstOrNull { it.didKey == didKey }
            }
            if (existing == null) {
                // Explicitly reject Level 0 DID even if not present in cached signable personas
                val rootDid = try {
                    val seed = sessionManager.getUnlockedSeed()
                    cryptoBridge.derivePersona(seed, 0).didKey
                } catch (_: Exception) {
                    null
                }
                if (rootDid != null && rootDid == didKey) {
                    throw EnclaveError.RootAnchorRestricted
                }
                throw EnclaveError.InvalidChallengeUri("Persona not found for DID $didKey")
            }
            if (existing.isRootAnchor || existing.index < 1L) {
                throw EnclaveError.RootAnchorRestricted
            }

            val (cleanHandle, derivedNip05) = Persona.normalizeHandle(handle)
            val trimmedLabel = newLabel.trim()
            val finalLabel = if (trimmedLabel.isEmpty()) existing.label else trimmedLabel

            personaCacheStore.updatePersonaProfile(
                didKey = didKey,
                newLabel = finalLabel,
                handle = cleanHandle,
                nip05 = derivedNip05
            )

            val updated = existing.copy(
                label = finalLabel,
                handle = cleanHandle,
                nip05 = derivedNip05
            )

            val updatedPersonas = _state.value.availablePersonas.map { p ->
                if (p.didKey == didKey) updated else p
            }
            val updatedActive = if (_state.value.activePersona.didKey == didKey) updated else _state.value.activePersona

            if (updated.index >= 2L) {
                homeSyncOutboxStore.enqueuePersonaUpdate(updated)
            }

            _state.value = _state.value.copy(
                availablePersonas = updatedPersonas,
                activePersona = updatedActive,
                pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                statusMessage = "Persona Profile Updated",
                error = null
            )
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = EnclaveError.CryptoBridgeFailed(e.message ?: "Update profile failed"))
        }
    }

    private suspend fun setPersonaActiveInternal(didKey: String, targetActive: Boolean) {
        try {
            var existing = _state.value.availablePersonas.firstOrNull { it.didKey == didKey }
            if (existing == null) {
                existing = personaCacheStore.loadCachedPersonas().firstOrNull { it.didKey == didKey }
            }
            if (existing == null) {
                // Explicitly reject Level 0 DID even though Level 0 is excluded from cached signable personas.
                val rootDid = try {
                    val seed = sessionManager.getUnlockedSeed()
                    cryptoBridge.derivePersona(seed, 0).didKey
                } catch (_: Exception) {
                    null
                }
                if (rootDid != null && rootDid == didKey) {
                    throw EnclaveError.RootAnchorRestricted
                }
                throw EnclaveError.InvalidChallengeUri("Persona not found for DID $didKey")
            }
            if (existing.isRootAnchor || existing.index == 0L || existing.level == 0) {
                throw EnclaveError.RootAnchorRestricted
            }
            if (existing.isPublicPersona || existing.index == 1L || existing.level == 1) {
                throw EnclaveError.CryptoBridgeFailed(
                    "Primary Identity (Level 1) cannot be archived or restored."
                )
            }

            personaCacheStore.setPersonaActive(didKey = didKey, active = targetActive)

            val updatedTarget = existing.copy(active = targetActive)
            val updatedPersonas = if (_state.value.availablePersonas.any { it.didKey == didKey }) {
                _state.value.availablePersonas.map { p ->
                    if (p.didKey == didKey) updatedTarget else p
                }
            } else {
                personaCacheStore.loadCachedPersonas()
            }

            val updatedActive = if (!targetActive && _state.value.activePersona.didKey == didKey) {
                updatedPersonas.firstOrNull { it.isPublicPersona }
                    ?: updatedPersonas.firstOrNull { !it.isRootAnchor && it.index == 1L }
                    ?: updatedPersonas.firstOrNull { !it.isRootAnchor && it.active }
                    ?: _state.value.activePersona
            } else if (targetActive && _state.value.activePersona.didKey == didKey) {
                updatedTarget
            } else {
                _state.value.activePersona
            }

            homeSyncOutboxStore.enqueuePersonaUpdate(updatedTarget)

            _state.value = _state.value.copy(
                availablePersonas = updatedPersonas,
                activePersona = updatedActive,
                pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                statusMessage = if (targetActive) {
                    "Restored ${updatedTarget.label}"
                } else {
                    "Archived ${updatedTarget.label}"
                },
                error = null
            )
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = EnclaveError.CryptoBridgeFailed(
                    e.message ?: if (targetActive) "Restore persona failed" else "Archive persona failed"
                )
            )
        }
    }

    private suspend fun flushHomeSyncOutboxInternal(
        recentlyPushedProfileIds: Set<String> = emptySet()
    ) {
        _state.value = _state.value.copy(isSyncingOutbox = true)
        try {
            val seed = sessionManager.getUnlockedSeed()

            // Push (isolated): drain the signed outbox to iyou_home first. A
            // push failure must never abort the pull below — the pull is what
            // self-heals personas after a reinstall, when no home is paired yet.
            val targetHome = _state.value.pairedHomeDeviceDid?.trim().orEmpty()
            var pushMessage = "Outbox empty"
            var pushFailedCount = 0
            var pushAwaitingAckCount = 0
            var pushRejectionError: String? = null
            var pushFailure: String? = null
            var offlineSyncQrPayload: String? = null
            val pushSkippedNoHome = targetHome.isEmpty()
            if (pushSkippedNoHome) {
                // Skip cleanly: never address a delta `p` tag to this device.
                pushMessage = "push skipped (no paired home device)"
            } else {
                try {
                    val result = homeSyncFlushService.flushOutbox(
                        seed = seed,
                        deviceDerivationIndex = 1L,
                        targetHomeDid = targetHome,
                        relayEndpoints = _state.value.relayEndpoints,
                        timeoutSeconds = 12.0
                    )
                    pushFailedCount = result.remainingCount
                    pushAwaitingAckCount = result.awaitingAckCount
                    pushRejectionError = result.rejectionError
                    offlineSyncQrPayload = result.offlinePayloadUri
                    // Relay-accepted but desktop-unconfirmed deltas stay queued
                    // and say so explicitly; the message comes from the flush
                    // service ("Sent to relay — awaiting iyou_home confirmation
                    // (keep desktop unlocked or use Offline Sync QR)").
                    pushMessage = if (result.remainingCount > 0 || result.flushedCount > 0 || result.awaitingAckCount > 0) {
                        result.message
                    } else {
                        "Outbox empty"
                    }
                } catch (e: Exception) {
                    pushFailure = e.message ?: "push failed"
                    pushMessage = "push failed: $pushFailure"
                }
            }
            val pendingUnpushed = pushSkippedNoHome && homeSyncOutboxStore.listPendingItems().isNotEmpty()
            // Items retained as awaiting-desktop-ack / desktop-rejected are
            // queued but NOT converged: they block `lastSyncedAt` below while
            // the manifest pull still runs. The awaiting message must stay
            // visible so the user knows to keep the desktop unlocked or use
            // the Offline Sync QR.
            val pushAwaitingDesktopAck = pushAwaitingAckCount > 0
            if (pushAwaitingDesktopAck && pushRejectionError == null) {
                pushMessage = "Sent to relay — awaiting iyou_home confirmation (keep desktop unlocked or use Offline Sync QR)"
            }

            // Pull (always runs when the seed is unlocked): fetch the latest
            // kind 30078 manifest sync addressed to the Level 1 device DID and
            // reconcile. Not gated on `pairedHomeDeviceDid` — after a reinstall
            // the preferences file (and with it the paired home DID) is gone
            // while the Keystore root seed survives, so this pull is the
            // post-reinstall self-heal path for Level 2+ personas.
            val deviceDid = _state.value.availablePersonas.firstOrNull { it.index == 1L }?.didKey
                ?: _state.value.activePersona.didKey
            val pullOutcome = homeSyncFlushService.pullLatestManifestSync(
                seed = seed,
                deviceDid = deviceDid,
                relayEndpoints = _state.value.relayEndpoints,
                timeoutSeconds = 12.0
            )
            var pullFailure: String? = null
            var pullApplied = false
            when (pullOutcome) {
                is me.iyou.mobile.core.network.ManifestPullOutcome.Applied -> {
                    pullApplied = true
                    // Post-reinstall recovery: if the sealed manifest carries the
                    // home DID and none is currently paired, restore it so the UI
                    // exits standalone mode and outbound deltas can push again
                    // without re-pairing.
                    if (_state.value.pairedHomeDeviceDid == null && !_state.value.isDependentLeaf) {
                        val homeDid = pullOutcome.payload.homeDeviceDid?.trim()?.takeIf { it.isNotEmpty() }
                        if (homeDid != null) {
                            preferencesStore.savePairedHomeDeviceDid(homeDid)
                            _state.value = _state.value.copy(pairedHomeDeviceDid = homeDid)
                        }
                    }
                    refreshPersonasFromManifestInternal(
                        manifestPersonas = pullOutcome.payload.personas,
                        removedProfileIds = pullOutcome.payload.removedProfileIds,
                        detectMergeCandidates = true,
                        excludeFromMergeCandidates = recentlyPushedProfileIds
                    )
                }
                is me.iyou.mobile.core.network.ManifestPullOutcome.NoManifest -> Unit
                is me.iyou.mobile.core.network.ManifestPullOutcome.Failed -> {
                    pullFailure = pullOutcome.message
                }
            }

            val fullySuccessful = pushFailedCount == 0 && pushFailure == null &&
                pullFailure == null && !pendingUnpushed &&
                !pushAwaitingDesktopAck && pushRejectionError == null
            if (fullySuccessful) {
                // Only a fully successful push+pull advances "Last synced".
                val pullPart = if (pullApplied) {
                    "pulled manifest from iyou_home"
                } else {
                    "no new manifest from iyou_home"
                }
                _state.value = _state.value.copy(
                    isSyncingOutbox = false,
                    lastSyncedAt = System.currentTimeMillis(),
                    pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                    offlineSyncQrPayload = offlineSyncQrPayload,
                    statusMessage = "$pushMessage · $pullPart",
                    error = null
                )
            } else {
                val pullPart = pullFailure?.let { "manifest pull failed: $it" }
                    ?: if (pullApplied) "pulled manifest from iyou_home" else "manifest pull skipped"
                _state.value = _state.value.copy(
                    isSyncingOutbox = false,
                    pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                    offlineSyncQrPayload = offlineSyncQrPayload,
                    statusMessage = "$pushMessage · $pullPart (partial sync)"
                )
            }
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(isSyncingOutbox = false, error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                isSyncingOutbox = false,
                error = EnclaveError.CryptoBridgeFailed(e.message ?: "Sync flush failed")
            )
        }
    }

    private suspend fun confirmPersonaMergeInternal(selectedProfileIds: Set<String>) {
        val candidates = _state.value.pendingMergeCandidates
            .filter { !it.isRootAnchor && it.index >= 2L && it.level > 0 }
        if (candidates.isEmpty()) {
            _state.value = _state.value.copy(pendingMergeCandidates = emptyList())
            return
        }

        val selected = candidates.filter { it.profileId in selectedProfileIds }
        val unselectedIds = candidates
            .filter { it.profileId !in selectedProfileIds }
            .map { it.profileId }

        try {
            // 1. Remove unselected local candidates from PersonaCacheStore and drop any
            //    matching pending persona_update items so they are never pushed to desktop.
            var updatedPersonas = _state.value.availablePersonas
            if (unselectedIds.isNotEmpty()) {
                updatedPersonas = personaCacheStore.removePersonas(unselectedIds)
                val unselectedSet = unselectedIds.toSet()
                val pending = homeSyncOutboxStore.listPendingItems()
                for (item in pending) {
                    if (item.kind == SyncItemKind.PERSONA_UPDATE) {
                        val pid = extractPersonaUpdateProfileId(item)
                        if (pid != null && pid in unselectedSet) {
                            homeSyncOutboxStore.markItemDelivered(item.id)
                        }
                    }
                }
            }

            // 2. Enqueue PendingSyncItem.personaUpdate deltas for selected candidates,
            //    deduplicating by profileId against existing outbox items and each other.
            val existingQueuedProfileIds = homeSyncOutboxStore.listPendingItems()
                .filter { it.kind == SyncItemKind.PERSONA_UPDATE }
                .mapNotNull { extractPersonaUpdateProfileId(it) }
                .toMutableSet()

            val selectedDistinctIds = mutableSetOf<String>()
            for (candidate in selected) {
                if (candidate.isRootAnchor || candidate.index <= 0L || candidate.level <= 0) continue
                selectedDistinctIds.add(candidate.profileId)
                if (existingQueuedProfileIds.add(candidate.profileId)) {
                    homeSyncOutboxStore.enqueuePersonaUpdate(candidate)
                }
            }

            val previousActive = _state.value.activePersona
            val matchingActive = updatedPersonas.firstOrNull { it.profileId == previousActive.profileId }
                ?: updatedPersonas.firstOrNull {
                    it.didKey == previousActive.didKey || it.index == previousActive.index
                }
                ?: updatedPersonas.firstOrNull { it.isPublicPersona }
                ?: updatedPersonas.firstOrNull()
                ?: previousActive

            _state.value = _state.value.copy(
                availablePersonas = updatedPersonas,
                activePersona = matchingActive,
                pendingMergeCandidates = emptyList(),
                pendingSyncCount = homeSyncOutboxStore.listPendingItems().size,
                statusMessage = if (selectedDistinctIds.isEmpty()) {
                    "Kept desktop personas (${unselectedIds.size} local burner(s) removed)"
                } else {
                    "Merging ${selectedDistinctIds.size} local burner(s) with iyou_home..."
                },
                error = null
            )

            // 3. Execute push-then-pull sync cycle when selected candidates exist so
            //    iyou_home allocates max + 1 for colliding burners and returns the unified manifest.
            if (selectedDistinctIds.isNotEmpty()) {
                flushHomeSyncOutboxInternal(recentlyPushedProfileIds = selectedDistinctIds)
            }
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = EnclaveError.CryptoBridgeFailed(e.message ?: "Persona merge failed")
            )
        }
    }

    private fun extractPersonaUpdateProfileId(item: PendingSyncItem): String? {
        return try {
            Json.parseToJsonElement(item.payloadJson)
                .jsonObject["profile_id"]?.jsonPrimitive?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun refreshPersonasFromManifestInternal(
        manifestPersonas: List<PairingManifestPersona>,
        removedProfileIds: List<String> = emptyList(),
        detectMergeCandidates: Boolean = true,
        excludeFromMergeCandidates: Set<String> = emptySet()
    ) {
        val existingPersonas = try {
            personaCacheStore.loadCachedPersonas().ifEmpty { _state.value.availablePersonas }
        } catch (_: Exception) {
            _state.value.availablePersonas
        }
        val unlockedSeed = try { sessionManager.getUnlockedSeed() } catch (_: Exception) { null }
        val incoming = mutableListOf<Persona>()

        for (p in manifestPersonas) {
            if (p.derivationIndex <= 0L || p.level <= 0L) continue // Strictly exclude Level 0
            val (cleanHandle, resolvedNip05) = Persona.sanitizeInboundHandle(p.handle, p.nip05)
            val manifestProfileId = p.profileId.trim().takeIf { it.isNotEmpty() }

            val derived = if (unlockedSeed != null) {
                try { cryptoBridge.derivePersona(unlockedSeed, p.derivationIndex) } catch (_: Exception) { null }
            } else null

            if (derived != null) {
                val label = p.name.trim().ifEmpty { derived.label }
                incoming.add(
                    Persona(
                        level = derived.level,
                        index = derived.index,
                        didKey = derived.didKey,
                        label = label,
                        handle = cleanHandle,
                        nip05 = resolvedNip05,
                        isDependentLeaf = false,
                        nostrPubkeyHex = derived.nostrPubkeyHex,
                        active = p.active,
                        profileId = manifestProfileId ?: Persona.defaultProfileId(p.derivationIndex)
                    )
                )
            } else if (!p.didKey.isNullOrEmpty()) {
                // Locked-seed path: retain the persona from manifest-carried
                // identity instead of dropping newly added/re-indexed burners.
                val existing = existingPersonas.firstOrNull {
                    manifestProfileId != null && it.profileId == manifestProfileId
                } ?: if (p.derivationIndex == 1L) {
                    existingPersonas.firstOrNull { it.index == 1L }
                } else {
                    null
                }
                val label = p.name.trim().ifEmpty {
                    existing?.label ?: "Contextual Persona (L${p.derivationIndex})"
                }
                incoming.add(
                    Persona(
                        level = p.level.toInt(),
                        index = p.derivationIndex,
                        didKey = p.didKey,
                        label = label,
                        handle = cleanHandle,
                        nip05 = resolvedNip05,
                        isDependentLeaf = false,
                        nostrPubkeyHex = p.nostrPubkeyHex ?: existing?.nostrPubkeyHex,
                        active = p.active,
                        profileId = manifestProfileId ?: existing?.profileId
                            ?: Persona.defaultProfileId(p.derivationIndex)
                    )
                )
            } else {
                val existing = existingPersonas.firstOrNull {
                    manifestProfileId != null && it.profileId == manifestProfileId
                } ?: if (p.derivationIndex == 1L) {
                    existingPersonas.firstOrNull { it.index == 1L }
                } else {
                    null
                }
                if (existing != null) {
                    val label = p.name.trim().ifEmpty { existing.label }
                    incoming.add(
                        existing.copy(
                            index = p.derivationIndex,
                            label = label,
                            handle = cleanHandle,
                            nip05 = resolvedNip05,
                            active = p.active,
                            profileId = manifestProfileId ?: existing.profileId
                        )
                    )
                }
            }
        }

        var refreshed: List<Persona>? = null
        var unsyncedLocal: List<Persona> = emptyList()
        if (incoming.isNotEmpty()) {
            val upsertResult = personaCacheStore.upsertManifestPersonas(
                incoming = incoming,
                replaceAll = false,
                removedProfileIds = removedProfileIds
            )
            refreshed = upsertResult.personas
            unsyncedLocal = upsertResult.unsyncedLocalPersonas
        } else if (removedProfileIds.isNotEmpty()) {
            refreshed = personaCacheStore.removePersonas(removedProfileIds)
        }
        if (refreshed.isNullOrEmpty()) return

        val previousActive = _state.value.activePersona
        val matchingActive = refreshed.firstOrNull { it.profileId == previousActive.profileId && it.active }
            ?: refreshed.firstOrNull {
                (it.didKey == previousActive.didKey || it.index == previousActive.index) && it.active
            }
            ?: refreshed.firstOrNull { it.isPublicPersona }
            ?: refreshed.firstOrNull { !it.isRootAnchor && it.active }
            ?: refreshed.firstOrNull()
            ?: previousActive

        val nextMergeCandidates = when {
            incoming.isNotEmpty() && detectMergeCandidates && !_state.value.pairedHomeDeviceDid.isNullOrBlank() -> {
                unsyncedLocal.filter {
                    !it.isRootAnchor &&
                        it.level > 0 &&
                        it.index >= 2L &&
                        it.profileId !in excludeFromMergeCandidates
                }
            }
            incoming.isNotEmpty() -> emptyList()
            removedProfileIds.isNotEmpty() -> {
                val removedSet = removedProfileIds.toSet()
                _state.value.pendingMergeCandidates.filter { it.profileId !in removedSet }
            }
            else -> _state.value.pendingMergeCandidates
        }

        _state.value = _state.value.copy(
            availablePersonas = refreshed,
            activePersona = matchingActive,
            pendingMergeCandidates = nextMergeCandidates,
            statusMessage = "Personas Refreshed",
            error = null
        )
    }

    /**
     * Decodes and applies an offline manifest-sync QR payload
     * (`iyouhome://manifest-sync?payload=...`): base64/base64url envelope JSON
     * -> Rust `decryptManifestSync` -> `refreshPersonasFromManifest`.
     */
    private suspend fun applyManifestSyncPayloadUriInternal(rawPayload: String) {
        val envelopeJson = decodeManifestSyncEnvelope(rawPayload)
        if (envelopeJson == null) {
            _state.value = _state.value.copy(
                error = EnclaveError.InvalidChallengeUri("Malformed manifest-sync payload"),
                statusMessage = "Manifest Sync QR Invalid"
            )
            return
        }
        try {
            val seed = sessionManager.getUnlockedSeed()
            val payload = cryptoBridge.decryptManifestSync(seed, envelopeJson)
            if (_state.value.pairedHomeDeviceDid == null && !_state.value.isDependentLeaf) {
                val homeDid = payload.homeDeviceDid?.trim()?.takeIf { it.isNotEmpty() }
                if (homeDid != null) {
                    preferencesStore.savePairedHomeDeviceDid(homeDid)
                    _state.value = _state.value.copy(pairedHomeDeviceDid = homeDid)
                }
            }
            refreshPersonasFromManifestInternal(payload.personas, payload.removedProfileIds)
            _state.value = _state.value.copy(
                statusMessage = "Manifest Sync Applied (${payload.personas.size} persona(s))",
                error = null
            )
        } catch (e: EnclaveError) {
            _state.value = _state.value.copy(error = e, statusMessage = "Manifest Sync Failed")
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = EnclaveError.PairingDecryptionFailed(e.message ?: "Manifest sync failed"),
                statusMessage = "Manifest Sync Failed"
            )
        }
    }

    companion object {
        /**
         * Builds the browser-handoff return URL after an OOB challenge verifies
         * with HTTP 200.
         *
         * Format: `{idpOrigin}/auth/mobile-return/{challengeString}/` (appending
         * `?next={encoded_next}` when a valid `challenge.nextUrl` is present),
         * or falls back to `validatedNext ?: idpOrigin`. Enforces
         * [DeepLinkRouter.validateOrigin] so insecure HTTP targets fail closed
         * (`null` for an invalid origin; an invalid `next` is stripped, keeping
         * the clean HTTPS mobile-return URL).
         */
        fun buildPostChallengeReturnUrl(
            challenge: AuthChallenge,
            allowLoopbackHttp: Boolean = false
        ): String? {
            val origin = try {
                challenge.idpOrigin
            } catch (_: Exception) {
                return null
            }
            try {
                DeepLinkRouter.validateOrigin(origin, allowLoopbackHttp)
            } catch (_: Exception) {
                return null
            }

            val validatedNext = challenge.nextUrl?.takeIf { next ->
                try {
                    DeepLinkRouter.validateOrigin(next, allowLoopbackHttp)
                    true
                } catch (_: Exception) {
                    false
                }
            }

            val cleanChallenge = challenge.challengeIdString.trim()
            if (cleanChallenge.isNotEmpty()) {
                val basePath = origin.path.orEmpty().let {
                    if (it.endsWith("/")) it.dropLast(1) else it
                }
                val encodedChallenge = percentEncodePathSegment(cleanChallenge)
                val query = validatedNext?.let { "?next=${percentEncodeRfc3986Unreserved(it.toString())}" } ?: ""
                val constructed = StringBuilder()
                    .append(origin.scheme)
                    .append("://")
                    .append(origin.authority)
                    .append(basePath)
                    .append("/auth/mobile-return/")
                    .append(encodedChallenge)
                    .append("/")
                    .append(query)
                    .toString()
                val valid = try {
                    DeepLinkRouter.validateOrigin(java.net.URI.create(constructed), allowLoopbackHttp)
                    true
                } catch (_: Exception) {
                    false
                }
                if (valid) return constructed
            }

            return validatedNext?.toString() ?: origin.toString()
        }

        /** RFC 3986 path-segment encoding (unreserved + sub-delims minus `/`). */
        private fun percentEncodePathSegment(value: String): String {
            val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~!$&'()*+,;=:@"
            return percentEncode(value, allowed)
        }

        /** RFC 3986 unreserved-only encoding used for the `?next=` query value. */
        private fun percentEncodeRfc3986Unreserved(value: String): String {
            val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
            return percentEncode(value, allowed)
        }

        private fun percentEncode(value: String, allowedChars: String): String {
            val allowed = allowedChars.toSet()
            val out = StringBuilder()
            for (byte in value.toByteArray(StandardCharsets.UTF_8)) {
                val unsigned = byte.toInt() and 0xFF
                val ch = unsigned.toChar()
                if (unsigned < 128 && allowed.contains(ch)) {
                    out.append(ch)
                } else {
                    out.append('%').append("%02X".format(unsigned))
                }
            }
            return out.toString()
        }

        /** Accepts raw envelope JSON or base64/base64url-encoded envelope JSON. */
        fun decodeManifestSyncEnvelope(rawPayload: String): String? {
            val trimmed = rawPayload.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("{")) return trimmed
            var base64 = trimmed.replace("-", "+").replace("_", "/")
            while (base64.length % 4 != 0) base64 += "="
            val decoded = try {
                String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
            } catch (_: Exception) {
                return null
            }
            return decoded.trim().takeIf { it.startsWith("{") }
        }
    }

    private suspend fun importManifestInternal(
        manifest: PairedVaultManifest,
        pairedHomeDeviceDid: String? = null
    ) {
        val buffer = SecureSeedBuffer(manifest.rootSeed)
        val existingCached = try { personaCacheStore.loadCachedPersonas() } catch (_: Exception) { emptyList() }
        val newL1 = try { cryptoBridge.derivePersona(buffer, 1) } catch (_: Exception) { null }
        val isSameRoot = newL1 != null && existingCached.firstOrNull { it.index == 1L }?.didKey == newL1.didKey

        sessionManager.storeSeed(buffer, seedStore)

        // Hydrate / refresh personas from manifest in place (strictly excluding Level 0)
        val manifestPersonas = mutableListOf<Persona>()
        var unsyncedLocalBurners: List<Persona> = emptyList()
        if (manifest.personas.isNotEmpty()) {
            for (p in manifest.personas) {
                if (p.derivationIndex <= 0L || p.level <= 0L) continue
                try {
                    val derived = cryptoBridge.derivePersona(buffer, p.derivationIndex)
                    val label = p.name.trim().ifEmpty { derived.label }
                    val (cleanHandle, resolvedNip05) = Persona.sanitizeInboundHandle(p.handle, p.nip05)
                    manifestPersonas.add(
                        Persona(
                            level = derived.level,
                            index = derived.index,
                            didKey = derived.didKey,
                            label = label,
                            handle = cleanHandle,
                            nip05 = resolvedNip05,
                            isDependentLeaf = false,
                            nostrPubkeyHex = derived.nostrPubkeyHex,
                            active = p.active,
                            profileId = p.profileId.trim().takeIf { it.isNotEmpty() }
                                ?: Persona.defaultProfileId(p.derivationIndex)
                        )
                    )
                } catch (_: Exception) {}
            }
            if (manifestPersonas.isNotEmpty()) {
                val upsertResult = personaCacheStore.upsertManifestPersonas(
                    incoming = manifestPersonas,
                    replaceAll = !isSameRoot
                )
                unsyncedLocalBurners = upsertResult.unsyncedLocalPersonas
            }
        } else if (!isSameRoot) {
            personaCacheStore.clearCachedPersonas()
        }

        // Hydrate contacts from manifest
        for (cJson in manifest.contactsJson) {
            try {
                val contact = json.decodeFromString<PeerContact>(cJson)
                contactStore.addContact(contact)
            } catch (_: Exception) {}
        }

        // Hydrate credentials from manifest (strictly excluding Level 0)
        val rootAnchorPersona = try { cryptoBridge.derivePersona(buffer, 0) } catch (_: Exception) { null }
        val rootAnchorDid = rootAnchorPersona?.didKey
        for (credJson in manifest.credentialsJson) {
            try {
                val cred = StoredCredential.parse(credJson)
                credentialStore.addCredential(cred, rootAnchorDid)
            } catch (_: Exception) {}
        }

        loadPersonasInternal(buffer)

        val activeFromManifest = manifestPersonas.firstOrNull { it.active }?.let { mp ->
            _state.value.availablePersonas.firstOrNull { it.profileId == mp.profileId }
                ?: _state.value.availablePersonas.firstOrNull { it.didKey == mp.didKey }
        }
        val normalizedHomeDid = pairedHomeDeviceDid?.trim()?.takeIf { it.isNotEmpty() }
        if (normalizedHomeDid != null) {
            preferencesStore.savePairedHomeDeviceDid(normalizedHomeDid)
        }
        val effectiveHomeDid = normalizedHomeDid ?: _state.value.pairedHomeDeviceDid
        val mergeCandidates = if (!effectiveHomeDid.isNullOrBlank()) {
            unsyncedLocalBurners.filter { !it.isRootAnchor && it.level > 0 && it.index >= 2L }
        } else {
            emptyList()
        }

        val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
        _state.value = _state.value.copy(
            status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
            activePersona = activeFromManifest ?: _state.value.activePersona,
            pairedHomeDeviceDid = effectiveHomeDid,
            pendingMergeCandidates = mergeCandidates,
            storedCredentials = credentialStore.listCredentials(includeExpired = false),
            statusMessage = "Paired Vault Manifest V2 Hydrated",
            error = null
        )
        // `PairingManifestV2` pairing and `.iyoubackup` restore land here.
        resumePendingPostOnboardingDeepLinkInternal()
    }

    private suspend fun importDependentLeafInternal(bundle: DependentProvisioningBundle) {
        val leafPersona = Persona(
            level = 1,
            index = 1,
            didKey = bundle.did,
            label = bundle.petname,
            isDependentLeaf = true,
            nostrPubkeyHex = bundle.nostrPubkeyHex
        )

        personaCacheStore.saveCachedPersonas(listOf(leafPersona))

        val expiresAt = System.currentTimeMillis() + _state.value.graceWindow.seconds * 1000L
        _state.value = _state.value.copy(
            isDependentLeaf = true,
            guardianDid = bundle.guardianDid?.trim()?.takeIf { it.isNotEmpty() },
            hasBackedUpVault = true,
            isUnbackedBannerDismissed = true,
            availablePersonas = listOf(leafPersona),
            activePersona = leafPersona,
            status = EnclaveStatus.Unlocked(expiresAtEpochMs = expiresAt),
            statusMessage = "Dependent Leaf Provisioned: ${bundle.petname}",
            error = null
        )
        resumePendingPostOnboardingDeepLinkInternal()
    }

    private suspend fun loadPersonasInternal(seed: SecureSeedBuffer) {
        val cached = try { personaCacheStore.loadCachedPersonas() } catch (_: Exception) { emptyList() }

        // Level 1: Public Persona (default signer)
        val l1Base = cryptoBridge.derivePersona(seed, 1)
        val l1Cached = cached.firstOrNull { it.didKey == l1Base.didKey || it.index == 1L }
        val l1Label = l1Cached?.label ?: l1Base.label
        val l1 = Persona(
            level = l1Base.level,
            index = l1Base.index,
            didKey = l1Base.didKey,
            label = l1Label,
            handle = l1Cached?.handle,
            nip05 = l1Cached?.nip05,
            nostrPubkeyHex = l1Base.nostrPubkeyHex ?: l1Cached?.nostrPubkeyHex,
            active = l1Cached?.active ?: true,
            profileId = l1Cached?.profileId ?: Persona.defaultProfileId(l1Base.index)
        )

        val personas = mutableListOf(l1)

        // Find all cached personas with index >= 2 (strictly excluding Level 0 index 0)
        val extraCached = cached.filter { it.index >= 2 && !it.isRootAnchor }
        if (extraCached.isNotEmpty()) {
            for (cp in extraCached) {
                try {
                    val derived = cryptoBridge.derivePersona(seed, cp.index)
                    personas.add(
                        Persona(
                            level = derived.level,
                            index = derived.index,
                            didKey = derived.didKey,
                            label = cp.label,
                            handle = cp.handle,
                            nip05 = cp.nip05,
                            isDependentLeaf = cp.isDependentLeaf,
                            nostrPubkeyHex = derived.nostrPubkeyHex ?: cp.nostrPubkeyHex,
                            active = cp.active,
                            profileId = cp.profileId
                        )
                    )
                } catch (_: Exception) {}
            }
        } else {
            // Default baseline: Level 2 Contextual Persona
            try {
                val l2Base = cryptoBridge.derivePersona(seed, 2)
                personas.add(
                    Persona(
                        level = l2Base.level,
                        index = l2Base.index,
                        didKey = l2Base.didKey,
                        label = l2Base.label,
                        nostrPubkeyHex = l2Base.nostrPubkeyHex
                    )
                )
            } catch (_: Exception) {}
        }

        personas.sortBy { it.index }

        val active = personas.firstOrNull { it.profileId == _state.value.activePersona.profileId && it.active }
            ?: personas.firstOrNull { it.didKey == _state.value.activePersona.didKey && it.active }
            ?: l1

        personaCacheStore.saveCachedPersonas(personas)
        val creds = credentialStore.listCredentials(includeExpired = false)
        _state.value = _state.value.copy(
            availablePersonas = personas,
            activePersona = active,
            storedCredentials = creds
        )
    }

    private suspend fun revokeActiveWebSessionsInternal(passphrase: String?) {
        val mode = _state.value.unlockMode
        if (mode.requiresPassphrase) {
            val pass = passphrase?.trim()
            if (pass.isNullOrEmpty()) {
                throw EnclaveError.InvalidChallengeUri("PIN / Passphrase required for session revocation")
            }
            sessionManager.unlockWithPassphrase(
                passphrase = pass,
                seedStore = seedStore,
                authenticator = authenticator,
                cryptoBridge = cryptoBridge
            )
        } else {
            val authenticated = authenticator.authenticate("Authenticate to revoke active web sessions")
            if (!authenticated) {
                throw EnclaveError.BiometricFailed("Authentication failed")
            }
        }

        val seed = sessionManager.getUnlockedSeed()
        val indices = _state.value.availablePersonas
            .map { it.index }
            .filter { it >= 1L }
        val targetIndices = if (indices.isEmpty()) listOf(1L) else indices

        val eventJson = cryptoBridge.buildSessionKillSwitchEvent(
            rootSeed = seed,
            derivationIndices = targetIndices
        )

        homeSyncFlushService.broadcastEventAcrossRelays(
            eventJson = eventJson,
            relayEndpoints = _state.value.relayEndpoints,
            timeoutSeconds = 4.0
        )

        val syncItem = PendingSyncItem(
            kind = SyncItemKind.SESSION_REVOCATION,
            payloadJson = eventJson
        )
        homeSyncOutboxStore.enqueueItem(syncItem)
        _state.value = _state.value.copy(
            pendingSyncCount = homeSyncOutboxStore.listPendingItems().size
        )
    }

    suspend fun panicLock() {
        sessionManager.lockImmediately()
        sessionManager.setStepUpLockActive(true)
        preferencesStore.saveStepUpLockActive(true)
        _state.value = _state.value.copy(
            status = EnclaveStatus.Locked,
            isStepUpLockActive = true,
            statusMessage = "Enclave Locked (Panic Lock Active)",
            error = null
        )
    }

    suspend fun elevateStepUpLock() {
        sessionManager.setStepUpLockActive(true)
        preferencesStore.saveStepUpLockActive(true)
        _state.value = _state.value.copy(
            isStepUpLockActive = true,
            statusMessage = "Step-Up Protection Active",
            error = null
        )
    }

    suspend fun unpairAndWipeCompanion() {
        // 1. If seed is accessible, build & broadcast Nostr kind: 24133 self-revocation event
        try {
            val seed = sessionManager.getUnlockedSeed()
            // `device_sig` must be produced by the mobile device keypair (Level 1 / index 1),
            // not by whichever contextual persona happens to be active at unpair time.
            val deviceDid = (_state.value.availablePersonas.firstOrNull { it.index == 1L }
                ?: _state.value.activePersona).didKey
            val unpairEvent = cryptoBridge.buildDeviceUnpairEvent(seed, deviceDid)
            homeSyncFlushService.broadcastEventAcrossRelays(
                eventJson = unpairEvent,
                relayEndpoints = _state.value.relayEndpoints,
                timeoutSeconds = 4.0
            )
        } catch (_: Exception) {}

        // 2. Zeroize volatile session memory
        sessionManager.lockImmediately()

        // 3. Delete root seed from Keystore / seedStore
        try { seedStore.deleteSeed() } catch (_: Exception) {}

        // 4. Wipe contacts, credentials, persona cache, outbox, and preferences
        try { personaCacheStore.clearCachedPersonas() } catch (_: Exception) {}
        try { contactStore.clearAll() } catch (_: Exception) {}
        try { credentialStore.clearAll() } catch (_: Exception) {}
        try { homeSyncOutboxStore.clearOutbox() } catch (_: Exception) {}
        try { preferencesStore.clearBackgroundImage() } catch (_: Exception) {}
        try { preferencesStore.saveStepUpLockActive(false) } catch (_: Exception) {}
        try { preferencesStore.savePairedHomeDeviceDid(null) } catch (_: Exception) {}

        // 5. Reset internal state back to uninitialized onboarding state.
        // No seed remains in the keystore, so every dialog-bound pending (and any
        // deep link stashed for post-onboarding resume) is dropped with the wipe.
        _state.value = _state.value.copy(
            status = EnclaveStatus.Uninitialized,
            pendingChallenge = null,
            pendingEventSignRequest = null,
            lastSignedEventResult = null,
            pendingPostOnboardingDeepLink = null,
            pendingInvite = null,
            pendingPairingUri = null,
            pendingContactProposal = null,
            pendingDisclosureCard = null,
            pendingCredentialImport = null,
            pendingCredentialPresentation = null,
            availablePersonas = emptyList(),
            activePersona = Persona(
                level = 1,
                index = 1,
                didKey = "did:key:z6MkuUninitialized",
                label = "Public Persona"
            ),
            storedCredentials = emptyList(),
            pendingSyncCount = 0,
            pendingMergeCandidates = emptyList(),
            hasBackedUpVault = false,
            isDependentLeaf = false,
            guardianDid = null,
            postChallengeReturnUrl = null,
            lastApprovedChallengeReturnUrl = null,
            lastApprovalWasStandalonePwaCaller = false,
            recoveryShardBundles = emptyList(),
            isStepUpLockActive = false,
            hasConfiguredPin = false,
            pairedHomeDeviceDid = null,
            statusMessage = "Enclave Unpaired & Wiped",
            error = null
        )
    }
}
