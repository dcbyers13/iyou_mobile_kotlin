package me.iyou.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.iyou.mobile.ui.components.QRCodeView
import me.iyou.mobile.ui.theme.*

/**
 * Platform bridges used by the 2-of-3 Inner Circle recovery UI. The production
 * implementation lives in AppEnvironment; crypto itself stays inside Rust/UniFFI.
 */
interface SocialRecoveryActions {
    suspend fun reauthenticate(): Boolean
    suspend fun level0GuardianDids(): List<String>
    suspend fun issueShards(guardianDids: List<String>): List<String>
    suspend fun reconstruct(shards: List<String>): ByteArray

    object Disabled : SocialRecoveryActions {
        override suspend fun reauthenticate(): Boolean = false
        override suspend fun level0GuardianDids(): List<String> = emptyList()
        override suspend fun issueShards(guardianDids: List<String>): List<String> = emptyList()
        override suspend fun reconstruct(shards: List<String>): ByteArray = ByteArray(0)
    }
}

private fun shardUri(bundle: String): String =
    if (bundle.startsWith("iyourecover://")) bundle else "iyourecover://shard?bundle=$bundle"

private fun bundleFrom(input: String): String =
    input.trim().substringAfter("bundle=", input.trim())

@Composable
fun SocialRecoveryIssueDialog(
    actions: SocialRecoveryActions,
    onDismiss: () -> Unit
) {
    val colors = LocalEnclaveColors.current
    val context = LocalContext.current
    var guardianDids by remember { mutableStateOf<List<String>>(emptyList()) }
    var shards by remember { mutableStateOf<List<String>>(emptyList()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var copiedIndex by remember { mutableStateOf(-1) }

    LaunchedEffect(Unit) {
        guardianDids = actions.level0GuardianDids()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
                .background(colors.canvas),
            color = colors.canvas
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "2-of-3 Inner Circle Recovery",
                        color = colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textPrimary)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "GUARDIAN REQUIREMENT",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.well),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Level 0 Inner Circle contacts: ${guardianDids.size} / 3",
                            color = if (guardianDids.size >= 3) colors.textPrimary else colors.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Recovery requires at least 3 active Inner Circle (Level 0) contacts in contacts.json. Any 2 shards can restore the 32-byte root seed.",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = {
                        isBusy = true
                        errorMessage = null
                        shards = emptyList()
                    },
                    enabled = guardianDids.size >= 3 && !isBusy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Re-authenticate & Issue 3 Guardian Shards", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                // Re-authentication is launched from the guarded effect below so a denied
                // prompt never leaves the UI in a busy state.
                LaunchedEffect(isBusy, guardianDids) {
                    if (!isBusy || guardianDids.size < 3) return@LaunchedEffect
                    val ok = actions.reauthenticate()
                    if (!ok) {
                        errorMessage = "Biometric / PIN re-authentication required to issue shards."
                    } else {
                        val issued = actions.issueShards(guardianDids.take(3))
                        if (issued.size == 3) {
                            shards = issued.map { shardUri(it) }
                        } else {
                            errorMessage = "Failed to generate guardian shards."
                        }
                    }
                    isBusy = false
                }

                errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(err, color = RoseRed, fontSize = 12.sp)
                }

                shards.forEachIndexed { index, uri ->
                    Spacer(modifier = Modifier.height(14.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderDark)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            QRCodeView(content = uri, sizeDp = 180.dp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                "Guardian Shard ${index + 1} of 3",
                                color = TextSlate100,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("iyou Recovery Shard", uri))
                                        copiedIndex = index
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (copiedIndex == index) "Copied!" else "Copy", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, uri)
                                        }
                                        context.startActivity(Intent.createChooser(send, "Share recovery shard"))
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Share", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }
}

@Composable
fun SocialRecoveryRestoreDialog(
    actions: SocialRecoveryActions,
    onRecovered: (ByteArray) -> Unit,
    onDismiss: () -> Unit,
    scannedShard: String? = null,
    onScanShard: () -> Unit = {},
    onShardConsumed: () -> Unit = {}
) {
    val colors = LocalEnclaveColors.current
    var input by remember { mutableStateOf("") }
    var shards by remember { mutableStateOf<List<String>>(emptyList()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    fun addShard(raw: String) {
        val bundle = bundleFrom(raw)
        errorMessage = null
        when {
            bundle.isBlank() -> errorMessage = "Paste or scan a guardian shard first."
            shards.any { bundleFrom(it) == bundle } -> errorMessage = "Shard already added."
            shards.size >= 3 -> errorMessage = "At most 3 shards can be added."
            else -> shards = shards + shardUri(bundle)
        }
    }

    LaunchedEffect(scannedShard) {
        if (!scannedShard.isNullOrBlank()) {
            addShard(scannedShard)
            onShardConsumed()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
                .background(colors.canvas),
            color = colors.canvas
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Recover via Inner Circle (2-of-3 Shards)",
                        color = colors.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textPrimary)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Scan or paste any 2 guardian shards. The 32-byte root seed is reconstructed in Rust and sealed into the Android Keystore.",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("iyourecover://shard?bundle=…") },
                    singleLine = true,
                    enabled = !isBusy
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onScanShard,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.well)
                    ) {
                        Text("Scan", fontSize = 12.sp, color = colors.textPrimary)
                    }
                    Button(
                        onClick = {
                            addShard(input)
                            if (errorMessage == null) input = ""
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Add Shard", fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            isBusy = true
                            errorMessage = null
                        },
                        enabled = shards.size >= 2 && !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                    ) {
                        Text("Recover (${shards.size}/2)", fontSize = 12.sp)
                    }
                }

                shards.forEachIndexed { index, uri ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isBusy) { shards = shards - uri }
                            .background(colors.well, RoundedCornerShape(8.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Shard ${index + 1}: ${bundleFrom(uri).take(18)}…",
                            color = colors.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.Close, contentDescription = "Remove shard", tint = colors.textSecondary)
                    }
                }

                // Reconstruction runs off the composition so a failure never leaves a busy UI.
                LaunchedEffect(isBusy, shards) {
                    if (!isBusy || shards.size < 2) return@LaunchedEffect
                    try {
                        val seed = actions.reconstruct(shards)
                        if (seed.size == 32) {
                            onRecovered(seed)
                        } else {
                            errorMessage = "Reconstructed root seed is invalid."
                            isBusy = false
                        }
                    } catch (e: Exception) {
                        errorMessage = e.message ?: "Failed to reconstruct root seed"
                        isBusy = false
                    }
                }

                errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(err, color = RoseRed, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }
}
