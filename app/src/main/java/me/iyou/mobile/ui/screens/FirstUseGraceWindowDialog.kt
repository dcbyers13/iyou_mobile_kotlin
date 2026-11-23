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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.state.GraceWindowDuration
import me.iyou.mobile.ui.theme.*

private val EmeraldBadgeGreen = Color(0xFF10B981)

/**
 * First-use setup modal presenting high-contrast auto-lock timer options per OMNI-ENCLAVE-UI-V1.
 * Appears once upon initial enclave unlock (after creation, desktop pairing, or backup restore).
 */
@Composable
fun FirstUseGraceWindowDialog(
    initialDuration: GraceWindowDuration = GraceWindowDuration.FIVE_MINUTES,
    onConfirm: (GraceWindowDuration) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    var selectedDuration by remember { mutableStateOf(initialDuration) }
    val haptic = LocalHapticFeedback.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.7f))
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.key == Key.Enter) {
                            onConfirm(selectedDuration)
                            true
                        } else if (keyEvent.key == Key.Escape) {
                            onDismiss()
                            true
                        } else {
                            false
                        }
                    }
                    .semantics { contentDescription = "Choose Your Auto-Lock Timer Dialog" },
                colors = CardDefaults.cardColors(containerColor = colors.card),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Top Bar with Skip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.semantics { contentDescription = "Skip auto-lock timer setup" }
                        ) {
                            Text("Skip", color = colors.textSecondary, fontSize = 13.sp)
                        }
                    }

                    // Header Timer Emblem & Typography
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Choose Your Auto-Lock Timer",
                        color = colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "Set how long your enclave stays unlocked after authenticating. You can change this anytime in Settings.",
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    // Three Accessible Options
                    AutoLockOptionCard(
                        duration = GraceWindowDuration.IMMEDIATE,
                        title = "Immediate (0m)",
                        badge = null,
                        description = "Locks immediately when leaving the app or switching tasks.",
                        icon = Icons.Default.Bolt,
                        isSelected = selectedDuration == GraceWindowDuration.IMMEDIATE,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selectedDuration = GraceWindowDuration.IMMEDIATE
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    AutoLockOptionCard(
                        duration = GraceWindowDuration.FIVE_MINUTES,
                        title = "5 Minutes",
                        badge = "Recommended",
                        description = "Stays unlocked for 5 minutes of inactivity before requiring authentication.",
                        icon = Icons.Default.Timer,
                        isSelected = selectedDuration == GraceWindowDuration.FIVE_MINUTES,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selectedDuration = GraceWindowDuration.FIVE_MINUTES
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    AutoLockOptionCard(
                        duration = GraceWindowDuration.FIFTEEN_MINUTES,
                        title = "15 Minutes",
                        badge = null,
                        description = "Longer grace period for continuous multi-tasking across apps.",
                        icon = Icons.Default.Schedule,
                        isSelected = selectedDuration == GraceWindowDuration.FIFTEEN_MINUTES,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selectedDuration = GraceWindowDuration.FIFTEEN_MINUTES
                        }
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // Primary Confirm Action
                    Button(
                        onClick = { onConfirm(selectedDuration) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .semantics { contentDescription = "Confirm and continue with ${selectedDuration.displayName}" },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = "Confirm & Continue",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoLockOptionCard(
    duration: GraceWindowDuration,
    title: String,
    badge: String?,
    description: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    val borderColor = if (isSelected) colors.accent else colors.border
    val containerColor = if (isSelected) colors.accent.copy(alpha = 0.12f) else colors.well

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            )
            .semantics {
                val badgeText = if (badge != null) ", $badge" else ""
                val stateText = if (isSelected) "Selected" else "Not selected"
                contentDescription = "$title$badgeText. $description. $stateText."
            },
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) colors.accent else colors.textSecondary,
                modifier = Modifier
                    .size(24.dp)
                    .padding(top = 2.dp)
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    if (badge != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(EmeraldBadgeGreen.copy(alpha = 0.15f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = badge,
                                color = EmeraldBadgeGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = description,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}
