package me.iyou.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.ui.theme.*
import java.util.Locale

@Composable
fun DesktopPairingDialog(
    payloadUri: String,
    hasExistingLocalVault: Boolean = false,
    state: EnclaveViewState? = null,
    onIntent: (EnclaveIntent) -> Unit = {},
    onPair: (String) -> Unit,
    onExportBackup: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var hasConfirmedConsolidation by remember { mutableStateOf(false) }
    val colors = LocalEnclaveColors.current
    val scrollState = rememberScrollState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.90f)
                .clip(RoundedCornerShape(20.dp)),
            color = colors.card,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
                    .verticalScroll(scrollState)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Computer,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Link Mobile Enclave",
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.well)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Pair your physical Android companion with iyou_home desktop using instant relay signaling or air-gapped QR exchange.",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Step 1: Captured payload info
                Text(
                    text = "STEP 1: DESKTOP PAIRING QR",
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = EmeraldGreen.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text("QR Payload Captured", color = EmeraldGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = payloadUri.ifEmpty { "iyouhome://pair" },
                                color = colors.textSecondary,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Step 2: 6-Character Verification Code
                Text(
                    text = "STEP 2: 6-CHARACTER VERIFICATION CODE",
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = {
                        val clean = it.trim().replace("-", "").uppercase(Locale.US)
                        if (clean.length <= 6) pin = clean
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("e.g. A6JD3R") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.border,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary
                    )
                )

                Spacer(modifier = Modifier.height(14.dp))

                // §5.5.1 Custody Distinction Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = WarningYellow.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = WarningYellow, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "PAIRING TRUST BOUNDARY (SPEC §5.5)",
                                color = WarningYellow,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Full Companion Pairing (PairingManifestV2)",
                            color = colors.textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Transfers 32-byte root seed custody, granting full multi-device mirror status with Level 0 Anchor derivation access.",
                            color = colors.textSecondary,
                            fontSize = 10.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Dependent Leaf (RFC-005) vs. Auth (iyouauth)",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Dependent leaves hold non-custodial child keypairs; out-of-band login signs single-use challenges with zero seed transfer.",
                            color = colors.textSecondary,
                            fontSize = 10.sp
                        )
                    }
                }

                // §5.5.2 Consolidation Safeguard Card
                if (hasExistingLocalVault) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = RoseRed.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = RoseRed, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "CONSOLIDATE WITH IYOU_HOME (§5.5.2)",
                                    color = RoseRed,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Adopting iyou_home's canonical root replaces this device's existing local root seed. Sovereign privacy is achieved through derived Level 2+ personas under a single root rather than fragmented standalone roots.",
                                color = colors.textSecondary,
                                fontSize = 10.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = onExportBackup,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.accent)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export .iyoubackup First", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { hasConfirmedConsolidation = !hasConfirmedConsolidation },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = hasConfirmedConsolidation,
                                    onCheckedChange = { hasConfirmedConsolidation = it },
                                    colors = CheckboxDefaults.colors(checkedColor = colors.accent)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "I understand this replaces my existing local identity",
                                    color = colors.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Actions (relay timeout/offline falls back to this pre-staged
                // Step 2 QR verification-code entry; no hard-coded timeout copy.)
                val normalizedPin = pin.trim().replace("-", "").uppercase(Locale.US)
                val isConfirmEnabled = normalizedPin.length == 6 && (!hasExistingLocalVault || hasConfirmedConsolidation)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = { if (isConfirmEnabled) onPair(normalizedPin) },
                        enabled = isConfirmEnabled,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Confirm")
                    }
                }
            }
        }

        if (state != null && state.pendingMergeCandidates.isNotEmpty()) {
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
    }
}
