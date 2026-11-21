package me.iyou.mobile.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.core.domain.state.RelayStatus
import me.iyou.mobile.ui.theme.*

@Composable
fun MainAppScreen(
    state: EnclaveViewState,
    onIntent: (EnclaveIntent) -> Unit,
    onScanScanned: (String) -> Unit
) {
    var showScanner by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showPassphraseUnlock by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        when (state.status) {
            is EnclaveStatus.Booting -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = PrimaryBlue)
                }
            }
            is EnclaveStatus.Uninitialized -> {
                OnboardingScreen(
                    onInitialize = { onIntent(EnclaveIntent.CreateNewEnclave) },
                    onLinkDesktop = { showScanner = true }
                )
            }
            else -> {
                VaultDashboardScreen(
                    state = state,
                    onScanClick = { showScanner = true },
                    onPairClick = {
                        onIntent(EnclaveIntent.HandleScannedUri("iyouhome://pair?frame_id=sample-frame&x25519=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20&nonce=0102030405060708090a0b0c&relay=wss%3A%2F%2Frelay.iyou.me&ver=1"))
                    },
                    onSettingsClick = { showSettings = true },
                    onLockClick = { onIntent(EnclaveIntent.LockNow) },
                    onUnlockClick = {
                        if (state.unlockMode == EnclaveUnlockMode.PASSPHRASE_ONLY) {
                            showPassphraseUnlock = true
                        } else {
                            onIntent(EnclaveIntent.UnlockWithBiometrics)
                        }
                    },
                    onSelectPersona = { persona -> onIntent(EnclaveIntent.SelectPersona(persona)) },
                    onProbeRelay = { onIntent(EnclaveIntent.ProbeRelay) }
                )
            }
        }

        // Dialogs & Sheets
        if (showScanner) {
            QRScannerDialog(
                onDismiss = { showScanner = false },
                onBarcodeScanned = { barcode ->
                    showScanner = false
                    onScanScanned(barcode)
                }
            )
        }

        if (showSettings) {
            SettingsDialog(
                state = state,
                onDismiss = { showSettings = false },
                onIntent = onIntent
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

        state.pendingChallenge?.let { challenge ->
            ChallengeApprovalDialog(
                challenge = challenge,
                activePersona = state.activePersona,
                availablePersonas = state.availablePersonas,
                onApprove = { persona -> onIntent(EnclaveIntent.ApproveChallenge(challenge, persona)) },
                onReject = { onIntent(EnclaveIntent.RejectChallenge) }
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
                onPair = { pin -> onIntent(EnclaveIntent.PairDesktop(uri, pin)) },
                onDismiss = { onIntent(EnclaveIntent.DismissPairing) }
            )
        }

        if (state.status is EnclaveStatus.ChallengeSuccess) {
            val nextUrl = (state.status as EnclaveStatus.ChallengeSuccess).nextUrlString
            ChallengeSuccessDialog(
                nextUrl = nextUrl,
                onDismiss = { onIntent(EnclaveIntent.DismissChallengeSuccess) }
            )
        }
    }
}

@Composable
fun VaultDashboardScreen(
    state: EnclaveViewState,
    onScanClick: () -> Unit,
    onPairClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onLockClick: () -> Unit,
    onUnlockClick: () -> Unit,
    onSelectPersona: (Persona) -> Unit,
    onProbeRelay: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasDark)
            .padding(16.dp)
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
                        .background(PrimaryBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "iy",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "iyou_",
                        color = TextSlate100,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Pocket Enclave",
                        color = TextSlate400,
                        fontSize = 12.sp
                    )
                }
            }

            // Relay Latency HUD Pill
            RelayLatencyPill(
                status = state.relayStatus,
                onClick = onProbeRelay
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Active Persona Card
        ActivePersonaCard(
            persona = state.activePersona,
            isUnlocked = state.isUnlocked,
            unlockMode = state.unlockMode,
            onLockClick = onLockClick,
            onUnlockClick = onUnlockClick
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Action Buttons Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onScanClick,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Scan QR", fontSize = 13.sp)
            }

            OutlinedButton(
                onClick = onPairClick,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSlate100),
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Link Home", fontSize = 13.sp)
            }

            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceDark)
            ) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = TextSlate100)
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Personas Section
        Text(
            text = "PERSONAS (PROJECT ZERO)",
            color = TextSlate400,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp
        )

        Spacer(modifier = Modifier.height(8.dp))

        state.availablePersonas.forEach { persona ->
            PersonaRowItem(
                persona = persona,
                isActive = persona.didKey == state.activePersona.didKey,
                onSelect = { onSelectPersona(persona) }
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Status or Error Toast
        state.statusMessage?.let { msg ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = msg,
                    color = SuccessGreen,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        state.error?.let { err ->
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = err.message,
                    color = ErrorRed,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
fun RelayLatencyPill(
    status: RelayStatus,
    onClick: () -> Unit
) {
    val (dotColor, text) = when (status) {
        is RelayStatus.Connected -> SuccessGreen to "${status.latencyMs.toInt()}ms"
        is RelayStatus.Degraded -> WarningYellow to "${status.latencyMs.toInt()}ms"
        is RelayStatus.Offline -> ErrorRed to "offline"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = SurfaceDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                color = TextSlate100,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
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
    onUnlockClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (isUnlocked) SuccessGreen.copy(alpha = 0.15f) else WarningYellow.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = if (isUnlocked) "UNLOCKED" else "LOCKED",
                        color = if (isUnlocked) SuccessGreen else WarningYellow,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                TextButton(
                    onClick = if (isUnlocked) onLockClick else onUnlockClick
                ) {
                    Icon(
                        if (isUnlocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = if (isUnlocked) ErrorRed else PrimaryBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (isUnlocked) "Lock Now" else "Unlock",
                        color = if (isUnlocked) ErrorRed else PrimaryBlue,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = persona.label,
                color = TextSlate100,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "Level ${persona.level} Persona • Index ${persona.index}",
                color = TextSlate400,
                fontSize = 12.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                color = SurfaceCard,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = persona.didKey,
                    color = TextSlate100,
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) SurfaceCard else SurfaceDark
        ),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isActive) PrimaryBlue else BorderDark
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
                        color = TextSlate100,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    if (persona.isRootAnchor) {
                        Spacer(modifier = Modifier.width(6.dp))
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
                    }
                }
                Text(
                    text = persona.didKey,
                    color = TextSlate400,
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
                    tint = PrimaryBlue,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
