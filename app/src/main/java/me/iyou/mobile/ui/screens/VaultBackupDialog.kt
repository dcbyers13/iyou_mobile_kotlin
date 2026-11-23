package me.iyou.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.ui.components.QRCodeView
import me.iyou.mobile.ui.theme.*

@Composable
fun VaultBackupDialog(
    onExportBackup: (passphrase: String) -> String,
    onImportBackup: (payload: String, passphrase: String) -> PairedVaultManifest,
    onManifestImported: (PairedVaultManifest) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Export, 1 = Restore
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val colors = LocalEnclaveColors.current

    // Export state
    var exportPassphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var encryptedBackupString by remember { mutableStateOf("") }
    var exportError by remember { mutableStateOf<String?>(null) }
    var hasCopiedExport by remember { mutableStateOf(false) }

    // Restore state
    var importPayloadInput by remember { mutableStateOf("") }
    var importPassphrase by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var importSuccess by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .padding(20.dp),
            color = colors.canvas
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.canvas)
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Backup & Migration",
                        color = colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.well)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textPrimary)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Tab Switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedTab == 0) colors.accent else colors.well
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Export Backup", fontSize = 12.sp)
                    }
                    Button(
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedTab == 1) colors.accent else colors.well
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Restore Vault", fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                if (selectedTab == 0) {
                    // Export Section
                    Text(
                        text = "VAULT ENCRYPTION PASSPHRASE",
                        color = TextSlate400,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = exportPassphrase,
                        onValueChange = { exportPassphrase = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Passphrase (min 6 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = confirmPassphrase,
                        onValueChange = { confirmPassphrase = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Confirm Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            if (exportPassphrase.length < 6) {
                                exportError = "Passphrase must be at least 6 characters"
                                return@Button
                            }
                            if (exportPassphrase != confirmPassphrase) {
                                exportError = "Passphrases do not match"
                                return@Button
                            }
                            try {
                                val encrypted = onExportBackup(exportPassphrase)
                                encryptedBackupString = encrypted
                                exportError = null
                            } catch (e: Exception) {
                                exportError = e.message ?: "Export failed"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(12.dp),
                        enabled = exportPassphrase.length >= 6 && exportPassphrase == confirmPassphrase
                    ) {
                        Text("Encrypt & Generate Backup QR")
                    }

                    exportError?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(err, color = RoseRed, fontSize = 12.sp)
                    }

                    if (encryptedBackupString.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(20.dp))

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                QRCodeView(content = encryptedBackupString, sizeDp = 220.dp)

                                Spacer(modifier = Modifier.height(12.dp))

                                Text(
                                    text = "Phone-to-Phone Transfer QR",
                                    color = colors.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                Spacer(modifier = Modifier.height(4.dp))

                                Text(
                                    text = "Scan from another device running iyou_mobile or save the armored .iyoubackup payload.",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = ClipData.newPlainText("iyou Encrypted Vault Backup", encryptedBackupString)
                                clipboard.setPrimaryClip(clip)
                                hasCopiedExport = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasCopiedExport) EmeraldGreen else colors.accent
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = if (hasCopiedExport) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (hasCopiedExport) "Armored Backup Copied!" else "Copy Armored Payload")
                        }
                    }
                } else {
                    // Restore Section
                    Text(
                        text = "RESTORE VAULT FROM BACKUP",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = importPayloadInput,
                        onValueChange = { importPayloadInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        label = { Text("Paste Armored .iyoubackup Payload") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = importPassphrase,
                        onValueChange = { importPassphrase = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Backup Decryption Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            try {
                                val manifest = onImportBackup(importPayloadInput.trim(), importPassphrase)
                                onManifestImported(manifest)
                                importSuccess = true
                                importError = null
                            } catch (e: Exception) {
                                importError = e.message ?: "Decryption failed. Incorrect passphrase."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(12.dp),
                        enabled = importPayloadInput.isNotEmpty() && importPassphrase.isNotEmpty()
                    ) {
                        Text("Decrypt & Restore Enclave")
                    }

                    if (importSuccess) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Vault successfully restored and hydrated!", color = EmeraldGreen, fontSize = 13.sp)
                    }

                    importError?.let { err ->
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(err, color = RoseRed, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
