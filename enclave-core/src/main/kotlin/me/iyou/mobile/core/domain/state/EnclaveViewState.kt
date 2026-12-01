package me.iyou.mobile.core.domain.state

import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.CredentialImportProposal
import me.iyou.mobile.core.domain.models.CredentialPresentationRequest
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.StoredCredential
import me.iyou.mobile.core.router.DependentProvisioningBundle
import me.iyou.mobile.core.router.InboundContactProposal

/**
 * Platform-agnostic Enclave View State (1:1 Swift parity).
 */
data class EnclaveViewState(
    val status: EnclaveStatus = EnclaveStatus.Booting,
    val graceWindow: GraceWindowDuration = GraceWindowDuration.FIVE_MINUTES,
    val activePersona: Persona = Persona(
        level = 1,
        index = 1,
        didKey = "did:key:z6MkuUninitialized",
        label = "Public Persona"
    ),
    val availablePersonas: List<Persona> = emptyList(),
    val pendingChallenge: AuthChallenge? = null,
    val pendingInvite: AirlockInvite? = null,
    val pendingPairingUri: String? = null,
    val relayStatus: RelayStatus = RelayStatus.Offline("Unchecked"),
    val statusMessage: String? = null,
    val error: EnclaveError? = null,
    val unlockMode: EnclaveUnlockMode = EnclaveUnlockMode.BIOMETRIC_ONLY,
    val isSimpleMode: Boolean = true,
    val relayEndpoints: List<String> = listOf("wss://relay.iyou.me"),
    val activeRelayUrl: String = "wss://relay.iyou.me",
    val pendingContactProposal: InboundContactProposal? = null,
    val pendingDisclosureCard: String? = null,
    val hasBackedUpVault: Boolean = false,
    val isDependentLeaf: Boolean = false,
    val isUnbackedBannerDismissed: Boolean = false,
    val hasCompletedGraceWindowSetup: Boolean = false,
    val pendingDependentBundle: DependentProvisioningBundle? = null,
    val themeMode: EnclaveThemeMode = EnclaveThemeMode.OBSIDIAN_DARK,
    val accentColor: EnclaveAccentColor = EnclaveAccentColor.VIOLET,
    val backgroundImageFilename: String? = null,
    val pendingSyncCount: Int = 0,
    val offlineSyncQrPayload: String? = null,
    val pendingCredentialImport: CredentialImportProposal? = null,
    val pendingCredentialPresentation: CredentialPresentationRequest? = null,
    val storedCredentials: List<StoredCredential> = emptyList(),
    val isRevokingSessions: Boolean = false,
    val sessionRevokeSuccess: Boolean = false,
    val syncAppIconToTheme: Boolean = false,
    val isStepUpLockActive: Boolean = false,
    val hasConfiguredPin: Boolean = false,
    val pairedHomeDeviceDid: String? = null
) {
    val personas: List<Persona>
        get() = availablePersonas

    val isUnlocked: Boolean
        get() = status is EnclaveStatus.Unlocked

    val isLocked: Boolean
        get() = status is EnclaveStatus.Locked

    val isStandaloneUnpaired: Boolean
        get() = pairedHomeDeviceDid.isNullOrBlank() && !isDependentLeaf
}
