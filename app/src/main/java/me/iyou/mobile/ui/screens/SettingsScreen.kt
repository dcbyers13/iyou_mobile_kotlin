package me.iyou.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.ui.theme.*

@Composable
fun SettingsDialog(
    state: EnclaveViewState,
    onDismiss: () -> Unit,
    onIntent: (EnclaveIntent) -> Unit,
    onOpenShareIdentityCard: () -> Unit,
    onOpenVaultBackup: () -> Unit
) {
    val scrollState = rememberScrollState()
    var editingPersonaKey by remember { mutableStateOf<String?>(null) }
    var editingLabelText by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(CanvasDark)
                .padding(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CanvasDark)
                    .verticalScroll(scrollState)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Enclave Settings",
                        color = TextSlate100,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(SurfaceDark)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSlate100)
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Identity & Vault Management
                Text(
                    text = "IDENTITY & VAULT MANAGEMENT",
                    color = TextSlate400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onOpenShareIdentityCard,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = SurfaceDark),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Share Identity Card (Project Zero)", color = TextSlate100, fontSize = 13.sp)
                        Icon(Icons.Default.Share, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onOpenVaultBackup,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = SurfaceDark),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Vault Backup & Phone Transfer", color = TextSlate100, fontSize = 13.sp)
                        Icon(Icons.Default.CloudSync, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(16.dp))
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Unlock Mode Selection
                Text(
                    text = "UNLOCK GATE MODE",
                    color = TextSlate400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                EnclaveUnlockMode.values().forEach { mode ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (state.unlockMode == mode) SurfaceCard else SurfaceDark
                        ),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (state.unlockMode == mode) PrimaryBlue else BorderDark
                        ),
                        onClick = {
                            if (!mode.requiresPassphrase) {
                                onIntent(EnclaveIntent.SetUnlockMode(mode, null, null))
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(mode.displayName, color = TextSlate100, fontSize = 14.sp)
                            RadioButton(
                                selected = state.unlockMode == mode,
                                onClick = null
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Grace Window
                Text(
                    text = "BIOMETRIC GRACE WINDOW",
                    color = TextSlate400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GraceWindowDuration.values().forEach { gw ->
                        val isSelected = state.graceWindow == gw
                        Button(
                            onClick = { onIntent(EnclaveIntent.SetGraceWindow(gw)) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSelected) PrimaryBlue else SurfaceDark
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                gw.displayName.substringBefore(" ("),
                                fontSize = 12.sp,
                                color = TextSlate100
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Simple Mode Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceDark)
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Simple Mode", color = TextSlate100, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Hide technical DID details in UI", color = TextSlate400, fontSize = 11.sp)
                    }
                    Switch(
                        checked = state.isSimpleMode,
                        onCheckedChange = { onIntent(EnclaveIntent.SetSimpleMode(it)) }
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Edit Persona Labels
                Text(
                    text = "CUSTOMIZE PERSONA LABELS",
                    color = TextSlate400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                state.availablePersonas.filter { !it.isRootAnchor }.forEach { p ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(p.label, color = TextSlate100, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Index ${p.index}", color = TextSlate400, fontSize = 10.sp)
                            }
                            TextButton(onClick = {
                                editingPersonaKey = p.didKey
                                editingLabelText = p.label
                            }) {
                                Text("Edit", color = PrimaryBlue, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                if (editingPersonaKey != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = editingLabelText,
                        onValueChange = { editingLabelText = it },
                        label = { Text("New Label") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = {
                            editingPersonaKey?.let { key ->
                                onIntent(EnclaveIntent.UpdatePersonaLabel(key, editingLabelText))
                            }
                            editingPersonaKey = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Save Label")
                    }
                }
            }
        }
    }
}

@Composable
fun PassphraseUnlockDialog(
    onDismiss: () -> Unit,
    onUnlock: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Unlock with Passphrase",
                    color = TextSlate100,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("PIN / Passphrase") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSlate400),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = { onUnlock(passphrase) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                    ) {
                        Text("Unlock")
                    }
                }
            }
        }
    }
}

@Composable
fun ChallengeSuccessDialog(
    nextUrl: String?,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Authentication Verified",
                    color = SuccessGreen,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Your cryptographic Verifiable Presentation was accepted. Sovereign Tier promoted.",
                    color = TextSlate100,
                    fontSize = 13.sp
                )

                nextUrl?.let { url ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Redirect Target: $url",
                        color = TextSlate400,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Done")
                }
            }
        }
    }
}
