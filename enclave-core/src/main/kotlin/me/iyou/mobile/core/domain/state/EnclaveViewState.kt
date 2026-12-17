package me.iyou.mobile.core.domain.state

import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.CredentialImportProposal
import me.iyou.mobile.core.domain.models.CredentialPresentationRequest
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.NostrEventSignRequest
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.SignedNostrEventResult
import me.iyou.mobile.core.domain.models.StoredCredential
import me.iyou.mobile.core.router.DependentProvisioningBundle
import me.iyou.mobile.core.router.InboundContactProposal

/**
 * One sealed 2-of-3 Inner Circle guardian shard (`iyourecover://shard?bundle=...`).
 * [encryptedBundle] is the opaque Rust-produced share payload; [shareUri] is
 * its transportable deep-link form for manual guardian delivery.
 */
data class RecoveryShardBundle(
    val guardianDid: String,
    val encryptedBundle: String,
    val shareUri: String
)

/**
 * An inbound deep link that arrived before a vault existed (`EnclaveStatus.Uninitialized`).
 *
 * The parsed payload is stashed verbatim instead of opening its dialog on an empty
 * keystore, then re-dispatched immediately once onboarding establishes a vault
 * (greenfield creation, manifest pairing, `.iyoubackup` restore, or social recovery).
 */
sealed class DeepLinkAction {
    /** Contextual welcome-wizard banner copy shown on the onboarding screen. */
    abstract val bannerText: String

    /** `iyouauth://sign?ch=<uuid>&url=<idp_origin>` out-of-band sign-in request. */
    data class AuthChallengeAction(val challenge: AuthChallenge) : DeepLinkAction() {
        override val bannerText: String
            get() = "Set up your Pocket Enclave to finish signing in to " +
                (challenge.idpOrigin.host?.takeIf { it.isNotEmpty() } ?: challenge.idpOrigin.toString())
    }

    /** `iyoucontact://add?...` one-tap public contact proposal. */
    data class ContactAddAction(val proposal: InboundContactProposal) : DeepLinkAction() {
        override val bannerText: String
            get() = "Set up your Pocket Enclave to finish adding ${proposal.name} as a contact"
    }

    /** `iyoucred://import?vc=...` portable verifiable credential import. */
    data class CredentialImportAction(val proposal: CredentialImportProposal) : DeepLinkAction() {
        override val bannerText: String
            get() = "Set up your Pocket Enclave to finish importing your credential"
    }

    /** `iyoucred://present?challenge=...&callback=...` selective presentation request. */
    data class CredentialPresentAction(val request: CredentialPresentationRequest) : DeepLinkAction() {
        override val bannerText: String
            get() {
                val host = try {
                    java.net.URI.create(request.callbackUrl).host
                } catch (_: Exception) {
                    null
                }
                return if (!host.isNullOrEmpty()) {
                    "Set up your Pocket Enclave to finish presenting your credential to $host"
                } else {
                    "Set up your Pocket Enclave to finish presenting your credential"
                }
            }
    }

    /** `iyouauth://sign-event?event=<base64url>&return_url=<url>&relay=<wss>` Nostr event signing request. */
    data class SignEventAction(val request: NostrEventSignRequest) : DeepLinkAction() {
        override val bannerText: String
            get() {
                val host = request.returnUrl?.host?.takeIf { it.isNotEmpty() }
                return if (host != null) {
                    "Set up your Pocket Enclave to sign ${request.kindDisplayTitle} for $host"
                } else {
                    "Set up your Pocket Enclave to finish signing ${request.kindDisplayTitle}"
                }
            }
    }
}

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
    /**
     * One-shot browser-handoff return URL (`{idpOrigin}/auth/mobile-return/{challenge}/?next=...`)
     * populated after HTTP 200 verification so the UI can immediately switch back to the
     * calling browser/app. Cleared via `ClearPostChallengeReturnUrl` once consumed.
     */
    val postChallengeReturnUrl: String? = null,
    /** Most recently approved OOB challenge return URL, retained for banner fallback until dismissed. */
    val lastApprovedChallengeReturnUrl: String? = null,
    /**
     * `true` when the most recent approval came from a Home Screen PWA (`source=pwa`):
     * the UI must not auto-open a browser and instead tells the user to return to
     * their Home Screen app, keeping the return URL as a manual fallback.
     */
    val lastApprovalWasStandalonePwaCaller: Boolean = false,
    // Inbound `iyouauth://sign-event` Nostr event signing request awaiting explicit approval.
    val pendingEventSignRequest: NostrEventSignRequest? = null,
    // Output of the most recent approved `iyouauth://sign-event` ceremony (used for return_url redirect).
    val lastSignedEventResult: SignedNostrEventResult? = null,
    // Signed VP JSON produced by the Manual Signer dialog (copy/submit result).
    val manualSignerVpJson: String? = null,
    val manualSignerStatusMessage: String? = null,
    // Inbound deep link stashed while Uninitialized; auto-resumed after onboarding.
    val pendingPostOnboardingDeepLink: DeepLinkAction? = null,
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
    // Un-synced local Level 2+ burners awaiting user confirmation to merge into iyou_home.
    val pendingMergeCandidates: List<Persona> = emptyList(),
    // Advances only on a fully successful push+pull Sync Now (epoch ms).
    val lastSyncedAt: Long? = null,
    val isSyncingOutbox: Boolean = false,
    val offlineSyncQrPayload: String? = null,
    val pendingCredentialImport: CredentialImportProposal? = null,
    val pendingCredentialPresentation: CredentialPresentationRequest? = null,
    val storedCredentials: List<StoredCredential> = emptyList(),
    val isRevokingSessions: Boolean = false,
    val sessionRevokeSuccess: Boolean = false,
    val syncAppIconToTheme: Boolean = false,
    val isStepUpLockActive: Boolean = false,
    val hasConfiguredPin: Boolean = false,
    val pairedHomeDeviceDid: String? = null,
    val guardianDid: String? = null,
    val recoveryShardBundles: List<RecoveryShardBundle> = emptyList()
) {
    val personas: List<Persona>
        get() = availablePersonas

    /** Active non-L0 personas eligible for dashboard display, QR sharing, and signing. */
    val activePersonas: List<Persona>
        get() = availablePersonas.filter { !it.isRootAnchor && it.active }

    /** Archived Level 2+ personas retained in cache to preserve derivation index monotonicity. */
    val archivedPersonas: List<Persona>
        get() = availablePersonas.filter { !it.isRootAnchor && it.index >= 2L && !it.active }

    val isUnlocked: Boolean
        get() = status is EnclaveStatus.Unlocked

    val isLocked: Boolean
        get() = status is EnclaveStatus.Locked

    val isStandaloneUnpaired: Boolean
        get() = pairedHomeDeviceDid.isNullOrBlank() && !isDependentLeaf
}
