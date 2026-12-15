package me.iyou.mobile.core.domain.state

import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.CredentialPresentationRequest
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.NostrEventSignRequest
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.router.DependentProvisioningBundle
import me.iyou.mobile.core.router.InboundContactProposal

/**
 * Platform-agnostic Enclave Intent hierarchy (1:1 Swift parity).
 */
sealed class EnclaveIntent {
    object Bootstrap : EnclaveIntent()
    object CheckInitialization : EnclaveIntent()
    object CreateNewEnclave : EnclaveIntent()
    data class ImportSeedBytes(val bytes: ByteArray) : EnclaveIntent()
    data class ImportManifest(
        val manifest: PairedVaultManifest,
        val pairedHomeDeviceDid: String? = null
    ) : EnclaveIntent()
    data class ImportDependentLeaf(val bundle: DependentProvisioningBundle) : EnclaveIntent()
    data class PairDesktop(val payloadUri: String, val pin: String) : EnclaveIntent()
    object DismissPairing : EnclaveIntent()
    object UnlockEnclave : EnclaveIntent()
    object UnlockWithBiometrics : EnclaveIntent()
    data class UnlockWithPassphrase(val passphrase: String) : EnclaveIntent()
    data class SetUnlockMode(
        val newMode: EnclaveUnlockMode,
        val currentPassphrase: String?,
        val newPassphrase: String?
    ) : EnclaveIntent()
    data class UpdatePersonaLabel(val didKey: String, val newLabel: String) : EnclaveIntent()
    data class UpdatePersonaProfile(
        val didKey: String,
        val newLabel: String,
        val handle: String? = null
    ) : EnclaveIntent()
    data class UpdatePersonaHandle(val didKey: String, val handle: String?) : EnclaveIntent()
    data class ArchivePersona(val didKey: String) : EnclaveIntent()
    data class RestorePersona(val didKey: String) : EnclaveIntent()
    data class CreateContextualPersona(val label: String? = null, val handle: String? = null) : EnclaveIntent()
    data class RefreshPersonasFromManifest(
        val personas: List<PairingManifestPersona>,
        val removedProfileIds: List<String> = emptyList()
    ) : EnclaveIntent()
    data class ConfirmAddContact(val proposal: InboundContactProposal) : EnclaveIntent()
    object DismissContactProposal : EnclaveIntent()
    data class ClaimDisclosureCard(val cardJson: String) : EnclaveIntent()
    object DismissDisclosureCard : EnclaveIntent()
    object DismissUnbackedBanner : EnclaveIntent()
    object MarkVaultBackedUp : EnclaveIntent()
    data class SetSimpleMode(val enabled: Boolean) : EnclaveIntent()
    data class AddRelayEndpoint(val endpointUrl: String) : EnclaveIntent()
    data class RemoveRelayEndpoint(val endpointUrl: String) : EnclaveIntent()
    data class SelectRelayEndpoint(val endpointUrl: String) : EnclaveIntent()
    object LockNow : EnclaveIntent()
    object LockImmediately : EnclaveIntent()
    data class SetGraceWindow(val duration: GraceWindowDuration) : EnclaveIntent()
    data class CompleteInitialGraceWindowSetup(val duration: GraceWindowDuration) : EnclaveIntent() {
        val graceWindow: GraceWindowDuration get() = duration
    }
    data class SetThemeMode(val mode: EnclaveThemeMode) : EnclaveIntent()
    data class SetAccentColor(val accent: EnclaveAccentColor) : EnclaveIntent()
    data class SetSyncAppIconToTheme(val enabled: Boolean) : EnclaveIntent()
    data class SetBackgroundImage(val filename: String) : EnclaveIntent()
    data class SetBackgroundImageData(val bytes: ByteArray) : EnclaveIntent()
    object ClearBackgroundImage : EnclaveIntent()
    data class SelectPersona(val persona: Persona) : EnclaveIntent() {
        constructor(personaId: String) : this(Persona(level = 1, index = 1, didKey = personaId, label = ""))
    }
    data class SelectPersonaById(val personaId: String) : EnclaveIntent()
    data class HandleScannedUri(val uriString: String) : EnclaveIntent()
    data class ApproveChallenge(val challenge: AuthChallenge, val persona: Persona) : EnclaveIntent()

    /** Approve while locked in a PIN-gated mode: PIN unlock ceremony runs inline, then signing proceeds. */
    data class ApproveChallengeWithPassphrase(
        val challenge: AuthChallenge,
        val persona: Persona,
        val passphrase: String
    ) : EnclaveIntent()

    object RejectChallenge : EnclaveIntent()
    /** Consumes the one-shot post-approval browser return URL after the caller handoff fires. */
    object ClearPostChallengeReturnUrl : EnclaveIntent()

    /** Approve an inbound `iyouauth://sign-event` Nostr event signing request (inline biometric unlock if locked). */
    data class ApproveEventSign(val request: NostrEventSignRequest, val persona: Persona) : EnclaveIntent()

    /** Approve an inbound `iyouauth://sign-event` request while locked in a PIN-gated mode. */
    data class ApproveEventSignWithPassphrase(
        val request: NostrEventSignRequest,
        val persona: Persona,
        val passphrase: String
    ) : EnclaveIntent()

    object RejectEventSign : EnclaveIntent()
    object DismissEventSignResult : EnclaveIntent()

    /** Manual Signer dialog: sign a pasted `iyouauth://sign` URI or raw UUID into a copyable VP. */
    data class SignManualChallenge(val input: String, val persona: Persona) : EnclaveIntent()

    /** Manual Signer dialog: sign and POST to `/auth/mobile-verify/` (requires a URI input with origin). */
    data class SubmitManualChallenge(val input: String, val persona: Persona) : EnclaveIntent()
    object DismissManualSignerResult : EnclaveIntent()
    data class RedeemInvite(val invite: AirlockInvite) : EnclaveIntent()
    object DismissChallengeSuccess : EnclaveIntent()
    object ProbeRelay : EnclaveIntent()
    object PurgeMemory : EnclaveIntent()
    object FlushHomeSyncOutbox : EnclaveIntent()
    data class ConfirmPersonaMerge(val selectedProfileIds: Set<String>) : EnclaveIntent()
    object DismissPersonaMerge : EnclaveIntent()
    object GenerateOfflineSyncQr : EnclaveIntent()
    object DismissOfflineSyncQr : EnclaveIntent()
    data class ImportCredential(val vcJson: String) : EnclaveIntent()
    object DismissCredentialImport : EnclaveIntent()
    data class DeleteStoredCredential(val id: String) : EnclaveIntent()
    object LoadStoredCredentials : EnclaveIntent()
    data class ApproveCredentialPresentation(
        val request: CredentialPresentationRequest,
        val persona: Persona
    ) : EnclaveIntent() {
        constructor(persona: Persona) : this(CredentialPresentationRequest("", "", ""), persona)
    }
    object RejectCredentialPresentation : EnclaveIntent()
    data class RevokeActiveWebSessions(val passphrase: String? = null) : EnclaveIntent()
    object DismissSessionRevokeSuccess : EnclaveIntent()
    object PanicLock : EnclaveIntent()
    object ElevateStepUpLock : EnclaveIntent()
    object UnpairAndWipeCompanion : EnclaveIntent()

    // 2-of-3 Inner Circle social recovery
    data class IssueRecoveryShards(val passphrase: String? = null) : EnclaveIntent()
    data class RecoverFromShards(val shareUris: List<String>) : EnclaveIntent()
    object DismissRecoveryShards : EnclaveIntent()

    // Kind 9113 attestation revocation ingestion
    data class IngestRevocationEvent(val eventJson: String) : EnclaveIntent()
}
