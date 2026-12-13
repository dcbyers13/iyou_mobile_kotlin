package me.iyou.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.ui.theme.EmeraldGreen
import me.iyou.mobile.ui.theme.LocalEnclaveColors
import me.iyou.mobile.ui.theme.WarningYellow

/**
 * Theme-aware (`Obsidian Dark` / `Auditor Daylight`) Sync & Merge Preview dialog.
 *
 * Shown whenever `EnclaveViewState.pendingMergeCandidates` is non-empty after a
 * `Sync Now` manifest pull or paired `ImportManifest`. Strictly excludes Level 0
 * (`index == 0` / `level == 0`) personas from both sections.
 */
@Composable
fun PersonaMergePreviewDialog(
    availablePersonas: List<Persona>,
    pendingMergeCandidates: List<Persona>,
    isSyncing: Boolean = false,
    onConfirmMerge: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    val scrollState = rememberScrollState()

    // Strictly enforce Level 0 Air-Gap invariant across preview lists.
    val localCandidates = remember(pendingMergeCandidates) {
        pendingMergeCandidates
            .filter { !it.isRootAnchor && it.level > 0 && it.index >= 2L }
            .distinctBy { it.profileId }
            .sortedBy { it.index }
    }
    if (localCandidates.isEmpty()) return

    val candidateIds = remember(localCandidates) {
        localCandidates.map { it.profileId }.toSet()
    }
    val desktopPersonas = remember(availablePersonas, candidateIds) {
        availablePersonas
            .filter { !it.isRootAnchor && it.level > 0 && it.index >= 1L && it.profileId !in candidateIds }
            .sortedBy { it.index }
    }
    val desktopIndices = remember(desktopPersonas) {
        desktopPersonas.map { it.index }.toSet()
    }
    val nextAvailableIndex = remember(desktopPersonas) {
        maxOf((desktopPersonas.maxOfOrNull { it.index } ?: 1L) + 1L, 2L)
    }

    // All un-synced local mobile burners are checked by default.
    var selectedProfileIds by remember(localCandidates) {
        mutableStateOf(localCandidates.map { it.profileId }.toSet())
    }

    // Compute projected slot index for overlapping local burners (next available #max+1, #max+2, ...).
    val projectedIndexByProfileId = remember(localCandidates, desktopIndices, nextAvailableIndex) {
        var cursor = nextAvailableIndex
        buildMap {
            for (candidate in localCandidates) {
                if (candidate.index in desktopIndices) {
                    put(candidate.profileId, cursor)
                    cursor += 1L
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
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
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.MergeType,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Sync & Merge Preview",
                                color = colors.textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Reconcile local burners with iyou_home",
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.well)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close merge preview",
                            tint = colors.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                ) {
                    // Auto-reindexing notice
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.30f))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Overlapping slot indices will automatically receive the next available key index (#${nextAvailableIndex}+) on both devices while keeping their label and @handle.",
                                color = colors.textPrimary,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Section 1: Desktop (iyou_home) Personas
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Computer,
                            contentDescription = null,
                            tint = EmeraldGreen,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "DESKTOP (iyou_home) PERSONAS",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    if (desktopPersonas.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.well,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.border)
                        ) {
                            Text(
                                text = "No desktop personas loaded yet.",
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        desktopPersonas.forEach { persona ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                color = colors.well,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.border)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = persona.label,
                                                color = colors.textPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            persona.handle?.takeIf { it.isNotBlank() }?.let { handle ->
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = if (handle.startsWith("@")) handle else "@$handle",
                                                    color = colors.accent,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(colors.accent.copy(alpha = 0.14f))
                                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = buildString {
                                                append("${persona.tierLabel} • Index #${persona.index}")
                                                persona.nip05?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                                            },
                                            color = colors.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    }
                                    Surface(
                                        color = EmeraldGreen.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = if (persona.index == 1L) "Primary" else "Canonical",
                                            color = EmeraldGreen,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Section 2: Local Mobile Burners to Merge
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Smartphone,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "LOCAL MOBILE BURNERS TO MERGE (${selectedProfileIds.size}/${localCandidates.size})",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    localCandidates.forEach { candidate ->
                        val isChecked = candidate.profileId in selectedProfileIds
                        val projectedIndex = projectedIndexByProfileId[candidate.profileId]
                        val toggleSelection = {
                            selectedProfileIds = if (isChecked) {
                                selectedProfileIds - candidate.profileId
                            } else {
                                selectedProfileIds + candidate.profileId
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.well)
                                .border(
                                    width = 1.dp,
                                    color = if (isChecked) colors.accent else colors.border,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { toggleSelection() }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .semantics {
                                    contentDescription =
                                        "Local burner ${candidate.label}, ${if (isChecked) "selected" else "unselected"}"
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { toggleSelection() },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.accent,
                                    uncheckedColor = colors.textSecondary,
                                    checkmarkColor = Color.White
                                )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = candidate.label,
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    candidate.handle?.takeIf { it.isNotBlank() }?.let { handle ->
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (handle.startsWith("@")) handle else "@$handle",
                                            color = colors.accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.accent.copy(alpha = 0.14f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = buildString {
                                        append("${candidate.tierLabel} • Local Index #${candidate.index}")
                                        candidate.nip05?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                                    },
                                    color = colors.textSecondary,
                                    fontSize = 10.sp
                                )
                                if (projectedIndex != null) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Surface(
                                        color = WarningYellow.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, WarningYellow.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            text = "Slot #${candidate.index} overlaps · auto-assigns #$projectedIndex on sync",
                                            color = WarningYellow,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Actions
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onConfirmMerge(selectedProfileIds) },
                        enabled = !isSyncing && selectedProfileIds.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Merge and sync selected local burners" },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "Merge & Sync Selected",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = { onConfirmMerge(emptySet()) },
                        enabled = !isSyncing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Keep desktop personas only" },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                        border = BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Keep Desktop Only",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
