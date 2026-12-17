package me.iyou.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import android.content.Intent
import android.net.Uri
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.MobileVerifyRequest
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.ui.theme.*

@Composable
fun ChallengeApprovalDialog(
    challenge: AuthChallenge,
    activePersona: Persona,
    availablePersonas: List<Persona>,
    onApprove: (Persona) -> Unit,
    onReject: () -> Unit,
    status: EnclaveStatus = EnclaveStatus.Unlocked(null),
    unlockMode: EnclaveUnlockMode = EnclaveUnlockMode.BIOMETRIC_ONLY,
    onApproveWithPassphrase: (String, Persona) -> Unit = { _, persona -> onApprove(persona) },
    // Standalone PWA callers (`source=pwa`) are already polling for the result:
    // after approval the dialog stays open with return guidance instead of
    // auto-launching a browser.
    isStandalonePwaCaller: Boolean = challenge.isStandalonePwaCaller,
    pwaReturnUrl: String? = null,
    onDone: () -> Unit = onReject
) {
    val context = LocalContext.current
    val signablePersonas = remember(availablePersonas) {
        availablePersonas.filter {
            !it.isRootAnchor &&
                it.active &&
                it.level in MobileVerifyRequest.OPERATIONAL_DERIVATION_LEVELS &&
                it.index > 0L
        }
    }
    val initialPersona = remember(activePersona, signablePersonas) {
        if (!activePersona.isRootAnchor && activePersona.active && activePersona.level > 0 && activePersona.index > 0L) {
            activePersona
        } else {
            signablePersonas.firstOrNull() ?: activePersona
        }
    }
    var selectedPersona by remember(initialPersona) { mutableStateOf(initialPersona) }
    var passphrase by remember { mutableStateOf("") }
    var hasApproved by remember { mutableStateOf(false) }
    val canApprove = !selectedPersona.isRootAnchor && selectedPersona.active && selectedPersona.level > 0 && selectedPersona.index > 0L
    // Locked: approval runs the unlock ceremony inline first (biometric, or PIN
    // collected below for PIN-gated modes), then signs in the same action.
    val isLocked = status is EnclaveStatus.Locked
    val colors = LocalEnclaveColors.current

    // Empty-keystore guard: never offer signing before a vault exists. The
    // request itself stays stashed in `pendingPostOnboardingDeepLink` and
    // reopens this dialog automatically once onboarding completes.
    if (status is EnclaveStatus.Uninitialized) {
        Dialog(onDismissRequest = onReject) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Out-of-Band Auth Request",
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Set Up Pocket Enclave First",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Finish setting up your Pocket Enclave, then return to approve this sign-in request for ${challenge.idpOrigin}.",
                        color = colors.textSecondary,
                        fontSize = 13.sp
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    Button(
                        onClick = onReject,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Set Up Pocket Enclave First")
                    }
                }
            }
        }
        return
    }

    val showPwaApprovedCard = hasApproved && isStandalonePwaCaller
    Dialog(onDismissRequest = if (showPwaApprovedCard) onDone else onReject) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = colors.card),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                if (showPwaApprovedCard) {
                    // Standalone PWA: the browser has an isolated cookie jar and the
                    // Home Screen app is already polling the challenge status, so never
                    // yank the user out of it. Offer the browser manually instead.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "✓",
                            color = EmeraldGreen,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Approved — Return to your Home Screen app",
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Your Home Screen app is already waiting for this approval.",
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (!pwaReturnUrl.isNullOrEmpty()) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(pwaReturnUrl))
                                    )
                                } catch (_: Exception) {
                                    // No browser handler installed; Done remains available.
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.accent.copy(alpha = 0.4f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Open in Browser")
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Button(
                        onClick = onDone,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Done")
                    }
                    return@Column
                }

                Text(
                    text = "Out-of-Band Auth Request",
                    color = colors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(14.dp))

                // IdP Origin Pill
                Surface(
                    color = colors.accent.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = challenge.idpOrigin.toString(),
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Challenge ID: ${challenge.challengeId}",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )

                Text(
                    text = "Expires in: ${challenge.remainingTtl().toInt()}s",
                    color = WarningYellow,
                    fontSize = 11.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "SIGNING WITH PERSONA",
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(6.dp))

                val displayedPersonas = if (signablePersonas.isNotEmpty()) signablePersonas else listOf(selectedPersona)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    displayedPersonas.forEach { persona ->
                        PersonaRowItem(
                            persona = persona,
                            isActive = persona.didKey == selectedPersona.didKey,
                            onSelect = {
                                if (!persona.isRootAnchor && persona.level in MobileVerifyRequest.OPERATIONAL_DERIVATION_LEVELS && persona.index > 0L) {
                                    selectedPersona = persona
                                }
                            }
                        )
                    }
                }

                if (isLocked && unlockMode.requiresPassphrase) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "UNLOCK TO APPROVE",
                        color = colors.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    // PIN ceremony runs inline: unlock, then sign + submit immediately.
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Vault PIN / Passphrase") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )
                } else if (isLocked) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Approving will unlock with Biometrics first, then sign this request.",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onReject,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Reject")
                    }

                    val requiresPin = isLocked && unlockMode.requiresPassphrase
                    val approveLabel = when {
                        hasApproved -> "Approved — Returning..."
                        requiresPin -> "Unlock & Approve"
                        else -> "Approve & Sign with Biometrics"
                    }
                    Button(
                        onClick = {
                            if (!canApprove || hasApproved) return@Button
                            hasApproved = true
                            if (requiresPin) {
                                onApproveWithPassphrase(passphrase, selectedPersona)
                            } else {
                                onApprove(selectedPersona)
                            }
                        },
                        enabled = canApprove && !hasApproved,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = approveLabel },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hasApproved) EmeraldGreen else colors.accent
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(approveLabel)
                    }
                }
            }
        }
    }
}
