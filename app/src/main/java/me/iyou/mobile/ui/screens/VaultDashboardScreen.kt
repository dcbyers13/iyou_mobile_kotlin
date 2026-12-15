package me.iyou.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.core.domain.state.RelayStatus
import me.iyou.mobile.ui.components.QRCodeView
import me.iyou.mobile.ui.theme.*
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class DetailPaneTab {
    MY_QR,
    CONTACTS,
    SHARE_CARD,
    SETTINGS,
    BACKUP,
    DESKTOP_PAIRING,
    CREDENTIALS
}

@Composable
fun VaultDashboardScreen(
    state: EnclaveViewState,
    contacts: List<PeerContact>,
    onScanClick: () -> Unit,
    onMyQrClick: () -> Unit,
    onContactsClick: () -> Unit,
    onPairClick: () -> Unit,
    onCreatePersonaClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onLockClick: () -> Unit,
    onUnlockClick: () -> Unit,
    onSelectPersona: (Persona) -> Unit,
    onProbeRelay: () -> Unit,
    onPanicLock: () -> Unit,
    onOpenShareIdentityCard: () -> Unit,
    onOpenVaultBackup: () -> Unit,
    onOpenSocialRecovery: () -> Unit,
    onRevokeContact: (String) -> Unit,
    onSignCard: (trustTier: String, disclosedIndices: List<Long>, recipientDid: String?) -> String?,
    onExportBackup: (passphrase: String) -> String,
    onImportBackup: (payload: String, passphrase: String) -> PairedVaultManifest,
    onIntent: (EnclaveIntent) -> Unit
) {
    val colors = LocalEnclaveColors.current
    val wallpaperBitmap = remember(state.backgroundImageFilename) {
        state.backgroundImageFilename?.let { path ->
            val file = java.io.File(path)
            if (file.exists() && file.isFile) {
                try {
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
                } catch (_: Exception) {
                    null
                }
            } else null
        }
    }
    val hasWallpaper = wallpaperBitmap != null

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (wallpaperBitmap != null) {
            Image(
                bitmap = wallpaperBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
            )
        }

        val isTabletCockpit = maxWidth >= 600.dp
        var activeDetailTab by remember { mutableStateOf(DetailPaneTab.MY_QR) }

        if (isTabletCockpit) {
            // Two-Column Responsive Tablet Split-Cockpit Layout
            Row(modifier = Modifier.fillMaxSize()) {
                // Left Pane (~380.dp): Primary Enclave Controls
                Column(
                    modifier = Modifier
                        .width(380.dp)
                        .fillMaxHeight()
                        .background(if (hasWallpaper) Color.Transparent else colors.canvas)
                        .border(1.dp, colors.border)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    DashboardHeader(
                        state = state,
                        onProbeRelay = onProbeRelay,
                        onSettingsClick = { activeDetailTab = DetailPaneTab.SETTINGS },
                        onLockClick = onLockClick
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Unbacked Vault Banner (Dismissible gentle reminder)
                    if (!state.hasBackedUpVault && !state.isDependentLeaf && !state.isUnbackedBannerDismissed) {
                        UnbackedVaultBanner(
                            isStandaloneUnpaired = state.isStandaloneUnpaired,
                            onBackupClick = { activeDetailTab = DetailPaneTab.BACKUP },
                            onPairClick = { activeDetailTab = DetailPaneTab.DESKTOP_PAIRING },
                            onDismiss = { onIntent(EnclaveIntent.DismissUnbackedBanner) }
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    // Dependent Leaf Indicator
                    if (state.isDependentLeaf) {
                        DependentLeafBanner()
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    if (state.isSimpleMode) {
                        SimpleModeCard(
                            state = state,
                            onScanClick = onScanClick,
                            onMyQrClick = { activeDetailTab = DetailPaneTab.MY_QR },
                            onPairClick = { activeDetailTab = DetailPaneTab.DESKTOP_PAIRING },
                            onContactsClick = { activeDetailTab = DetailPaneTab.CONTACTS },
                            onUnlockClick = onUnlockClick,
                            onSelectPersona = onSelectPersona,
                            onIntent = onIntent
                        )
                    } else {
                        // Active Persona Card
                        ActivePersonaCard(
                            persona = state.activePersona,
                            isUnlocked = state.isUnlocked,
                            unlockMode = state.unlockMode,
                            onLockClick = onLockClick,
                            onUnlockClick = onUnlockClick
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Primary 4-Button Quick Action Bar (OMNI-ENCLAVE-UI-V1 §3.3)
                        EnclaveQuickActionBar(
                            onScanClick = onScanClick,
                            onMyQrClick = { activeDetailTab = DetailPaneTab.MY_QR },
                            onPairClick = { activeDetailTab = DetailPaneTab.DESKTOP_PAIRING },
                            onContactsClick = { activeDetailTab = DetailPaneTab.CONTACTS }
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Personas Selector Section
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "PERSONAS (PROJECT ZERO)",
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp
                            )

                            if (!state.isDependentLeaf) {
                                TextButton(
                                    onClick = onCreatePersonaClick,
                                    enabled = state.isUnlocked,
                                    modifier = Modifier.semantics { contentDescription = "Create new contextual persona" }
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.accent)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("+ New (L2)", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        state.availablePersonas.filter { !it.isRootAnchor && it.active }.forEach { persona ->
                            PersonaRowItem(
                                persona = persona,
                                isActive = persona.didKey == state.activePersona.didKey,
                                onSelect = { onSelectPersona(persona) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Biometric Grace Window Pills
                        Text(
                            text = "BIOMETRIC GRACE WINDOW",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        AccessibleGraceWindowSelector(
                            selected = state.graceWindow,
                            onSelect = { onIntent(EnclaveIntent.SetGraceWindow(it)) }
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Bottom Action Gate: Panic Lock when Unlocked vs. Unlock Vault / Step-Up Badge when Locked
                    VaultBottomActionGate(
                        state = state,
                        onUnlockClick = onUnlockClick,
                        onPanicLock = onPanicLock,
                        onIntent = onIntent
                    )

                    // Toast messages
                    state.statusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(msg, color = EmeraldGreen, fontSize = 12.sp)
                    }
                    state.error?.let { err ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(err.message, color = RoseRed, fontSize = 12.sp)
                    }
                }

                // Right Detail Pane: Dynamic Work Inspector
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (hasWallpaper) Color.Transparent else colors.canvas)
                        .padding(20.dp)
                ) {
                    when (activeDetailTab) {
                        DetailPaneTab.MY_QR -> {
                            InlineMyContactQrPane(
                                availablePersonas = state.availablePersonas,
                                activePersona = state.activePersona
                            )
                        }
                        DetailPaneTab.CONTACTS -> {
                            InlineContactsPane(
                                contacts = contacts,
                                onRevokeContact = onRevokeContact,
                                onShareCard = { activeDetailTab = DetailPaneTab.SHARE_CARD },
                                onClose = { activeDetailTab = DetailPaneTab.MY_QR }
                            )
                        }
                        DetailPaneTab.SHARE_CARD -> {
                            InlineShareCardPane(
                                availablePersonas = state.availablePersonas,
                                onSignCard = onSignCard,
                                onClose = { activeDetailTab = DetailPaneTab.MY_QR }
                            )
                        }
                        DetailPaneTab.SETTINGS -> {
                            InlineSettingsPane(
                                state = state,
                                onIntent = onIntent,
                                onOpenShareCard = { activeDetailTab = DetailPaneTab.SHARE_CARD },
                                onOpenBackup = { activeDetailTab = DetailPaneTab.BACKUP },
                                onOpenSocialRecovery = onOpenSocialRecovery,
                                onOpenPairDesktop = { activeDetailTab = DetailPaneTab.DESKTOP_PAIRING },
                                onClose = { activeDetailTab = DetailPaneTab.MY_QR }
                            )
                        }
                        DetailPaneTab.BACKUP -> {
                            InlineBackupPane(
                                onExportBackup = onExportBackup,
                                onImportBackup = onImportBackup,
                                onManifestImported = { onIntent(EnclaveIntent.ImportManifest(it)) },
                                onClose = { activeDetailTab = DetailPaneTab.MY_QR }
                            )
                        }
                        DetailPaneTab.DESKTOP_PAIRING -> {
                            InlineDesktopPairingPane(
                                onPairClick = onPairClick,
                                onClose = { activeDetailTab = DetailPaneTab.MY_QR }
                            )
                        }
                        DetailPaneTab.CREDENTIALS -> {
                            CredentialsContent(
                                credentials = state.storedCredentials,
                                onDeleteCredential = { onIntent(EnclaveIntent.DeleteStoredCredential(it)) },
                                onDismiss = { activeDetailTab = DetailPaneTab.MY_QR },
                                isInline = true
                            )
                        }
                    }
                }
            }
        } else {
            // Compact Phone Layout
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (hasWallpaper) Color.Transparent else colors.canvas)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                DashboardHeader(
                    state = state,
                    onProbeRelay = onProbeRelay,
                    onSettingsClick = onSettingsClick,
                    onLockClick = onLockClick
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Unbacked Vault / Standalone Mobile-First Reminder Banner
                if (!state.hasBackedUpVault && !state.isDependentLeaf && !state.isUnbackedBannerDismissed) {
                    UnbackedVaultBanner(
                        isStandaloneUnpaired = state.isStandaloneUnpaired,
                        onBackupClick = onOpenVaultBackup,
                        onPairClick = onPairClick,
                        onDismiss = { onIntent(EnclaveIntent.DismissUnbackedBanner) }
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                if (state.isDependentLeaf) {
                    DependentLeafBanner()
                    Spacer(modifier = Modifier.height(14.dp))
                }

                if (state.isSimpleMode) {
                    SimpleModeCard(
                        state = state,
                        onScanClick = onScanClick,
                        onMyQrClick = onMyQrClick,
                        onPairClick = onPairClick,
                        onContactsClick = onContactsClick,
                        onUnlockClick = onUnlockClick,
                        onSelectPersona = onSelectPersona,
                        onIntent = onIntent
                    )
                } else {
                    ActivePersonaCard(
                        persona = state.activePersona,
                        isUnlocked = state.isUnlocked,
                        unlockMode = state.unlockMode,
                        onLockClick = onLockClick,
                        onUnlockClick = onUnlockClick
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Primary 4-Button Quick Action Bar (OMNI-ENCLAVE-UI-V1 §3.3)
                    EnclaveQuickActionBar(
                        onScanClick = onScanClick,
                        onMyQrClick = onMyQrClick,
                        onPairClick = onPairClick,
                        onContactsClick = onContactsClick
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PERSONAS (PROJECT ZERO)",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )

                        if (!state.isDependentLeaf) {
                            TextButton(
                                onClick = onCreatePersonaClick,
                                enabled = state.isUnlocked,
                                modifier = Modifier.semantics { contentDescription = "Create new contextual persona" }
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.accent)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ New Persona (L2)", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    state.availablePersonas.filter { !it.isRootAnchor && it.active }.forEach { persona ->
                        PersonaRowItem(
                            persona = persona,
                            isActive = persona.didKey == state.activePersona.didKey,
                            onSelect = { onSelectPersona(persona) }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Bottom Thumb-Zone Action Gate (rendered in both Simple Mode and Advanced Mode)
                VaultBottomActionGate(
                    state = state,
                    onUnlockClick = onUnlockClick,
                    onPanicLock = onPanicLock,
                    onIntent = onIntent
                )

                Spacer(modifier = Modifier.height(16.dp))

                state.statusMessage?.let { msg ->
                    Text(msg, color = EmeraldGreen, fontSize = 12.sp)
                }
                state.error?.let { err ->
                    Text(err.message, color = RoseRed, fontSize = 12.sp)
                }
            }
        }

        // First-Use Auto-Lock Dialog per OMNI-ENCLAVE-UI-V1
        if (state.isUnlocked && !state.hasCompletedGraceWindowSetup) {
            FirstUseGraceWindowDialog(
                initialDuration = state.graceWindow,
                onConfirm = { chosenDuration ->
                    onIntent(EnclaveIntent.CompleteInitialGraceWindowSetup(chosenDuration))
                },
                onDismiss = {
                    onIntent(EnclaveIntent.CompleteInitialGraceWindowSetup(state.graceWindow))
                }
            )
        }
    }
}

@Composable
fun DashboardHeader(
    state: EnclaveViewState,
    onProbeRelay: () -> Unit,
    onSettingsClick: () -> Unit,
    onLockClick: () -> Unit
) {
    val remainingMinutes = when (state.graceWindow) {
        GraceWindowDuration.IMMEDIATE -> "0"
        GraceWindowDuration.FIVE_MINUTES -> "5"
        GraceWindowDuration.FIFTEEN_MINUTES -> "15"
    }

    val (pulseColor, pulseLabel) = when {
        state.isUnlocked -> Color(0xFF10B981) to if (state.graceWindow == GraceWindowDuration.IMMEDIATE) "Unlocked · Immediate" else "Unlocked · ${remainingMinutes}m left"
        state.error != null -> Color(0xFFEF4444) to "Hardware Isolated"
        else -> Color(0xFFF59E0B) to "Enclave Locked"
    }

    val colors = LocalEnclaveColors.current
    // Daylight gear stays a crisp white disc ringed in slate; Obsidian keeps its rounded-square chip.
    val gearShape = if (colors.isDark) RoundedCornerShape(10.dp) else CircleShape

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
                    .background(colors.accent),
                contentAlignment = Alignment.Center
            ) {
                Text("iy", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text("iyou_", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(pulseColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = pulseLabel,
                        color = pulseColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RelayLatencyPill(status = state.relayStatus, onClick = onProbeRelay)

            if (state.isUnlocked) {
                Button(
                    onClick = onLockClick,
                    modifier = Modifier
                        .height(36.dp)
                        .semantics { contentDescription = "Lock Enclave Now" },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444).copy(alpha = 0.15f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        tint = Color(0xFFEF4444),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        "Lock Now",
                        color = Color(0xFFEF4444),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .size(36.dp)
                    .clip(gearShape)
                    // Daylight: E2E8F0 ring + CBD5E1 hairline around a crisp white disc.
                    .background(if (colors.isDark) colors.settingsGearSurface else colors.settingsGearSurfaceAlt)
                    .border(1.dp, colors.settingsGearBorder, gearShape)
                    .padding(if (colors.isDark) 0.dp else 3.dp)
                    .clip(gearShape)
                    .background(colors.settingsGearSurface)
                    .semantics { contentDescription = "Enclave Settings" }
            ) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = null,
                    tint = colors.settingsGearTint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun RelayLatencyPill(
    status: RelayStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEnclaveColors.current
    val (label, tint) = when (status) {
        is RelayStatus.Connected -> status.displayText to EmeraldGreen
        is RelayStatus.Degraded -> status.displayText to WarningYellow
        is RelayStatus.Offline -> "relay offline" to RoseRed
    }
    Surface(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = "Relay status: $label. Tap to probe." },
        shape = RoundedCornerShape(10.dp),
        color = tint.copy(alpha = 0.12f),
        border = androidx.compose.foundation.BorderStroke(1.dp, tint.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(tint)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun UnbackedVaultBanner(
    isStandaloneUnpaired: Boolean = true,
    onBackupClick: () -> Unit,
    onPairClick: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Vault Backup Reminder Pill" },
        colors = CardDefaults.cardColors(
            containerColor = if (colors.isDark) Color(0xFF422006) else WarningYellow.copy(alpha = 0.14f)
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isStandaloneUnpaired) Icons.Default.Backup else Icons.Default.Warning,
                        contentDescription = null,
                        tint = WarningYellow,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isStandaloneUnpaired) "Standalone Vault · Backup Recommended" else "Vault Not Backed Up",
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp).semantics { contentDescription = "Dismiss backup reminder" }
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (isStandaloneUnpaired) {
                    "Export an encrypted .iyoubackup to preserve portability or bootstrap a future iyou_home desktop install, or pair with iyou_home."
                } else {
                    "This sovereign vault exists only on this device. Export an encrypted .iyoubackup to prevent permanent identity loss."
                },
                color = colors.textSecondary,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onBackupClick,
                    colors = ButtonDefaults.buttonColors(containerColor = WarningYellow),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp).semantics { contentDescription = "Export .iyoubackup" }
                ) {
                    Text("Export .iyoubackup", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (isStandaloneUnpaired) {
                    OutlinedButton(
                        onClick = onPairClick,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                        border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.55f)),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp).semantics { contentDescription = "Pair iyou_home" }
                    ) {
                        Text("Pair iyou_home", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun DependentLeafBanner() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0C4A6E)),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF0284C7)),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Shield, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text("Dependent Leaf Enclave", color = TextSlate100, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Governed by parent home enclave (No Level 0 root anchor)", color = TextSlate400, fontSize = 10.sp)
            }
        }
    }
}

@Composable
fun AccessibleGraceWindowSelector(
    selected: GraceWindowDuration,
    onSelect: (GraceWindowDuration) -> Unit = {}
) {
    val colors = LocalEnclaveColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GraceWindowDuration.values().forEach { gw ->
            val isSelected = selected == gw
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(gw) }
                    .semantics {
                        contentDescription = "${gw.displayName}, ${if (isSelected) "selected" else "not selected"}"
                    },
                color = if (isSelected) colors.accent else colors.card,
                border = androidx.compose.foundation.BorderStroke(1.dp, if (isSelected) colors.accent else colors.border),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = gw.displayName.substringBefore(" ("),
                    fontSize = 12.sp,
                    color = if (isSelected) Color.White else colors.textPrimary,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
fun InlineMyContactQrPane(
    availablePersonas: List<Persona>,
    activePersona: Persona
) {
    val shareablePersonas = remember(availablePersonas) {
        availablePersonas.filter { !it.isRootAnchor && it.active }
    }
    var selectedPersonaDid by remember {
        mutableStateOf(
            if (!activePersona.isRootAnchor && activePersona.active) activePersona.didKey
            else shareablePersonas.firstOrNull { it.isPublicPersona }?.didKey ?: ""
        )
    }
    val currentPersona = remember(selectedPersonaDid, shareablePersonas, activePersona) {
        shareablePersonas.firstOrNull { it.didKey == selectedPersonaDid } ?: activePersona
    }

    val contactUri = remember(currentPersona) {
        val encDid = URLEncoder.encode(currentPersona.didKey, StandardCharsets.UTF_8.name())
        val encName = URLEncoder.encode(currentPersona.label, StandardCharsets.UTF_8.name())
        val encPubkey = currentPersona.nostrPubkeyHex?.takeIf { it.isNotBlank() }?.let { URLEncoder.encode(it, StandardCharsets.UTF_8.name()) } ?: ""
        val encHandle = currentPersona.handle?.takeIf { it.isNotBlank() }?.let { "&handle=" + URLEncoder.encode(it, StandardCharsets.UTF_8.name()) } ?: ""
        val encNip05 = currentPersona.nip05?.takeIf { it.isNotBlank() }?.let { "&nip05=" + URLEncoder.encode(it, StandardCharsets.UTF_8.name()) } ?: ""
        "iyoucontact://add?did=$encDid&pubkey=$encPubkey&name=$encName$encHandle$encNip05&level=${currentPersona.level}&ver=1"
    }

    var hasCopied by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Public Contact QR & Key Inspector", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(14.dp))

        if (shareablePersonas.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                shareablePersonas.forEach { p ->
                    val isSelected = p.didKey == currentPersona.didKey
                    val colors = LocalEnclaveColors.current
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { selectedPersonaDid = p.didKey },
                        color = if (isSelected) colors.card else colors.well,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isSelected) colors.accent else colors.border),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            p.label,
                            color = if (isSelected) colors.textPrimary else colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }

        val colors = LocalEnclaveColors.current
        Card(
            modifier = Modifier.widthIn(max = 340.dp),
            colors = CardDefaults.cardColors(containerColor = colors.card),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                QRCodeView(content = contactUri, sizeDp = 220.dp)
                Spacer(modifier = Modifier.height(16.dp))
                Text(currentPersona.label, color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                currentPersona.handle?.takeIf { it.isNotBlank() }?.let { handle ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (handle.startsWith("@")) handle else "@$handle",
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                currentPersona.nip05?.takeIf { it.isNotBlank() }?.let { nip05 ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = nip05,
                        color = colors.textSecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text("Level ${currentPersona.level} • Sovereign Public Anchor", color = colors.accent, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    currentPersona.didKey,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("iyou Contact Link", contactUri)
                clipboard.setPrimaryClip(clip)
                hasCopied = true
            },
            modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = if (hasCopied) EmeraldGreen else colors.accent),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(if (hasCopied) Icons.Default.Check else Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (hasCopied) "Link Copied!" else "Copy Contact Link")
        }
    }
}

@Composable
fun InlineContactsPane(
    contacts: List<PeerContact>,
    onRevokeContact: (String) -> Unit,
    onShareCard: () -> Unit,
    onClose: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(contacts, searchQuery) {
        if (searchQuery.isBlank()) contacts
        else contacts.filter { it.displayName.contains(searchQuery, ignoreCase = true) || it.peerId.contains(searchQuery, ignoreCase = true) }
    }

    val colors = LocalEnclaveColors.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Sovereign Peer Contacts (${contacts.size})", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onShareCard, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(colors.well)) {
                    Icon(Icons.Default.Share, contentDescription = "Share Identity Card", tint = colors.accent)
                }
                IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(colors.well)) {
                    Icon(Icons.Default.Close, contentDescription = "Close Detail Pane", tint = colors.textPrimary)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search by name or DID…") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.border,
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary
            )
        )

        Spacer(modifier = Modifier.height(14.dp))

        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            filtered.forEach { contact ->
                ContactCardItem(contact = contact, onRevoke = { onRevokeContact(contact.peerId) })
            }
        }
    }
}

@Composable
fun InlineShareCardPane(
    availablePersonas: List<Persona>,
    onSignCard: (trustTier: String, disclosedIndices: List<Long>, recipientDid: String?) -> String?,
    onClose: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Share Identity Card", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceDark)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSlate100)
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        ShareIdentityCardDialog(
            availablePersonas = availablePersonas,
            onSignCard = onSignCard,
            onDismiss = onClose
        )
    }
}

@Composable
fun InlineSettingsPane(
    state: EnclaveViewState,
    onIntent: (EnclaveIntent) -> Unit,
    onOpenShareCard: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenSocialRecovery: () -> Unit,
    onOpenPairDesktop: () -> Unit = {},
    onClose: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Enclave Settings", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceDark)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSlate100)
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        SettingsDialog(
            state = state,
            onDismiss = onClose,
            onIntent = onIntent,
            onOpenShareIdentityCard = onOpenShareCard,
            onOpenVaultBackup = onOpenBackup,
            onOpenSocialRecovery = onOpenSocialRecovery,
            onOpenPairDesktop = onOpenPairDesktop,
            renderMergePreview = false
        )
    }
}

@Composable
fun InlineBackupPane(
    onExportBackup: (passphrase: String) -> String,
    onImportBackup: (payload: String, passphrase: String) -> PairedVaultManifest,
    onManifestImported: (PairedVaultManifest) -> Unit,
    onClose: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Vault Backup & Restore", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceDark)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSlate100)
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        VaultBackupDialog(
            onExportBackup = onExportBackup,
            onImportBackup = onImportBackup,
            onManifestImported = onManifestImported,
            onDismiss = onClose
        )
    }
}

@Composable
fun InlineDesktopPairingPane(
    onPairClick: () -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalEnclaveColors.current

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Desktop Enclave Pairing", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(colors.well)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textPrimary)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Icon(Icons.Default.Link, contentDescription = null, tint = colors.accent, modifier = Modifier.size(64.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text("Scan Desktop Pairing QR Code", color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))
        Text("On your computer running iyou_home, open Link Mobile Enclave and scan the QR code.", color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onPairClick, colors = ButtonDefaults.buttonColors(containerColor = colors.accent), shape = RoundedCornerShape(12.dp)) {
            Text("Launch Pairing Flow")
        }
    }
}

@Composable
fun VaultBottomActionGate(
    state: EnclaveViewState,
    onUnlockClick: () -> Unit,
    onPanicLock: () -> Unit,
    onIntent: (EnclaveIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    val requiresPinUnlock = state.unlockMode.requiresPassphrase ||
        (state.isStepUpLockActive && state.hasConfiguredPin)
    val unlockLabel = when {
        requiresPinUnlock -> if (state.isSimpleMode) "Unlock Vault with PIN" else "Unlock Enclave with PIN"
        else -> "Unlock with Biometrics"
    }
    val lockLabel = if (state.isSimpleMode) "Lock Vault (Panic Lock)" else "Panic Lock (Purge Memory)"

    if (state.isUnlocked) {
        Button(
            onClick = onPanicLock,
            modifier = modifier
                .fillMaxWidth()
                .semantics { contentDescription = "Lock Vault: purge all volatile root seed buffers from memory and engage Step-Up Protection" },
            colors = ButtonDefaults.buttonColors(containerColor = RoseRed.copy(alpha = 0.15f)),
            border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.4f)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.Bolt, contentDescription = null, tint = RoseRed, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(lockLabel, color = RoseRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (state.isStepUpLockActive) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = WarningYellow.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = WarningYellow, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Step-Up Protection Active — Passphrase Required",
                            color = WarningYellow,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            } else if (state.unlockMode == EnclaveUnlockMode.BIOMETRIC_ONLY && state.hasConfiguredPin) {
                Button(
                    onClick = { onIntent(EnclaveIntent.ElevateStepUpLock) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Step-Up Lock: require PIN on next unlock" },
                    colors = ButtonDefaults.buttonColors(containerColor = WarningYellow.copy(alpha = 0.12f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, WarningYellow.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = WarningYellow, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Step-Up Lock (Require PIN)", color = WarningYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            Button(
                onClick = onUnlockClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .semantics { contentDescription = unlockLabel },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(unlockLabel, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun SimpleModeCard(
    state: EnclaveViewState,
    onScanClick: () -> Unit,
    onMyQrClick: () -> Unit,
    onPairClick: () -> Unit = {},
    onContactsClick: () -> Unit,
    onUnlockClick: () -> Unit = {},
    onSelectPersona: (Persona) -> Unit = {},
    onIntent: (EnclaveIntent) -> Unit = {}
) {
    val colors = LocalEnclaveColors.current
    val signablePersonas = remember(state.availablePersonas, state.activePersona) {
        val filtered = (state.personas.ifEmpty { state.availablePersonas }).filter { !it.isRootAnchor && it.active }
        if (filtered.isEmpty()) listOf(state.activePersona) else filtered
    }

    val initialPage = remember(signablePersonas, state.activePersona) {
        val idx = signablePersonas.indexOfFirst { it.id == state.activePersona.id }
        if (idx >= 0) idx else 0
    }

    val pagerState = rememberPagerState(initialPage = initialPage) {
        signablePersonas.size
    }

    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    // Sync pager swipe (settledPage) to active persona selection with subtle haptic feedback
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage in signablePersonas.indices) {
            val selected = signablePersonas[pagerState.settledPage]
            if (selected.id != state.activePersona.id) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onSelectPersona(selected)
                onIntent(EnclaveIntent.SelectPersona(selected))
            }
        }
    }

    // Sync external active persona changes to pager position
    LaunchedEffect(state.activePersona.id, signablePersonas) {
        val targetIndex = signablePersonas.indexOfFirst { it.id == state.activePersona.id }
        if (targetIndex >= 0 && targetIndex != pagerState.currentPage) {
            pagerState.animateScrollToPage(targetIndex)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            val persona = signablePersonas[page]
            val isSelected = persona.id == state.activePersona.id
            val tierText = persona.tierLabel

            Card(
                onClick = {
                    if (state.isLocked) {
                        onUnlockClick()
                    } else if (!isSelected) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelectPersona(persona)
                        onIntent(EnclaveIntent.SelectPersona(persona))
                    } else if (signablePersonas.size > 1) {
                        val nextIndex = (pagerState.currentPage + 1) % signablePersonas.size
                        coroutineScope.launch { pagerState.animateScrollToPage(nextIndex) }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .semantics {
                        val lockHint = if (state.isLocked) ", Locked, tap to unlock vault" else ""
                        contentDescription = "${persona.label}, $tierText, ${if (isSelected) "Active Signer" else "Inactive"}$lockHint"
                        if (signablePersonas.size > 1) {
                            customActions = listOf(
                                CustomAccessibilityAction("Next identity") {
                                    val nextIndex = (pagerState.currentPage + 1) % signablePersonas.size
                                    coroutineScope.launch { pagerState.animateScrollToPage(nextIndex) }
                                    true
                                },
                                CustomAccessibilityAction("Previous identity") {
                                    val prevIndex = (pagerState.currentPage - 1 + signablePersonas.size) % signablePersonas.size
                                    coroutineScope.launch { pagerState.animateScrollToPage(prevIndex) }
                                    true
                                }
                            )
                        }
                    },
                colors = CardDefaults.cardColors(containerColor = colors.card),
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (isSelected) colors.accent.copy(alpha = 0.5f) else colors.border
                )
            ) {
                Column(
                    modifier = Modifier
                        .padding(24.dp)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) colors.accent.copy(alpha = 0.15f) else colors.well)
                            .border(1.dp, if (isSelected) colors.accent.copy(alpha = 0.4f) else colors.border, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = tierText,
                            color = if (isSelected) colors.accent else colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Icon(
                        imageVector = if (state.isLocked) {
                            Icons.Default.Lock
                        } else if (isSelected) {
                            Icons.Default.CheckCircle
                        } else {
                            Icons.Default.AccountCircle
                        },
                        contentDescription = null,
                        tint = if (state.isLocked) WarningYellow else if (isSelected) colors.accent else colors.textSecondary,
                        modifier = Modifier.size(60.dp)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = persona.label,
                        color = colors.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    persona.handle?.let { handle ->
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (handle.startsWith("@")) handle else "@$handle",
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.accent.copy(alpha = 0.15f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = if (state.isUnlocked) {
                            "Hardware Enclave Unlocked"
                        } else {
                            "Hardware Enclave Locked · Tap to unlock vault"
                        },
                        color = if (state.isUnlocked) EmeraldGreen else RoseRed,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    if (isSelected) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(EmeraldGreen)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Active Signer",
                                color = EmeraldGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Text(
                            text = "Swipe to Activate",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // Minimal high-contrast page indicator dots
        if (signablePersonas.size > 1) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    signablePersonas.forEachIndexed { index, _ ->
                        val isActive = index == pagerState.currentPage
                        val activeDot = if (colors.isDark) Color(0xFFFFFFFF) else colors.accent
                        val inactiveDot = if (colors.isDark) Color(0xFF334155) else colors.border
                        Box(
                            modifier = Modifier
                                .size(if (isActive) 8.dp else 6.dp)
                                .clip(CircleShape)
                                .background(if (isActive) activeDot else inactiveDot)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Swipe card to switch identity",
                    color = colors.textSecondary,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Simple Mode Primary Action Bar: Scan QR + My QR
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onScanClick,
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .semantics { contentDescription = "Scan QR" },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Scan QR", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }

            Button(
                onClick = onMyQrClick,
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .semantics { contentDescription = "My QR" },
                colors = ButtonDefaults.buttonColors(containerColor = colors.card),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.QrCode, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("My QR", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // High-Contrast Peer Contacts Pill (elevated surfaceCard + 1.dp border for AUDITOR_DAYLIGHT over bright wallpapers)
        Surface(
            onClick = onContactsClick,
            color = colors.card,
            shape = CircleShape,
            shadowElevation = 2.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
            modifier = Modifier.semantics { contentDescription = "Open Peer Contacts" }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.People,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Peer Contacts",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun SimpleModeCard(
    persona: Persona,
    isUnlocked: Boolean,
    onScanClick: () -> Unit,
    onMyQrClick: () -> Unit,
    onPairClick: () -> Unit,
    onContactsClick: () -> Unit,
    onUnlockClick: () -> Unit = {}
) {
    SimpleModeCard(
        state = EnclaveViewState(
            activePersona = persona,
            availablePersonas = listOf(persona),
            status = if (isUnlocked) {
                me.iyou.mobile.core.domain.state.EnclaveStatus.Unlocked(null)
            } else {
                me.iyou.mobile.core.domain.state.EnclaveStatus.Locked
            },
            isSimpleMode = true
        ),
        onScanClick = onScanClick,
        onMyQrClick = onMyQrClick,
        onPairClick = onPairClick,
        onContactsClick = onContactsClick,
        onUnlockClick = onUnlockClick
    )
}

@Composable
fun EnclaveQuickActionBar(
    onScanClick: () -> Unit,
    onMyQrClick: () -> Unit,
    onPairClick: () -> Unit,
    onContactsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        QuickActionButton(
            icon = Icons.Default.QrCodeScanner,
            label = "Scan QR",
            isPrimary = true,
            onClick = onScanClick,
            modifier = Modifier.weight(1f)
        )
        QuickActionButton(
            icon = Icons.Default.QrCode,
            label = "My QR",
            isPrimary = false,
            onClick = onMyQrClick,
            modifier = Modifier.weight(1f)
        )
        QuickActionButton(
            icon = Icons.Default.Devices,
            label = "Pair Device",
            isPrimary = false,
            onClick = onPairClick,
            modifier = Modifier.weight(1f)
        )
        QuickActionButton(
            icon = Icons.Default.People,
            label = "Contacts",
            isPrimary = false,
            onClick = onContactsClick,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun QuickActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    contentDescription: String = label
) {
    val colors = LocalEnclaveColors.current
    Button(
        onClick = onClick,
        modifier = modifier
            .height(56.dp)
            .semantics { this.contentDescription = contentDescription },
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isPrimary) colors.accent else colors.card
        ),
        border = if (isPrimary) null else androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(4.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isPrimary) Color.White else colors.accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                color = if (isPrimary) Color.White else colors.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ActivePersonaCard(
    persona: Persona,
    isUnlocked: Boolean,
    unlockMode: EnclaveUnlockMode,
    onLockClick: () -> Unit,
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEnclaveColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, colors.accent.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.accent.copy(alpha = 0.10f))
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = if (isUnlocked) EmeraldGreen.copy(alpha = 0.15f) else WarningYellow.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isUnlocked) "UNLOCKED" else "LOCKED",
                            color = if (isUnlocked) EmeraldGreen else WarningYellow,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "ACTIVE SIGNER",
                        color = colors.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }

                TextButton(
                    onClick = if (isUnlocked) onLockClick else onUnlockClick,
                    modifier = Modifier.semantics {
                        contentDescription = if (isUnlocked) {
                            "Lock Sovereign Enclave"
                        } else {
                            "Unlock with Biometrics"
                        }
                    }
                ) {
                    Icon(
                        if (isUnlocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = if (isUnlocked) RoseRed else colors.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (isUnlocked) "Lock Now" else "Unlock",
                        color = if (isUnlocked) RoseRed else colors.accent,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = persona.label,
                    color = colors.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                persona.handle?.let { handle ->
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (handle.startsWith("@")) handle else "@$handle",
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Text(
                text = "Level ${persona.level} Persona • Index ${persona.index}",
                color = colors.textSecondary,
                fontSize = 12.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                color = colors.well,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = persona.didKey,
                    color = colors.textPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
fun PersonaRowItem(
    persona: Persona,
    isActive: Boolean,
    onSelect: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) colors.well else colors.card
        ),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isActive) colors.accent else colors.border
        ),
        onClick = onSelect
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = persona.label,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    if (persona.isRootAnchor) {
                        Surface(
                            color = WarningYellow.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "Restricted",
                                color = WarningYellow,
                                fontSize = 9.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        Surface(
                            color = if (isActive) colors.accent.copy(alpha = 0.18f) else colors.well,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = persona.tierLabel,
                                color = if (isActive) colors.accent else colors.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = persona.didKey,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isActive) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Active",
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
