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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.ui.components.QRCodeView
import me.iyou.mobile.ui.theme.*
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Composable
fun MyContactQrDialog(
    availablePersonas: List<Persona>,
    activePersona: Persona,
    onDismiss: () -> Unit
) {
    val shareablePersonas = remember(availablePersonas) {
        availablePersonas.filter { !it.isRootAnchor && it.active }
    }

    var selectedPersonaDid by remember {
        mutableStateOf(
            if (!activePersona.isRootAnchor && activePersona.active) activePersona.didKey
            else shareablePersonas.firstOrNull { it.isPublicPersona }?.didKey
                ?: shareablePersonas.firstOrNull()?.didKey ?: ""
        )
    }

    val currentPersona = remember(selectedPersonaDid, shareablePersonas, activePersona) {
        shareablePersonas.firstOrNull { it.didKey == selectedPersonaDid }
            ?: shareablePersonas.firstOrNull { it.isPublicPersona }
            ?: shareablePersonas.firstOrNull()
            ?: activePersona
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
    val scrollState = rememberScrollState()
    val pillScrollState = rememberScrollState()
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
                        text = "My Public Contact QR",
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

                // Persona Switcher Pills (L1 Public Persona default, L2+ Contextual, L0 strictly excluded)
                if (shareablePersonas.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(pillScrollState),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        shareablePersonas.forEach { p ->
                            val isSelected = p.didKey == currentPersona.didKey
                            val pillBorder = if (isSelected) colors.accent else colors.border
                            val pillBg = if (isSelected) colors.card else colors.well
                            val dotColor = if (p.level == 1) colors.accent else Color(0xFF8B5CF6)

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(pillBg)
                                    .border(1.dp, pillBorder, RoundedCornerShape(20.dp))
                                    .clickable { selectedPersonaDid = p.didKey }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = p.label,
                                    color = if (isSelected) colors.textPrimary else colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Crisp High-Contrast QR Code Card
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
                        QRCodeView(content = contactUri, sizeDp = 220.dp)

                        Spacer(modifier = Modifier.height(18.dp))

                        Text(
                            text = currentPersona.label,
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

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

                        Text(
                            text = "Level ${currentPersona.level} · Public Peer Anchor",
                            color = colors.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = currentPersona.didKey,
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Copy Contact Link Button
                Button(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("iyou Contact Link", contactUri)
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
                    Text(
                        text = if (hasCopied) "Link Copied!" else "Copy Contact Link",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Explanatory Subtitle
                Text(
                    text = "Level 0 Root Anchor is permanently offline. Peers connect directly to your Level 1 public address.",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
    }
}
