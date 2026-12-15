package me.iyou.mobile.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.domain.state.RelayStatus
import me.iyou.mobile.ui.components.QRCodeView
import me.iyou.mobile.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsDialog(
    state: EnclaveViewState,
    onDismiss: () -> Unit,
    onIntent: (EnclaveIntent) -> Unit,
    onOpenShareIdentityCard: () -> Unit,
    onOpenVaultBackup: () -> Unit,
    onOpenSocialRecovery: () -> Unit = {},
    onOpenPairDesktop: () -> Unit = {},
    renderMergePreview: Boolean = true
) {
    val scrollState = rememberScrollState()
    var editingPersonaKey by remember { mutableStateOf<String?>(null) }
    var editingLabelText by remember { mutableStateOf("") }
    var editingHandleText by remember { mutableStateOf("") }
    var editingError by remember { mutableStateOf<String?>(null) }
    var isStandaloneReminderDismissed by remember { mutableStateOf(false) }
    var showCredentialsDialog by remember { mutableStateOf(false) }
    var showRevokeConfirmDialog by remember { mutableStateOf(false) }
    var showUnpairSheet by remember { mutableStateOf(false) }
    var showManualSigner by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val colors = LocalEnclaveColors.current

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    onIntent(EnclaveIntent.SetBackgroundImageData(bytes))
                }
            } catch (_: Exception) {}
        }
    }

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

                Spacer(modifier = Modifier.height(20.dp))

                // Appearance & Personalization Section
                Text(
                    text = "APPEARANCE & PERSONALIZATION",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        // 1. Theme Mode: Obsidian Dark vs Auditor Daylight
                        Text(
                            text = "THEME MODE",
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val modes = listOf(
                                EnclaveThemeMode.OBSIDIAN_DARK to "Obsidian Dark",
                                EnclaveThemeMode.AUDITOR_DAYLIGHT to "Auditor Daylight"
                            )
                            modes.forEach { (mode, label) ->
                                val isSelected = state.themeMode == mode
                                Button(
                                    onClick = { onIntent(EnclaveIntent.SetThemeMode(mode)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics {
                                            contentDescription = "$label theme${if (isSelected) ", selected" else ""}"
                                        },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isSelected) colors.accent else colors.well
                                    ),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (isSelected) colors.accent else colors.border
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) Color.White else colors.textPrimary
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // 2. 6-Swatch Ecosystem Accent Color Selector
                        Text(
                            text = "ACCENT COLOR",
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EnclaveAccentColor.values().forEach { accent ->
                                val isSelected = state.accentColor == accent
                                val accentComposeColor = Color(accent.hex)
                                val accentLabel = accent.name.lowercase().replaceFirstChar { it.uppercase() }

                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(accentComposeColor)
                                        .clickable { onIntent(EnclaveIntent.SetAccentColor(accent)) }
                                        .border(
                                            width = if (isSelected) 3.dp else 1.dp,
                                            color = if (isSelected) colors.textPrimary else colors.border,
                                            shape = CircleShape
                                        )
                                        .semantics {
                                            contentDescription = "$accentLabel accent${if (isSelected) ", selected" else ""}"
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Match App Icon to Accent
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Match App Icon to Accent",
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Update the launcher icon to match your chosen accent palette",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Switch(
                                checked = state.syncAppIconToTheme,
                                onCheckedChange = { enabled ->
                                    onIntent(EnclaveIntent.SetSyncAppIconToTheme(enabled))
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = colors.accent,
                                    uncheckedThumbColor = colors.textSecondary,
                                    uncheckedTrackColor = colors.well
                                ),
                                modifier = Modifier.semantics {
                                    contentDescription = "Match App Icon to Accent toggle, currently ${if (state.syncAppIconToTheme) "enabled" else "disabled"}"
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // 3. Background Wallpaper
                        Text(
                            text = "BACKGROUND WALLPAPER",
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics { contentDescription = "Choose custom wallpaper photo" },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.well),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Image, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (state.backgroundImageFilename != null) "Change Photo" else "Set Wallpaper",
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (state.backgroundImageFilename != null) {
                                OutlinedButton(
                                    onClick = { onIntent(EnclaveIntent.ClearBackgroundImage) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics { contentDescription = "Clear background wallpaper" },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseRed),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = RoseRed, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Clear", color = RoseRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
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
                        Text("Share Identity Card (Project Zero)", color = colors.textPrimary, fontSize = 13.sp)
                        Icon(Icons.Default.Share, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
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

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onOpenSocialRecovery,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.well),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Inner Circle Recovery (2-of-3 Shards)", color = colors.textPrimary, fontSize = 13.sp)
                        Icon(Icons.Default.People, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = { showCredentialsDialog = true },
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
                        Text("Credentials Pocket (${state.storedCredentials.size})", color = TextSlate100, fontSize = 13.sp)
                        Icon(Icons.Default.Badge, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Desktop Pairing & Outbox Sync
                Text(
                    text = "DESKTOP PAIRING & OUTBOX SYNC",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Pending Outbox Items",
                                    color = colors.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (state.pendingSyncCount > 0) "${state.pendingSyncCount} delta(s) awaiting iyou_home sync" else "All changes synced to desktop",
                                    color = if (state.pendingSyncCount > 0) WarningYellow else EmeraldGreen,
                                    fontSize = 11.sp
                                )
                            }
                            Surface(
                                color = if (state.pendingSyncCount > 0) WarningYellow.copy(alpha = 0.15f) else EmeraldGreen.copy(alpha = 0.15f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "${state.pendingSyncCount} Queued",
                                    color = if (state.pendingSyncCount > 0) WarningYellow else EmeraldGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        // Sync status and timestamps
                        state.lastSyncedAt?.let { lastSynced ->
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Schedule, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Last synced: ${
                                        SimpleDateFormat("h:mm a", Locale.US).format(Date(lastSynced))
                                    }",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        if (state.relayStatus is RelayStatus.Offline) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.WifiOff, contentDescription = null, tint = RoseRed, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Relays unreachable (offline)",
                                    color = RoseRed,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        state.statusMessage?.takeIf { it.isNotEmpty() }?.let { syncStatus ->
                            val isPartial = syncStatus.contains("partial", ignoreCase = true) ||
                                syncStatus.contains("failed", ignoreCase = true)
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (isPartial) Icons.Default.Warning else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (isPartial) RoseRed else EmeraldGreen,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = syncStatus,
                                    color = if (isPartial) RoseRed else EmeraldGreen,
                                    fontSize = 11.sp,
                                    modifier = Modifier.semantics { contentDescription = "Sync status: $syncStatus" }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onIntent(EnclaveIntent.FlushHomeSyncOutbox) },
                                enabled = !state.isSyncingOutbox,
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics { contentDescription = "Sync now via Nostr relay" },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                if (state.isSyncingOutbox) {
                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp))
                                } else {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (state.isSyncingOutbox) "Syncing with Relays..." else "Sync Now",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedButton(
                                onClick = { onIntent(EnclaveIntent.GenerateOfflineSyncQr) },
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics { contentDescription = "Generate offline sync QR payload" },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.QrCode, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Offline Sync QR", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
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
                            if (state.unlockMode == mode) colors.accent else colors.border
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
                                containerColor = if (isSelected) colors.accent else colors.well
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

                // Remote Web Session Revocation Kill Switch
                Text(
                    text = "REMOTE WEB SESSION KILL-SWITCH",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = { showRevokeConfirmDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444).copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Revoke Active Web Sessions", color = Color(0xFFEF4444), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Broadcast kind 24133 kill-switch to Nostr relays", color = colors.textSecondary, fontSize = 10.sp)
                        }
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(20.dp))
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Detachment Safeguard & Companion Unpair (§5.5.4)
                Text(
                    text = "DETACHMENT SAFEGUARD (§5.5.4)",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = { showUnpairSheet = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = RoseRed.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Unpair & Wipe This Companion", color = RoseRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("High-friction safeguard: revoke on relays & wipe local data", color = colors.textSecondary, fontSize = 10.sp)
                        }
                        Icon(Icons.Default.DeleteForever, contentDescription = null, tint = RoseRed, modifier = Modifier.size(20.dp))
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Advanced Mode Toggle (Simple Mode is default)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.card)
                        .border(1.dp, colors.border, RoundedCornerShape(10.dp))
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Advanced Mode",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Show technical DIDs, derivation indices, credentials, and pairing tools.",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = !state.isSimpleMode,
                        onCheckedChange = { isAdvanced -> onIntent(EnclaveIntent.SetSimpleMode(!isAdvanced)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.accent
                        )
                    )
                }

                // Manual Challenge Signer (Advanced mode only)
                if (!state.isSimpleMode) {
                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = { showManualSigner = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = SurfaceDark),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Manual Challenge Signer", color = colors.textPrimary, fontSize = 13.sp)
                                Text("Paste an iyouauth://sign URI or raw UUID and sign a VP manually", color = colors.textSecondary, fontSize = 10.sp)
                            }
                            Icon(Icons.Default.Edit, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Edit Persona Display Names & @handles (RFC-006)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "PERSONA DISPLAY NAMES & @HANDLES",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    if (state.isStandaloneUnpaired) {
                        Surface(
                            color = WarningYellow.copy(alpha = 0.16f),
                            shape = CircleShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "STANDALONE",
                                color = WarningYellow,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // Gentle Mobile-First Standalone Backup Reminder Pill
                if (state.isStandaloneUnpaired && !state.hasBackedUpVault && !isStandaloneReminderDismissed) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = WarningYellow.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.45f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Backup, contentDescription = null, tint = WarningYellow, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Mobile-First Standalone Vault",
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                IconButton(
                                    onClick = { isStandaloneReminderDismissed = true },
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Dismiss backup reminder", tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Export an encrypted .iyoubackup to preserve portability or bootstrap a future iyou_home desktop install, or pair with iyou_home anytime.",
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onOpenVaultBackup,
                                    colors = ButtonDefaults.buttonColors(containerColor = WarningYellow),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("Export .iyoubackup", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onOpenPairDesktop,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.5f)),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("Pair iyou_home", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                state.availablePersonas.filter { !it.isRootAnchor && it.active }.forEach { p ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(p.label, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    p.handle?.takeIf { it.isNotBlank() }?.let { handle ->
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (handle.startsWith("@")) handle else "@$handle",
                                            color = colors.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.accent.copy(alpha = 0.14f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = buildString {
                                        append("Level ${p.level} • Index ${p.index}")
                                        p.nip05?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                                    },
                                    color = colors.textSecondary,
                                    fontSize = 10.sp
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    editingPersonaKey = p.didKey
                                    editingLabelText = p.label
                                    editingHandleText = p.handle.orEmpty()
                                    editingError = null
                                }) {
                                    Text("Edit", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (p.index >= 2L && !p.isPublicPersona) {
                                    TextButton(
                                        onClick = {
                                            if (editingPersonaKey == p.didKey) {
                                                editingPersonaKey = null
                                                editingError = null
                                            }
                                            onIntent(EnclaveIntent.ArchivePersona(p.didKey))
                                        },
                                        modifier = Modifier.semantics {
                                            contentDescription = "Archive ${p.label}"
                                        }
                                    ) {
                                        Text("Archive", color = WarningYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                if (editingPersonaKey != null) {
                    val editingPersona = state.availablePersonas.firstOrNull { it.didKey == editingPersonaKey }
                    val normalizedPreview = remember(editingHandleText) {
                        val stripped = editingHandleText.trim().removePrefix("@")
                        if (stripped.isEmpty()) null else "$stripped@iyou.me"
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f))
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Edit ${editingPersona?.label ?: "Persona"} (Level ${editingPersona?.level ?: 1})",
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = editingLabelText,
                                onValueChange = {
                                    editingLabelText = it
                                    editingError = null
                                },
                                label = { Text("Display Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.accent,
                                    unfocusedBorderColor = colors.border,
                                    focusedTextColor = colors.textPrimary,
                                    unfocusedTextColor = colors.textPrimary
                                )
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = editingHandleText,
                                onValueChange = {
                                    editingHandleText = it
                                    editingError = null
                                },
                                label = { Text("@handle (optional, 3–30 chars)") },
                                placeholder = { Text("e.g. alice_dev") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.accent,
                                    unfocusedBorderColor = colors.border,
                                    focusedTextColor = colors.textPrimary,
                                    unfocusedTextColor = colors.textPrimary
                                )
                            )
                            normalizedPreview?.let { nip05Preview ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "NIP-05: $nip05Preview",
                                    color = colors.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (editingPersona != null && editingPersona.index >= 2L) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Saving queues a signed persona_update delta for iyou_home sync.",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp
                                )
                            } else if (state.isStandaloneUnpaired) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Saved locally on this standalone vault. Export .iyoubackup or pair iyou_home to preserve.",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp
                                )
                            }
                            editingError?.let { errMsg ->
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(errMsg, color = RoseRed, fontSize = 11.sp)
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        editingPersonaKey = null
                                        editingError = null
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Cancel")
                                }
                                Button(
                                    onClick = {
                                        try {
                                            me.iyou.mobile.core.domain.models.Persona.normalizeHandle(
                                                editingHandleText.ifBlank { null }
                                            )
                                            editingPersonaKey?.let { key ->
                                                onIntent(
                                                    EnclaveIntent.UpdatePersonaProfile(
                                                        didKey = key,
                                                        newLabel = editingLabelText,
                                                        handle = editingHandleText.ifBlank { null }
                                                    )
                                                )
                                            }
                                            editingPersonaKey = null
                                            editingError = null
                                        } catch (e: me.iyou.mobile.core.domain.models.EnclaveError.InvalidHandle) {
                                            editingError = e.reason
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Save Profile", color = Color.White)
                                }
                            }
                        }
                    }
                }

                // Archived Personas (Advanced Mode only)
                if (!state.isSimpleMode) {
                    val archivedPersonas = state.archivedPersonas
                    if (archivedPersonas.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ARCHIVED PERSONAS (${archivedPersonas.size})",
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Archived Level 2+ personas keep their derivation index reserved and stay hidden from signers and QR pickers until restored.",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        archivedPersonas.forEach { archived ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = colors.well),
                                shape = RoundedCornerShape(10.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = archived.label,
                                                color = colors.textPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                color = WarningYellow.copy(alpha = 0.14f),
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "Archived",
                                                    color = WarningYellow,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = buildString {
                                                append("Level ${archived.level} • Index ${archived.index}")
                                                archived.handle?.takeIf { it.isNotBlank() }?.let { h ->
                                                    append(" • ${if (h.startsWith("@")) h else "@$h"}")
                                                }
                                            },
                                            color = colors.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    }
                                    TextButton(
                                        onClick = { onIntent(EnclaveIntent.RestorePersona(archived.didKey)) },
                                        modifier = Modifier.semantics {
                                            contentDescription = "Restore ${archived.label}"
                                        }
                                    ) {
                                        Text(
                                            text = "Restore",
                                            color = colors.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }
            }
        }

        if (state.offlineSyncQrPayload != null) {
            Dialog(onDismissRequest = { onIntent(EnclaveIntent.DismissOfflineSyncQr) }) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    shape = RoundedCornerShape(20.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Offline Sync Delta QR",
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Scan with Link Mobile Enclave in iyou_home desktop to hydrate offline outbox deltas.",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        val offlineSyncPayload = state.offlineSyncQrPayload
                        if (offlineSyncPayload != null) {
                            QRCodeView(content = offlineSyncPayload, sizeDp = 220.dp)
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = { onIntent(EnclaveIntent.DismissOfflineSyncQr) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Done", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (showCredentialsDialog) {
            CredentialsDialog(
                credentials = state.storedCredentials,
                onDeleteCredential = { onIntent(EnclaveIntent.DeleteStoredCredential(it)) },
                onDismiss = { showCredentialsDialog = false }
            )
        }

        if (showRevokeConfirmDialog) {
            var revokePassphrase by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showRevokeConfirmDialog = false },
                title = {
                    Text(
                        text = "Revoke Web Sessions?",
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column {
                        Text(
                            text = "This will sign and broadcast a kind 24133 Nostr revocation event to all configured relays, instantly invalidating active browser login sessions across all your contextual personas.",
                            color = colors.textSecondary,
                            fontSize = 13.sp
                        )
                        if (state.unlockMode.requiresPassphrase) {
                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedTextField(
                                value = revokePassphrase,
                                onValueChange = { revokePassphrase = it },
                                label = { Text("Vault PIN / Passphrase") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val pass = if (state.unlockMode.requiresPassphrase) revokePassphrase else null
                            onIntent(EnclaveIntent.RevokeActiveWebSessions(pass))
                            showRevokeConfirmDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                    ) {
                        Text("Revoke All", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showRevokeConfirmDialog = false }) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                },
                containerColor = colors.card,
                shape = RoundedCornerShape(16.dp)
            )
        }

        if (showUnpairSheet) {
            var unpairConfirmationInput by remember { mutableStateOf("") }
            var unpairPinInput by remember { mutableStateOf("") }
            val isUnpairDisabled = unpairConfirmationInput.trim().uppercase() != "UNPAIR" ||
                    (state.unlockMode.requiresPassphrase && unpairPinInput.trim().length < 6)

            Dialog(onDismissRequest = { showUnpairSheet = false }) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    shape = RoundedCornerShape(20.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(RoseRed.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = RoseRed, modifier = Modifier.size(20.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Unpair & Wipe This Companion",
                                color = colors.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "High-Friction Safeguard (§5.5.4)",
                            color = RoseRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("• Broadcast signed Nostr self-revocation event (kind: 24133)", color = colors.textSecondary, fontSize = 11.sp)
                            Text("• Zeroize root seed from Android Keystore", color = colors.textSecondary, fontSize = 11.sp)
                            Text("• Wipe contacts, credentials, persona cache, and outbox", color = colors.textSecondary, fontSize = 11.sp)
                            Text("• Reset client to fresh onboarding state", color = colors.textSecondary, fontSize = 11.sp)
                        }

                        if (state.unlockMode.requiresPassphrase) {
                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedTextField(
                                value = unpairPinInput,
                                onValueChange = { unpairPinInput = it },
                                label = { Text("Local PIN / Passphrase") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            text = "Type UNPAIR to confirm:",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        OutlinedTextField(
                            value = unpairConfirmationInput,
                            onValueChange = { unpairConfirmationInput = it.uppercase() },
                            placeholder = { Text("UNPAIR") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showUnpairSheet = false },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Cancel")
                            }

                            Button(
                                onClick = {
                                    showUnpairSheet = false
                                    onDismiss()
                                    onIntent(EnclaveIntent.UnpairAndWipeCompanion)
                                },
                                enabled = !isUnpairDisabled,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = RoseRed),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Confirm", color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        if (showManualSigner) {
            ManualSignerDialog(
                state = state,
                onIntent = onIntent,
                onDismiss = { showManualSigner = false }
            )
        }

        if (renderMergePreview && state.pendingMergeCandidates.isNotEmpty()) {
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

        if (state.sessionRevokeSuccess) {
            AlertDialog(
                onDismissRequest = { onIntent(EnclaveIntent.DismissSessionRevokeSuccess) },
                title = {
                    Text("Sessions Revoked", color = Color(0xFF10B981), fontWeight = FontWeight.Bold)
                },
                text = {
                    Text(
                        "Cryptographic session revocation broadcast across relays. All active web sessions terminated.",
                        color = colors.textPrimary,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { onIntent(EnclaveIntent.DismissSessionRevokeSuccess) },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                    ) {
                        Text("Done")
                    }
                },
                containerColor = colors.card,
                shape = RoundedCornerShape(16.dp)
            )
        }
    }
}

@Composable
fun PassphraseUnlockDialog(
    onDismiss: () -> Unit,
    onUnlock: (String) -> Unit
) {
    val colors = LocalEnclaveColors.current
    var passphrase by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = colors.card),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Unlock with Passphrase",
                    color = colors.textPrimary,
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
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = { onUnlock(passphrase) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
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
    returnUrl: String? = null,
    onDismiss: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = colors.card),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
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
                    color = colors.textPrimary,
                    fontSize = 13.sp
                )

                nextUrl?.let { url ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Redirect Target: $url",
                        color = colors.textSecondary,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                val effectiveReturnUrl = returnUrl ?: nextUrl
                if (!effectiveReturnUrl.isNullOrEmpty()) {
                    val returnHost = try {
                        Uri.parse(effectiveReturnUrl).host ?: "Service"
                    } catch (_: Exception) {
                        "Service"
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        Uri.parse(effectiveReturnUrl)
                                    ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
                                )
                            } catch (_: Exception) {
                                // No browser handler installed; Done remains available.
                            }
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Return to $returnHost")
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Done")
                }
            }
        }
    }
}
