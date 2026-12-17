package me.iyou.mobile.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.ui.theme.*

@Composable
fun MainAppScreen(
    state: EnclaveViewState,
    contacts: List<PeerContact> = emptyList(),
    onIntent: (EnclaveIntent) -> Unit,
    onScanScanned: (String) -> Unit,
    onRevokeContact: (String) -> Unit = {},
    onSignCard: (trustTier: String, disclosedIndices: List<Long>, recipientDid: String?) -> String? = { _, _, _ -> null },
    onExportBackup: (passphrase: String) -> String = { "" },
    onImportBackup: (payload: String, passphrase: String) -> PairedVaultManifest = { _, _ -> PairedVaultManifest(byteArrayOf()) },
    socialRecovery: SocialRecoveryActions = SocialRecoveryActions.Disabled
) {
    var showScanner by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showMyQr by remember { mutableStateOf(false) }
    var showContacts by remember { mutableStateOf(false) }
    var showShareIdentityCard by remember { mutableStateOf(false) }
    val colors = LocalEnclaveColors.current
    var showVaultBackup by remember { mutableStateOf(false) }
    var showPassphraseUnlock by remember { mutableStateOf(false) }
    var showCreatePersonaDialog by remember { mutableStateOf(false) }
    var newPersonaLabelInput by remember { mutableStateOf("") }
    var newPersonaHandleInput by remember { mutableStateOf("") }
    var newPersonaHandleError by remember { mutableStateOf<String?>(null) }
    var showSocialRecoveryIssue by remember { mutableStateOf(false) }
    var showSocialRecoveryRestore by remember { mutableStateOf(false) }
    var showShardScanner by remember { mutableStateOf(false) }
    var scannedShard by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    // Redirect back to caller PWA/browser with `?signed_event_id=<id>` after approved sign-event.
    LaunchedEffect(state.lastSignedEventResult) {
        val result = state.lastSignedEventResult ?: return@LaunchedEffect
        val callbackUri = result.returnUrl
        if (callbackUri != null) {
            try {
                val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(callbackUri.toString())).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(viewIntent)
            } catch (_: Exception) {
                // Keep result message visible if no browser handler is installed.
            }
        }
        onIntent(EnclaveIntent.DismissEventSignResult)
    }

    // Automatic caller return after OOB approval: HTTP 200 from
    // /auth/mobile-verify/ populates the one-shot post-challenge return URL;
    // hand straight back to the calling browser/app, then consume it.
    // Standalone PWA callers (`source=pwa`) are suppressed: the installed PWA
    // is already polling `check_challenge_status` in its own cookie jar, so the
    // return URL stays as a manual "Open in Browser" fallback instead.
    LaunchedEffect(state.postChallengeReturnUrl, state.lastApprovalWasStandalonePwaCaller) {
        val returnUrl = state.postChallengeReturnUrl ?: return@LaunchedEffect
        if (state.lastApprovalWasStandalonePwaCaller) return@LaunchedEffect
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(returnUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(viewIntent)
        } catch (_: Exception) {
            // Keep the success dialog's Return fallback visible if no browser handler exists.
        }
        onIntent(EnclaveIntent.ClearPostChallengeReturnUrl)
    }

    // PWA approvals keep their dialog open with return guidance until the user
    // taps Done, so hold the last challenge locally (browser approvals dismiss
    // immediately via `pendingChallenge == null`).
    var presentedChallenge by remember { mutableStateOf<me.iyou.mobile.core.domain.models.AuthChallenge?>(null) }
    LaunchedEffect(state.pendingChallenge) {
        state.pendingChallenge?.let { presentedChallenge = it }
    }
    LaunchedEffect(state.pendingChallenge, state.lastApprovalWasStandalonePwaCaller) {
        if (state.pendingChallenge == null && !state.lastApprovalWasStandalonePwaCaller) {
            presentedChallenge = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (state.status) {
            is EnclaveStatus.Booting -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
            }
            is EnclaveStatus.Uninitialized -> {
                OnboardingScreen(
                    onInitialize = { onIntent(EnclaveIntent.CreateNewEnclave) },
                    onLinkDesktop = { showScanner = true },
                    onRecoverViaInnerCircle = { showSocialRecoveryRestore = true },
                    pendingPostOnboardingDeepLink = state.pendingPostOnboardingDeepLink
                )
            }
            else -> {
                VaultDashboardScreen(
                    state = state,
                    contacts = contacts,
                    onScanClick = { showScanner = true },
                    onMyQrClick = { showMyQr = true },
                    onContactsClick = { showContacts = true },
                    onPairClick = {
                        onIntent(EnclaveIntent.HandleScannedUri("iyouhome://pair?frame_id=sample-frame&x25519=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20&nonce=0102030405060708090a0b0c&relay=wss%3A%2F%2Frelay.iyou.me&ver=1"))
                    },
                    onCreatePersonaClick = {
                        newPersonaLabelInput = ""
                        newPersonaHandleInput = ""
                        newPersonaHandleError = null
                        showCreatePersonaDialog = true
                    },
                    onSettingsClick = { showSettings = true },
                    onLockClick = { onIntent(EnclaveIntent.LockNow) },
                    onUnlockClick = {
                        if (state.unlockMode.requiresPassphrase || (state.isStepUpLockActive && state.hasConfiguredPin)) {
                            showPassphraseUnlock = true
                        } else {
                            onIntent(EnclaveIntent.UnlockWithBiometrics)
                        }
                    },
                    onSelectPersona = { persona -> onIntent(EnclaveIntent.SelectPersona(persona)) },
                    onProbeRelay = { onIntent(EnclaveIntent.ProbeRelay) },
                    onPanicLock = { onIntent(EnclaveIntent.PanicLock) },
                    onOpenShareIdentityCard = { showShareIdentityCard = true },
                    onOpenVaultBackup = { showVaultBackup = true },
                    onRevokeContact = onRevokeContact,
                    onSignCard = onSignCard,
                    onExportBackup = { pass ->
                        val result = onExportBackup(pass)
                        onIntent(EnclaveIntent.MarkVaultBackedUp)
                        result
                    },
                    onImportBackup = onImportBackup,
                    onOpenSocialRecovery = { showSocialRecoveryIssue = true },
                    onIntent = onIntent
                )
            }
        }

        // Dialogs & Sheets for Compact Phone View & Modals
        if (showScanner) {
            QRScannerDialog(
                onDismiss = { showScanner = false },
                onBarcodeScanned = { barcode ->
                    showScanner = false
                    onScanScanned(barcode)
                },
                state = state,
                onIntent = onIntent
            )
        }

        if (showMyQr) {
            MyContactQrDialog(
                availablePersonas = state.availablePersonas,
                activePersona = state.activePersona,
                onDismiss = { showMyQr = false }
            )
        }

        if (showContacts) {
            ContactsDialog(
                contacts = contacts,
                onRevokeContact = onRevokeContact,
                onShareIdentityCard = {
                    showContacts = false
                    showShareIdentityCard = true
                },
                onDismiss = { showContacts = false }
            )
        }

        if (showShareIdentityCard) {
            ShareIdentityCardDialog(
                availablePersonas = state.availablePersonas,
                onSignCard = onSignCard,
                onDismiss = { showShareIdentityCard = false }
            )
        }

        if (showVaultBackup) {
            VaultBackupDialog(
                onExportBackup = { pass ->
                    val result = onExportBackup(pass)
                    onIntent(EnclaveIntent.MarkVaultBackedUp)
                    result
                },
                onImportBackup = onImportBackup,
                onManifestImported = { manifest ->
                    onIntent(EnclaveIntent.ImportManifest(manifest))
                    onIntent(EnclaveIntent.MarkVaultBackedUp)
                },
                onDismiss = { showVaultBackup = false }
            )
        }

        if (showSocialRecoveryIssue) {
            SocialRecoveryIssueDialog(
                actions = socialRecovery,
                onDismiss = { showSocialRecoveryIssue = false }
            )
        }

        if (showSocialRecoveryRestore) {
            SocialRecoveryRestoreDialog(
                actions = socialRecovery,
                onRecovered = { seed ->
                    showSocialRecoveryRestore = false
                    onIntent(EnclaveIntent.ImportSeedBytes(seed))
                },
                onDismiss = { showSocialRecoveryRestore = false },
                scannedShard = scannedShard,
                onScanShard = {
                    scannedShard = null
                    showShardScanner = true
                },
                onShardConsumed = { scannedShard = null }
            )
        }

        if (showShardScanner) {
            QRScannerDialog(
                onDismiss = { showShardScanner = false },
                onBarcodeScanned = { barcode ->
                    showShardScanner = false
                    scannedShard = barcode
                }
            )
        }

        if (showSettings) {
            SettingsDialog(
                state = state,
                onDismiss = { showSettings = false },
                onIntent = onIntent,
                onOpenShareIdentityCard = {
                    showSettings = false
                    showShareIdentityCard = true
                },
                onOpenVaultBackup = {
                    showSettings = false
                    showVaultBackup = true
                },
                onOpenSocialRecovery = {
                    showSettings = false
                    showSocialRecoveryIssue = true
                },
                onOpenPairDesktop = {
                    showSettings = false
                    onIntent(EnclaveIntent.HandleScannedUri("iyouhome://pair?frame_id=sample-frame&x25519=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20&nonce=0102030405060708090a0b0c&relay=wss%3A%2F%2Frelay.iyou.me&ver=1"))
                }
            )
        }

        if (showPassphraseUnlock) {
            PassphraseUnlockDialog(
                onDismiss = { showPassphraseUnlock = false },
                onUnlock = { passphrase ->
                    showPassphraseUnlock = false
                    onIntent(EnclaveIntent.UnlockWithPassphrase(passphrase))
                }
            )
        }

        if (showCreatePersonaDialog) {
            Dialog(onDismissRequest = { showCreatePersonaDialog = false }) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .onKeyEvent { event ->
                            if (event.key == Key.Escape) {
                                showCreatePersonaDialog = false
                                true
                            } else false
                        },
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = "New Contextual Persona (L2+)",
                            color = TextSlate100,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Derives next available BIP32 derivation index with hardened sovereign isolation.",
                            color = TextSlate400,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedTextField(
                            value = newPersonaLabelInput,
                            onValueChange = { newPersonaLabelInput = it },
                            placeholder = { Text("Persona Label (e.g. Work, Alliance)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.border,
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary
                            )
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = newPersonaHandleInput,
                            onValueChange = {
                                newPersonaHandleInput = it
                                newPersonaHandleError = null
                            },
                            placeholder = { Text("@handle (optional, 3–30 chars)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .onKeyEvent { event ->
                                    if (event.key == Key.Enter) {
                                        try {
                                            me.iyou.mobile.core.domain.models.Persona.normalizeHandle(
                                                newPersonaHandleInput.ifBlank { null }
                                            )
                                            showCreatePersonaDialog = false
                                            onIntent(
                                                EnclaveIntent.CreateContextualPersona(
                                                    label = newPersonaLabelInput.ifBlank { null },
                                                    handle = newPersonaHandleInput.ifBlank { null }
                                                )
                                            )
                                            true
                                        } catch (e: me.iyou.mobile.core.domain.models.EnclaveError.InvalidHandle) {
                                            newPersonaHandleError = e.reason
                                            true
                                        }
                                    } else false
                                },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.border,
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary
                            )
                        )
                        newPersonaHandleError?.let { errMsg ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(errMsg, color = RoseRed, fontSize = 11.sp)
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showCreatePersonaDialog = false },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    try {
                                        me.iyou.mobile.core.domain.models.Persona.normalizeHandle(
                                            newPersonaHandleInput.ifBlank { null }
                                        )
                                        showCreatePersonaDialog = false
                                        onIntent(
                                            EnclaveIntent.CreateContextualPersona(
                                                label = newPersonaLabelInput.ifBlank { null },
                                                handle = newPersonaHandleInput.ifBlank { null }
                                            )
                                        )
                                    } catch (e: me.iyou.mobile.core.domain.models.EnclaveError.InvalidHandle) {
                                        newPersonaHandleError = e.reason
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Create")
                            }
                        }
                    }
                }
            }
        }

        // Inbound contact QR proposal dialog
        state.pendingContactProposal?.let { proposal ->
            ContactConfirmationDialog(
                proposal = proposal,
                onConfirm = { onIntent(EnclaveIntent.ConfirmAddContact(proposal)) },
                onDismiss = { onIntent(EnclaveIntent.DismissContactProposal) }
            )
        }

        // Inbound disclosure card claim dialog
        state.pendingDisclosureCard?.let { cardJson ->
            DisclosureCardClaimDialog(
                cardJson = cardJson,
                onClaim = { onIntent(EnclaveIntent.ClaimDisclosureCard(cardJson)) },
                onDismiss = { onIntent(EnclaveIntent.DismissDisclosureCard) }
            )
        }

        // Inbound W3C Verifiable Credential import dialog
        state.pendingCredentialImport?.let { proposal ->
            CredentialImportDialog(
                proposal = proposal,
                onImport = { onIntent(EnclaveIntent.ImportCredential(it)) },
                onDismiss = { onIntent(EnclaveIntent.DismissCredentialImport) }
            )
        }

        // Selective Verifiable Presentation dialog
        state.pendingCredentialPresentation?.let { request ->
            CredentialPresentationDialog(
                request = request,
                availablePersonas = state.availablePersonas,
                activePersona = state.activePersona,
                storedCredentials = state.storedCredentials,
                onApprove = { persona -> onIntent(EnclaveIntent.ApproveCredentialPresentation(request, persona)) },
                onReject = { onIntent(EnclaveIntent.RejectCredentialPresentation) }
            )
        }

        presentedChallenge?.let { challenge ->
            ChallengeApprovalDialog(
                challenge = challenge,
                activePersona = state.activePersona,
                availablePersonas = state.availablePersonas,
                onApprove = { persona -> onIntent(EnclaveIntent.ApproveChallenge(challenge, persona)) },
                onReject = {
                    presentedChallenge = null
                    onIntent(EnclaveIntent.RejectChallenge)
                },
                status = state.status,
                unlockMode = state.unlockMode,
                onApproveWithPassphrase = { passphrase, persona ->
                    onIntent(EnclaveIntent.ApproveChallengeWithPassphrase(challenge, persona, passphrase))
                },
                isStandalonePwaCaller = challenge.isStandalonePwaCaller,
                pwaReturnUrl = state.postChallengeReturnUrl ?: state.lastApprovedChallengeReturnUrl,
                onDone = {
                    presentedChallenge = null
                    onIntent(EnclaveIntent.DismissChallengeSuccess)
                }
            )
        }

        state.pendingEventSignRequest?.let { eventRequest ->
            EventSignApprovalDialog(
                request = eventRequest,
                activePersona = state.activePersona,
                availablePersonas = state.availablePersonas,
                activeRelayUrl = state.activeRelayUrl,
                status = state.status,
                unlockMode = state.unlockMode,
                isStepUpLockActive = state.isStepUpLockActive,
                hasConfiguredPin = state.hasConfiguredPin,
                error = state.error,
                onApprove = { persona -> onIntent(EnclaveIntent.ApproveEventSign(eventRequest, persona)) },
                onApproveWithPassphrase = { passphrase, persona ->
                    onIntent(EnclaveIntent.ApproveEventSignWithPassphrase(eventRequest, persona, passphrase))
                },
                onReject = { onIntent(EnclaveIntent.RejectEventSign) }
            )
        }

        state.pendingInvite?.let { invite ->
            AirlockInviteDialog(
                invite = invite,
                onRedeem = { onIntent(EnclaveIntent.RedeemInvite(invite)) },
                onDismiss = { onIntent(EnclaveIntent.RejectChallenge) }
            )
        }

        state.pendingPairingUri?.let { uri ->
            DesktopPairingDialog(
                payloadUri = uri,
                hasExistingLocalVault = state.status != EnclaveStatus.Uninitialized || state.availablePersonas.any { !it.isRootAnchor },
                state = state,
                onIntent = onIntent,
                onPair = { pin -> onIntent(EnclaveIntent.PairDesktop(uri, pin)) },
                onExportBackup = { showVaultBackup = true },
                onDismiss = { onIntent(EnclaveIntent.DismissPairing) }
            )
        }

        if (state.pendingMergeCandidates.isNotEmpty() && !showSettings && state.pendingPairingUri == null) {
            PersonaMergePreviewDialog(
                availablePersonas = state.availablePersonas,
                pendingMergeCandidates = state.pendingMergeCandidates,
                isSyncing = state.isSyncingOutbox,
                onConfirmMerge = { selectedIds ->
                    onIntent(EnclaveIntent.ConfirmPersonaMerge(selectedIds))
                },
                onDismiss = { onIntent(EnclaveIntent.DismissPersonaMerge) }
            )
        }

        // Suppressed while the PWA return card is showing (it owns the post-approval UI).
        if (state.status is EnclaveStatus.ChallengeSuccess && presentedChallenge == null) {
            val nextUrl = (state.status as EnclaveStatus.ChallengeSuccess).nextUrlString
            ChallengeSuccessDialog(
                nextUrl = nextUrl,
                returnUrl = state.lastApprovedChallengeReturnUrl ?: nextUrl,
                onDismiss = { onIntent(EnclaveIntent.DismissChallengeSuccess) }
            )
        }
    }
}
