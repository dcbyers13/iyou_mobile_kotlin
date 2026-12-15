package me.iyou.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.EnclaveUnlockMode
import me.iyou.mobile.core.domain.models.MobileVerifyRequest
import me.iyou.mobile.core.domain.models.NostrEventSignRequest
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.ui.theme.EmeraldGreen
import me.iyou.mobile.ui.theme.LocalEnclaveColors
import me.iyou.mobile.ui.theme.RoseRed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Explicit approval ceremony dialog for inbound `iyouauth://sign-event` Nostr
 * event signing requests from mobile browsers and ecosystem PWAs.
 *
 * Security Invariants:
 * - Strictly excludes Level 0 Root Anchor (`derivationIndex == 0` / `level == 0`)
 *   and archived (`active == false`) personas from the signer picker.
 * - Never silently auto-signs; requires explicit user tap on "Approve & Sign".
 * - Supports inline biometric unlock or inline PIN entry when locked.
 */
@Composable
fun EventSignApprovalDialog(
    request: NostrEventSignRequest,
    activePersona: Persona,
    availablePersonas: List<Persona>,
    activeRelayUrl: String = "wss://relay.iyou.me",
    status: EnclaveStatus = EnclaveStatus.Unlocked(null),
    unlockMode: EnclaveUnlockMode = EnclaveUnlockMode.BIOMETRIC_ONLY,
    isStepUpLockActive: Boolean = false,
    hasConfiguredPin: Boolean = false,
    error: EnclaveError? = null,
    onApprove: (Persona) -> Unit,
    onApproveWithPassphrase: (String, Persona) -> Unit,
    onReject: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    val scrollState = rememberScrollState()
    val tagsScrollState = rememberScrollState()
    val personaScrollState = rememberScrollState()

    val needsSetup = status is EnclaveStatus.Uninitialized
    val isLocked = status is EnclaveStatus.Locked
    val requiresInlinePassphrase = isLocked && (unlockMode.requiresPassphrase || (isStepUpLockActive && hasConfiguredPin))

    // Strictly non-L0, active personas (L1 Primary + active L2+ contextual burners).
    val signablePersonas = remember(availablePersonas) {
        availablePersonas.filter {
            !it.isRootAnchor &&
                it.active &&
                it.level in MobileVerifyRequest.OPERATIONAL_DERIVATION_LEVELS &&
                it.index >= 1L
        }
    }
    val initialPersona = remember(activePersona, signablePersonas) {
        if (!activePersona.isRootAnchor && activePersona.active && activePersona.level > 0 && activePersona.index >= 1L) {
            activePersona
        } else {
            signablePersonas.firstOrNull() ?: activePersona
        }
    }
    var selectedPersona by remember(initialPersona) { mutableStateOf(initialPersona) }
    var passphrase by remember { mutableStateOf("") }

    val canApprove = !needsSetup &&
        !selectedPersona.isRootAnchor &&
        selectedPersona.active &&
        selectedPersona.level > 0 &&
        selectedPersona.index >= 1L &&
        (!requiresInlinePassphrase || passphrase.isNotBlank())

    val prettyJson = remember { Json { prettyPrint = true } }
    val trimmedContent = remember(request.content) { request.content.trim() }
    val isJsonContent = remember(trimmedContent) {
        trimmedContent.startsWith("{") || trimmedContent.startsWith("[")
    }
    val formattedContent = remember(trimmedContent, isJsonContent) {
        if (trimmedContent.isEmpty()) {
            "(Empty content)"
        } else if (isJsonContent) {
            try {
                prettyJson.encodeToString(Json.parseToJsonElement(trimmedContent))
            } catch (_: Exception) {
                trimmedContent
            }
        } else {
            trimmedContent
        }
    }

    val targetRelayLabel = remember(request.relayUrl, activeRelayUrl) {
        request.relayUrl?.toString()
            ?: activeRelayUrl.takeIf { it.isNotBlank() }
            ?: "wss://relay.iyou.me"
    }

    val kindIcon = remember(request.kind) {
        when (request.kind) {
            1 -> Icons.Default.ChatBubble
            4 -> Icons.Default.Lock
            7 -> Icons.Default.Favorite
            1112 -> Icons.Default.HowToVote
            30023 -> Icons.Default.Description
            30078 -> Icons.Default.Inventory2
            else -> Icons.Default.Bolt
        }
    }

    if (needsSetup) {
        Dialog(onDismissRequest = onReject) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, colors.border)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Sign Nostr Event",
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Set Up Pocket Enclave First",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Finish setting up your Pocket Enclave, then return to sign ${request.kindDisplayTitle}.",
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
                        Text("Set Up Pocket Enclave First", color = Color.White)
                    }
                }
            }
        }
        return
    }

    Dialog(
        onDismissRequest = onReject,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(20.dp)),
            color = colors.card,
            border = BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = kindIcon,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Sign Nostr Event",
                                color = colors.textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = request.returnUrl?.host?.takeIf { it.isNotEmpty() }
                                    ?.let { "Requested by $it" }
                                    ?: "Review event details before signing with your iyou enclave key.",
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = onReject,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.well)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss event signing",
                            tint = colors.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Event Kind Badge
                Surface(
                    color = colors.accent.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                    shape = CircleShape,
                    modifier = Modifier.semantics {
                        contentDescription = "Event type: ${request.kindDisplayTitle}"
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Label,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = request.kindDisplayTitle,
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                ) {
                    // Content & Relay Preview Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.well,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "EVENT CONTENT",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                                request.createdAt?.let { ts ->
                                    Text(
                                        text = SimpleDateFormat("MMM d, h:mm a", Locale.US)
                                            .format(Date(ts * 1000L)),
                                        color = colors.textSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = colors.card,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = formattedContent,
                                    color = colors.textPrimary,
                                    fontSize = if (isJsonContent) 11.sp else 13.sp,
                                    fontFamily = if (isJsonContent) FontFamily.Monospace else FontFamily.Default,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }

                            if (request.tags.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "TAGS (${request.tags.size})",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(tagsScrollState),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    request.tags.take(8).forEach { tag ->
                                        Surface(
                                            color = colors.card,
                                            shape = CircleShape,
                                            border = BorderStroke(1.dp, colors.border)
                                        ) {
                                            Text(
                                                text = tag.joinToString(": "),
                                                color = colors.textSecondary,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = colors.border)
                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Sensors,
                                    contentDescription = null,
                                    tint = EmeraldGreen,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Relay:",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = targetRelayLabel,
                                    color = colors.textPrimary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Signing Persona Selector (Non-L0, Active Only)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.well,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SIGNING PERSONA",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    text = selectedPersona.tierLabel,
                                    color = colors.accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            val displayedPersonas = if (signablePersonas.isNotEmpty()) signablePersonas else listOf(selectedPersona)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(personaScrollState),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                displayedPersonas.forEach { persona ->
                                    val isPicked = persona.didKey == selectedPersona.didKey
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (isPicked) colors.accent.copy(alpha = 0.16f) else colors.card)
                                            .border(
                                                width = 1.dp,
                                                color = if (isPicked) colors.accent else colors.border,
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                if (!persona.isRootAnchor && persona.active && persona.index >= 1L) {
                                                    selectedPersona = persona
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 7.dp)
                                            .semantics {
                                                contentDescription = "Sign as ${persona.label}, ${persona.tierLabel}"
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (isPicked) colors.accent else colors.textSecondary)
                                        )
                                        Text(
                                            text = persona.label,
                                            color = if (isPicked) colors.textPrimary else colors.textSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Medium
                                        )
                                        persona.handle?.takeIf { it.isNotBlank() }?.let { handle ->
                                            Text(
                                                text = if (handle.startsWith("@")) handle else "@$handle",
                                                color = if (isPicked) colors.accent else colors.textSecondary,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                            }

                            selectedPersona.nostrPubkeyHex?.takeIf { it.isNotBlank() }?.let { pubHex ->
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "npub hex: ${pubHex.take(20)}...",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    // Error banner if needed
                    error?.let { err ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = RoseRed.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, RoseRed.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = RoseRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = err.message,
                                    color = colors.textPrimary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    // Inline unlock gate when locked
                    if (requiresInlinePassphrase) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "UNLOCK TO SIGN",
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("Vault PIN / Passphrase") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.border,
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary
                            )
                        )
                    } else if (isLocked) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Approving will unlock with biometrics first, then sign and publish this event.",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Ceremony Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onReject,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseRed),
                        border = BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Reject", fontWeight = FontWeight.SemiBold)
                    }

                    val signLabel = if (requiresInlinePassphrase) {
                        "Unlock & Sign"
                    } else {
                        "Approve & Sign with Biometrics"
                    }
                    Button(
                        onClick = {
                            if (!canApprove) return@Button
                            if (requiresInlinePassphrase) {
                                onApproveWithPassphrase(passphrase, selectedPersona)
                            } else {
                                onApprove(selectedPersona)
                            }
                        },
                        enabled = canApprove,
                        modifier = Modifier
                            .weight(1.3f)
                            .semantics { contentDescription = signLabel },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = signLabel,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
