package me.iyou.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import me.iyou.mobile.core.domain.models.MobileVerifyRequest
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveViewState
import me.iyou.mobile.ui.theme.*

/**
 * Manual Challenge Signer: paste an `iyouauth://sign?...` URI (sign + submit to
 * `/auth/mobile-verify/`) or a raw challenge UUID (sign/copy the VP JSON only),
 * pick a non-Level-0 persona, and either submit or copy the signed
 * W3C Verifiable Presentation produced via `did_rust`.
 */
@Composable
fun ManualSignerDialog(
    state: EnclaveViewState,
    onIntent: (EnclaveIntent) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }

    val signablePersonas = remember(state.availablePersonas) {
        state.availablePersonas.filter {
            !it.isRootAnchor &&
                it.active &&
                it.level in MobileVerifyRequest.OPERATIONAL_DERIVATION_LEVELS &&
                it.index > 0L
        }
    }
    val initialPersona = remember(state.activePersona, signablePersonas) {
        if (!state.activePersona.isRootAnchor && state.activePersona.active && state.activePersona.level > 0 && state.activePersona.index > 0L) {
            state.activePersona
        } else {
            signablePersonas.firstOrNull() ?: state.activePersona
        }
    }
    var selectedPersona by remember(initialPersona) { mutableStateOf(initialPersona) }
    val canSign = input.isNotBlank() &&
        !selectedPersona.isRootAnchor &&
        selectedPersona.active &&
        selectedPersona.level > 0 &&
        selectedPersona.index > 0L

    fun dismiss() {
        onIntent(EnclaveIntent.DismissManualSignerResult)
        onDismiss()
    }

    Dialog(onDismissRequest = { dismiss() }) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = colors.card),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Manual Challenge Signer",
                    color = colors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Paste an iyouauth://sign URI to sign and submit, or a raw challenge UUID to sign and copy the VP JSON.",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        copied = false
                    },
                    label = { Text("iyouauth://sign?... or raw challenge UUID") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.border,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary
                    )
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "SIGNING WITH PERSONA",
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(6.dp))

                if (signablePersonas.isEmpty()) {
                    Text(
                        text = "No signable persona available. Set up the Pocket Enclave first.",
                        color = WarningYellow,
                        fontSize = 12.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        signablePersonas.forEach { persona ->
                            PersonaRowItem(
                                persona = persona,
                                isActive = persona.didKey == selectedPersona.didKey,
                                onSelect = {
                                    if (!persona.isRootAnchor && persona.level > 0 && persona.index > 0L) {
                                        selectedPersona = persona
                                    }
                                }
                            )
                        }
                    }
                }

                state.manualSignerStatusMessage?.let { message ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = message, color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                state.error?.let { error ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = error.message, color = RoseRed, fontSize = 12.sp)
                }

                state.manualSignerVpJson?.let { vpJson ->
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "SIGNED VERIFIABLE PRESENTATION",
                        color = colors.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = colors.well,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = vpJson,
                            color = colors.textPrimary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Signed Verifiable Presentation", vpJson))
                            copied = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (copied) "Copied VP JSON" else "Copy VP JSON")
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { dismiss() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Close")
                    }

                    Button(
                        onClick = {
                            if (canSign) onIntent(EnclaveIntent.SignManualChallenge(input.trim(), selectedPersona))
                        },
                        enabled = canSign,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Sign VP")
                    }

                    Button(
                        onClick = {
                            if (canSign) onIntent(EnclaveIntent.SubmitManualChallenge(input.trim(), selectedPersona))
                        },
                        enabled = canSign,
                        modifier = Modifier.weight(1.4f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Sign & Submit")
                    }
                }
            }
        }
    }
}
