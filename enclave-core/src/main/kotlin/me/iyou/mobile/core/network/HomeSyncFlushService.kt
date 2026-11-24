package me.iyou.mobile.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.crypto.SignedSyncDelta
import me.iyou.mobile.core.storage.HomeSyncOutboxStore
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class HomeSyncFlushResult(
    val flushedCount: Int,
    val remainingCount: Int,
    val isOnlineSuccess: Boolean,
    val offlinePayloadUri: String? = null,
    val message: String
)

interface HomeSyncFlushService {
    suspend fun flushOutbox(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long = 1,
        targetHomeDid: String = "did:key:z6MkDesktopEnclave",
        relayEndpoints: List<String>,
        timeoutSeconds: Double = 4.0
    ): HomeSyncFlushResult

    suspend fun generateOfflineSyncQrPayload(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long = 1
    ): String?

    suspend fun broadcastEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double = 4.0
    ): Boolean
}

class DefaultHomeSyncFlushService(
    private val outboxStore: HomeSyncOutboxStore,
    private val cryptoBridge: DidRustBridge,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) : HomeSyncFlushService {

    override suspend fun flushOutbox(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        targetHomeDid: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): HomeSyncFlushResult {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) {
            return HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Outbox empty, already synchronized."
            )
        }

        // Sign queued PendingSyncItem records via DidRustBridge
        val signedDeltas = mutableListOf<SignedSyncDelta>()
        val relayEvents = mutableListOf<String>()

        for (item in pendingItems) {
            val signed = cryptoBridge.signSyncDelta(seed, deviceDerivationIndex, item.payloadJson)
            signedDeltas.add(signed)

            val signedJson = """{"device_did":"${signed.deviceDid}","payload_json":${json.encodeToString(signed.payloadJson)},"signature_b58":"${signed.signatureB58}"}"""
            val eventJson = cryptoBridge.buildSyncDeltaRelayEvent(
                rootSeed = seed,
                deviceDerivationIndex = deviceDerivationIndex,
                targetHomeDid = targetHomeDid,
                signedDeltaJson = signedJson
            )
            relayEvents.add(eventJson)
        }

        // Attempt online publish to relays with timeout (4 seconds)
        val timeoutMs = (timeoutSeconds * 1000).toLong()
        val published = withTimeoutOrNull(timeoutMs) {
            publishToRelays(relayEndpoints, relayEvents)
        } ?: false

        return if (published) {
            // Clear acknowledged items from outbox store
            for (item in pendingItems) {
                outboxStore.markItemDelivered(item.id)
            }
            HomeSyncFlushResult(
                flushedCount = pendingItems.size,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Synchronized ${pendingItems.size} delta(s) via Nostr relay."
            )
        } else {
            // Relays unreachable or timed out; generate offline sync QR payload
            val offlineUri = buildOfflineSyncUri(signedDeltas)
            HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = pendingItems.size,
                isOnlineSuccess = false,
                offlinePayloadUri = offlineUri,
                message = "Relays unreachable (4s timeout). Offline Sync QR generated."
            )
        }
    }

    override suspend fun generateOfflineSyncQrPayload(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long
    ): String? {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) return null

        val signedDeltas = pendingItems.map { item ->
            cryptoBridge.signSyncDelta(seed, deviceDerivationIndex, item.payloadJson)
        }
        return buildOfflineSyncUri(signedDeltas)
    }

    override suspend fun broadcastEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean {
        val timeoutMs = (timeoutSeconds * 1000).toLong()
        return withTimeoutOrNull(timeoutMs) {
            publishToRelays(relayEndpoints, listOf(eventJson))
        } ?: false
    }

    private fun buildOfflineSyncUri(signedDeltas: List<SignedSyncDelta>): String {
        val payload = json.encodeToString(signedDeltas.map {
            mapOf(
                "device_did" to it.deviceDid,
                "payload_json" to it.payloadJson,
                "signature_b58" to it.signatureB58
            )
        })
        val encoded = URLEncoder.encode(payload, StandardCharsets.UTF_8.name())
        return "iyouhome://sync?delta=$encoded&v=1"
    }

    private suspend fun publishToRelays(relays: List<String>, events: List<String>): Boolean = withContext(Dispatchers.IO) {
        if (relays.isEmpty()) return@withContext false
        for (relay in relays) {
            val httpUrlStr = when {
                relay.startsWith("wss://") -> "https://" + relay.removePrefix("wss://")
                relay.startsWith("ws://") -> "http://" + relay.removePrefix("ws://")
                else -> relay
            }
            try {
                val url = URL(httpUrlStr)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 3000
                    readTimeout = 3000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { os ->
                    os.write(events.first().toByteArray(StandardCharsets.UTF_8))
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    return@withContext true
                }
            } catch (_: Exception) {}
        }
        false
    }
}

class DeterministicMockHomeSyncFlushService(
    var shouldFailOnline: Boolean = false,
    private val outboxStore: HomeSyncOutboxStore,
    private val cryptoBridge: DidRustBridge
) : HomeSyncFlushService {

    override suspend fun flushOutbox(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        targetHomeDid: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): HomeSyncFlushResult {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) {
            return HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Outbox empty, already synchronized."
            )
        }

        val signedDeltas = pendingItems.map {
            cryptoBridge.signSyncDelta(seed, deviceDerivationIndex, it.payloadJson)
        }

        return if (!shouldFailOnline) {
            for (item in pendingItems) {
                outboxStore.markItemDelivered(item.id)
            }
            HomeSyncFlushResult(
                flushedCount = pendingItems.size,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Synchronized ${pendingItems.size} delta(s) via Nostr relay."
            )
        } else {
            val encoded = URLEncoder.encode(signedDeltas.first().payloadJson, StandardCharsets.UTF_8.name())
            val offlineUri = "iyouhome://sync?delta=$encoded&v=1"
            HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = pendingItems.size,
                isOnlineSuccess = false,
                offlinePayloadUri = offlineUri,
                message = "Relays unreachable. Offline Sync QR generated."
            )
        }
    }

    override suspend fun generateOfflineSyncQrPayload(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long
    ): String? {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) return null
        val signed = cryptoBridge.signSyncDelta(seed, deviceDerivationIndex, pendingItems.first().payloadJson)
        val encoded = URLEncoder.encode(signed.payloadJson, StandardCharsets.UTF_8.name())
        return "iyouhome://sync?delta=$encoded&v=1"
    }

    override suspend fun broadcastEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean = true
}
