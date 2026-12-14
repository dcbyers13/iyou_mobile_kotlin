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
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.ui.components.QRCodeView
import me.iyou.mobile.ui.theme.*
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private const val TIER_INNER_CIRCLE = "Level0"
private const val TIER_TRUSTED_ALLIANCE = "Level0_5"

@Composable
fun ShareIdentityCardDialog(
    availablePersonas: List<Persona>,
    onSignCard: (trustTier: String, disclosedIndices: List<Long>, recipientDid: String?) -> String?,
    onDismiss: () -> Unit
) {
    val nonL0Personas = remember(availablePersonas) {
        availablePersonas.filter { !it.isRootAnchor && it.active }
    }

    var trustTier by remember { mutableStateOf(TIER_TRUSTED_ALLIANCE) } // "Level0" or "Level0_5"
    var selectedIndices by remember {
        mutableStateOf(nonL0Personas.map { it.index }.toSet())
    }
    var cardPayload by remember { mutableStateOf<String?>(null) }
    var cardUri by remember { mutableStateOf("") }
    var hasCopied by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val isInnerCircle = trustTier == TIER_INNER_CIRCLE
    val isTrustedAlliance = trustTier == TIER_TRUSTED_ALLIANCE
    // Level 0 has no selective disclosure: every signable L1/L2+ alias is forced into the card.
    val allSignableIndices = remember(nonL0Personas) { nonL0Personas.map { it.index }.toSet() }
    val effectiveIndices = if (isInnerCircle) allSignableIndices else selectedIndices

    fun refreshCard() {
        try {
            val signed = onSignCard(trustTier, effectiveIndices.toList(), null)
            if (signed != null) {
                cardPayload = signed
                val encCard = URLEncoder.encode(signed, StandardCharsets.UTF_8.name())
                cardUri = "iyoucard://claim?card=$encCard"
                errorMessage = null
            } else {
                errorMessage = "Unlock enclave session to sign disclosure card."
            }
        } catch (e: Exception) {
            errorMessage = e.message ?: "Failed to generate card"
        }
    }

    LaunchedEffect(trustTier, effectiveIndices) {
        refreshCard()
    }

    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val colors = LocalEnclaveColors.current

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
                        text = "Share Identity Card",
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

                // Trust Tier Selector
                Text(
                    text = "TRUST RELATIONSHIP TIER",
                    color = TextSlate400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Trusted Alliance (Level 0.5) is the safe default and is listed first.
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { trustTier = TIER_TRUSTED_ALLIANCE },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isTrustedAlliance) colors.card else colors.well
                        ),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isTrustedAlliance) colors.accent else colors.border
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "Trusted Alliance",
                                color = if (isTrustedAlliance) colors.accent else colors.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Level 0.5 selective disclosure",
                                color = colors.textSecondary,
                                fontSize = 10.sp
                            )
                        }
                    }

                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { trustTier = TIER_INNER_CIRCLE },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isInnerCircle) Color(0xFF2E1065) else SurfaceDark
                        ),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isInnerCircle) Color(0xFFA855F7) else BorderDark
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "Inner Circle",
                                color = if (isInnerCircle) Color(0xFFA855F7) else TextSlate100,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Level 0 Root Anchor attestation",
                                color = TextSlate400,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                if (isInnerCircle) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = RoseRed.copy(alpha = 0.12f)),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RoseRed.copy(alpha = 0.6f))
                    ) {
                        Row(modifier = Modifier.padding(12.dp)) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = RoseRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Permanent Root Anchor disclosure",
                                    color = RoseRed,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Inner Circle (Level 0) permanently reveals your Root Anchor DID to this peer. " +
                                        "It cannot be un-seen — even after a Kind 9113 revocation. " +
                                        "Use Trusted Alliance (Level 0.5) for initial vetting.",
                                    color = colors.textPrimary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Disclosed Personas Checkboxes
                Text(
                    text = "DISCLOSED PERSONAS",
                    color = TextSlate400,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth()
                )

                if (isInnerCircle) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "All personas are included automatically with Inner Circle (Level 0)",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                nonL0Personas.forEach { p ->
                    val isChecked = effectiveIndices.contains(p.index)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (isInnerCircle) 0.55f else 1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.well)
                            .clickable(enabled = !isInnerCircle) {
                                selectedIndices = if (isChecked) {
                                    if (selectedIndices.size > 1) selectedIndices - p.index else selectedIndices
                                } else {
                                    selectedIndices + p.index
                                }
                            }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = null,
                            enabled = !isInnerCircle,
                            colors = CheckboxDefaults.colors(checkedColor = colors.accent)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(p.label, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Index ${p.index} · ${p.didKey.take(16)}...", color = colors.textSecondary, fontSize = 10.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                Spacer(modifier = Modifier.height(18.dp))

                if (cardUri.isNotEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            QRCodeView(content = cardUri, sizeDp = 200.dp)

                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = "Scan to Claim $trustTier Identity Card",
                                color = TextSlate100,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("iyou Disclosure Card", cardUri)
                            clipboard.setPrimaryClip(clip)
                            hasCopied = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hasCopied) EmeraldGreen else colors.accent
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = if (hasCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (hasCopied) "Card Copied!" else "Copy Card Link")
                    }
                }

                errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(err, color = RoseRed, fontSize = 12.sp)
                }
            }
        }
    }
}
