package me.iyou.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    DESKTOP_PAIRING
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
    onRevokeContact: (String) -> Unit,
    onSignCard: (trustTier: String, disclosedIndices: List<Long>, recipientDid: String?) -> String?,
    onExportBackup: (passphrase: String) -> String,
    onImportBackup: (payload: String, passphrase: String) -> PairedVaultManifest,
    onIntent: (EnclaveIntent) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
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
                        .background(CanvasDark)
                        .border(1.dp, BorderDark)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    DashboardHeader(
                        state = state,
                        onProbeRelay = onProbeRelay,
                        onSettingsClick = { activeDetailTab = DetailPaneTab.SETTINGS }
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Unbacked Vault Banner (Dismissible gentle reminder)
                    if (!state.hasBackedUpVault && !state.isDependentLeaf && !state.isUnbackedBannerDismissed) {
                        UnbackedVaultBanner(
                            onBackupClick = { activeDetailTab = DetailPaneTab.BACKUP },
                            onDismiss = { onIntent(EnclaveIntent.DismissUnbackedBanner) }
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    // Dependent Leaf Indicator
                    if (state.isDependentLeaf) {
                        DependentLeafBanner()
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    // Active Persona Card
                    ActivePersonaCard(
                        persona = state.activePersona,
                        isUnlocked = state.isUnlocked,
                        unlockMode = state.unlockMode,
                        onLockClick = onLockClick,
                        onUnlockClick = onUnlockClick
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Action Buttons Grid
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onScanClick,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Scan QR code with camera" },
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Scan QR", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { activeDetailTab = DetailPaneTab.MY_QR },
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "View My Contact QR code" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (activeDetailTab == DetailPaneTab.MY_QR) PrimaryBlue.copy(alpha = 0.2f) else SurfaceDark
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, PrimaryBlue),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.QrCode, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("My QR", color = TextSlate100, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { activeDetailTab = DetailPaneTab.CONTACTS },
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "View Sovereign Peer Contacts (${contacts.size})" },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (activeDetailTab == DetailPaneTab.CONTACTS) PrimaryBlue else TextSlate100
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (activeDetailTab == DetailPaneTab.CONTACTS) PrimaryBlue else BorderDark
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Contacts", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = { activeDetailTab = DetailPaneTab.SHARE_CARD },
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Share Identity Card" },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (activeDetailTab == DetailPaneTab.SHARE_CARD) PrimaryBlue else TextSlate100
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (activeDetailTab == DetailPaneTab.SHARE_CARD) PrimaryBlue else BorderDark
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Share Card", fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Personas Selector Section
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PERSONAS (PROJECT ZERO)",
                            color = TextSlate400,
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
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp), tint = PrimaryBlue)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ New (L2)", color = PrimaryBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    state.availablePersonas.filter { !it.isRootAnchor }.forEach { persona ->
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
                        color = TextSlate400,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    AccessibleGraceWindowSelector(
                        selected = state.graceWindow,
                        onSelect = { onIntent(EnclaveIntent.SetGraceWindow(it)) }
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    // Panic Lock
                    Button(
                        onClick = onPanicLock,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Panic Lock: purge all volatile root seed buffers from memory" },
                        colors = ButtonDefaults.buttonColors(containerColor = RoseRed.copy(alpha = 0.15f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = RoseRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Panic Lock (Purge Memory)", color = RoseRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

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
                        .background(CanvasDark)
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
                    }
                }
            }
        } else {
            // Compact Phone Layout
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CanvasDark)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                DashboardHeader(
                    state = state,
                    onProbeRelay = onProbeRelay,
                    onSettingsClick = onSettingsClick
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Unbacked Vault Banner
                if (!state.hasBackedUpVault && !state.isDependentLeaf && !state.isUnbackedBannerDismissed) {
                    UnbackedVaultBanner(
                        onBackupClick = onOpenVaultBackup,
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
                        persona = state.activePersona,
                        isUnlocked = state.isUnlocked,
                        onScanClick = onScanClick,
                        onMyQrClick = onMyQrClick,
                        onContactsClick = onContactsClick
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

                    // Compact Phone Action Bar: Scan QR & My QR side by side
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onScanClick,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Scan QR code" },
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Scan QR", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = onMyQrClick,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Show My Contact QR" },
                            colors = ButtonDefaults.buttonColors(containerColor = SurfaceDark),
                            border = androidx.compose.foundation.BorderStroke(1.dp, PrimaryBlue),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.QrCode, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("My QR", color = TextSlate100, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = onContactsClick,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Contacts" },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSlate100),
                            border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Contacts", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = onPairClick,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Pair with desktop" },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSlate100),
                            border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pair", fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PERSONAS (PROJECT ZERO)",
                            color = TextSlate400,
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
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp), tint = PrimaryBlue)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ New Persona (L2)", color = PrimaryBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    state.availablePersonas.filter { !it.isRootAnchor }.forEach { persona ->
                        PersonaRowItem(
                            persona = persona,
                            isActive = persona.didKey == state.activePersona.didKey,
                            onSelect = { onSelectPersona(persona) }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "BIOMETRIC GRACE WINDOW",
                        color = TextSlate400,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    AccessibleGraceWindowSelector(
                        selected = state.graceWindow,
                        onSelect = { onIntent(EnclaveIntent.SetGraceWindow(it)) }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = onPanicLock,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Panic lock: purge memory" },
                        colors = ButtonDefaults.buttonColors(containerColor = RoseRed.copy(alpha = 0.15f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = RoseRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Panic Lock (Purge Memory)", color = RoseRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                state.statusMessage?.let { msg ->
                    Text(msg, color = EmeraldGreen, fontSize = 12.sp)
                }
                state.error?.let { err ->
                    Text(err.message, color = RoseRed, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun DashboardHeader(
    state: EnclaveViewState,
    onProbeRelay: () -> Unit,
    onSettingsClick: () -> Unit
) {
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
                    .background(PrimaryBlue),
                contentAlignment = Alignment.Center
            ) {
                Text("iy", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text("iyou_", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (state.isUnlocked) "Hardware Enclave Active" else "Hardware Enclave Locked",
                    color = if (state.isUnlocked) EmeraldGreen else RoseRed,
                    fontSize = 12.sp
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RelayLatencyPill(status = state.relayStatus, onClick = onProbeRelay)
            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceDark)
                    .semantics { contentDescription = "Enclave Settings" }
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = TextSlate100)
            }
        }
    }
}

@Composable
fun UnbackedVaultBanner(
    onBackupClick: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Vault Not Backed Up Warning Banner" },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF422006)),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD97706)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Vault Not Backed Up", color = TextSlate100, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp).semantics { contentDescription = "Dismiss backup warning" }
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, tint = TextSlate400, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "This sovereign vault exists only on this device. Back up your vault or link to desktop to prevent permanent identity loss.",
                color = TextSlate100.copy(alpha = 0.85f),
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onBackupClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(34.dp).semantics { contentDescription = "Back Up Vault Now" }
            ) {
                Text("Back Up Now", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
    onSelect: (GraceWindowDuration) -> Void? = null,
    onSelectGw: (GraceWindowDuration) -> Unit = {}
) {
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
                    .clickable { onSelectGw(gw) }
                    .semantics {
                        contentDescription = "${gw.displayName}, ${if (isSelected) "selected" else "not selected"}"
                    },
                color = if (isSelected) PrimaryBlue else SurfaceDark,
                border = androidx.compose.foundation.BorderStroke(1.dp, if (isSelected) PrimaryBlue else BorderDark),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = gw.displayName.substringBefore(" ("),
                    fontSize = 12.sp,
                    color = TextSlate100,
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
        availablePersonas.filter { !it.isRootAnchor }
    }
    var selectedPersonaDid by remember {
        mutableStateOf(
            if (!activePersona.isRootAnchor) activePersona.didKey
            else shareablePersonas.firstOrNull { it.isPublicPersona }?.didKey ?: ""
        )
    }
    val currentPersona = remember(selectedPersonaDid, shareablePersonas, activePersona) {
        shareablePersonas.firstOrNull { it.didKey == selectedPersonaDid } ?: activePersona
    }

    val contactUri = remember(currentPersona) {
        val encDid = URLEncoder.encode(currentPersona.didKey, StandardCharsets.UTF_8.name())
        val encName = URLEncoder.encode(currentPersona.label, StandardCharsets.UTF_8.name())
        "iyoucontact://add?did=$encDid&pubkey=&name=$encName&level=${currentPersona.level}&ver=1"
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
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { selectedPersonaDid = p.didKey },
                        color = if (isSelected) SurfaceCard else SurfaceDark,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isSelected) PrimaryBlue else BorderDark),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            p.label,
                            color = if (isSelected) TextSlate100 else TextSlate400,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }

        Card(
            modifier = Modifier.widthIn(max = 340.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                QRCodeView(content = contactUri, sizeDp = 220.dp)
                Spacer(modifier = Modifier.height(16.dp))
                Text(currentPersona.label, color = TextSlate100, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Level ${currentPersona.level} • Sovereign Public Anchor", color = PrimaryBlue, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    currentPersona.didKey,
                    color = TextSlate400,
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
            colors = ButtonDefaults.buttonColors(containerColor = if (hasCopied) EmeraldGreen else PrimaryBlue),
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

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Sovereign Peer Contacts (${contacts.size})", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onShareCard, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceDark)) {
                    Icon(Icons.Default.Share, contentDescription = "Share Identity Card", tint = PrimaryBlue)
                }
                IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceDark)) {
                    Icon(Icons.Default.Close, contentDescription = "Close Detail Pane", tint = TextSlate100)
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
                focusedBorderColor = PrimaryBlue,
                unfocusedBorderColor = BorderDark,
                focusedTextColor = TextSlate100,
                unfocusedTextColor = TextSlate100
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
            onOpenVaultBackup = onOpenBackup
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
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Desktop Enclave Pairing", color = TextSlate100, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceDark)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSlate100)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Icon(Icons.Default.Link, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(64.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text("Scan Desktop Pairing QR Code", color = TextSlate100, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))
        Text("On your computer running iyou_home, open Link Mobile Enclave and scan the QR code.", color = TextSlate400, fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onPairClick, colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue), shape = RoundedCornerShape(12.dp)) {
            Text("Launch Pairing Flow")
        }
    }
}

@Composable
fun SimpleModeCard(
    persona: Persona,
    isUnlocked: Boolean,
    onScanClick: () -> Unit,
    onMyQrClick: () -> Unit,
    onContactsClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
    ) {
        Column(
            modifier = Modifier.padding(24.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Default.AccountCircle, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(64.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Text(persona.label, color = TextSlate100, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isUnlocked) "Hardware Enclave Unlocked" else "Hardware Enclave Locked",
                color = if (isUnlocked) EmeraldGreen else RoseRed,
                fontSize = 13.sp
            )
        }
    }

    Spacer(modifier = Modifier.height(18.dp))

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onScanClick,
            modifier = Modifier.weight(1f).height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Scan to Sign", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }

        Button(
            onClick = onMyQrClick,
            modifier = Modifier.weight(1f).height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SurfaceCard),
            border = androidx.compose.foundation.BorderStroke(1.dp, PrimaryBlue),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.QrCode, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("My QR", color = TextSlate100, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    OutlinedButton(
        onClick = onContactsClick,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSlate100),
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark),
        shape = RoundedCornerShape(12.dp)
    ) {
        Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Peer Contacts", fontSize = 13.sp)
    }
}
