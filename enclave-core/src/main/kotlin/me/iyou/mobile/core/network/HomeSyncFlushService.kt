package me.iyou.mobile.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.ManifestSyncPayload
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.storage.HomeSyncOutboxStore
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

data class HomeSyncFlushResult(
    val flushedCount: Int,
    val remainingCount: Int,
    val isOnlineSuccess: Boolean,
    val offlinePayloadUri: String? = null,
    val message: String
)

/** Outcome of a relay manifest pull (`kind: 30078` `iyou-home-manifest-sync`). */
sealed class ManifestPullOutcome {
    data class Applied(val payload: ManifestSyncPayload) : ManifestPullOutcome()
    object NoManifest : ManifestPullOutcome()
    data class Failed(val message: String) : ManifestPullOutcome()
}

interface HomeSyncFlushService {
    suspend fun flushOutbox(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long = 1,
        targetHomeDid: String = "did:key:z6MkDesktopEnclave",
        relayEndpoints: List<String>,
        timeoutSeconds: Double = 12.0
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

    /** Pulls the latest decrypted `iyou_home` manifest sync addressed to `deviceDid`. */
    suspend fun pullLatestManifestSync(
        seed: SecureSeedBuffer,
        deviceDid: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double = 12.0
    ): ManifestPullOutcome = ManifestPullOutcome.NoManifest
}

class DefaultHomeSyncFlushService(
    private val outboxStore: HomeSyncOutboxStore,
    private val cryptoBridge: DidRustBridge,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) : HomeSyncFlushService {

    private data class SignedSyncContent(
        val deviceDid: String,
        val contentJson: String,
        val contentObject: JsonObject
    )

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

        // Never mis-address the sync delta `p` tag to this device itself:
        // without a paired home DID the push is skipped cleanly (items stay
        // queued) and a later pull may restore the pairing (see
        // `EnclaveStore.flushHomeSyncOutboxInternal`).
        val cleanTarget = targetHomeDid.trim()
        if (cleanTarget.isEmpty()) {
            return HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = pendingItems.size,
                isOnlineSuccess = false,
                message = "Push skipped: no paired iyou_home device"
            )
        }

        var sentCount = 0
        var failedCount = 0
        val failedContents = mutableListOf<SignedSyncContent>()

        for (item in pendingItems) {
            try {
                // 1. Build iyou_home's exact PendingSyncItem content and sign the
                //    canonical wrapped payload with the device key (index 1).
                val signedContent = signedPendingSyncItemContent(item, seed, deviceDerivationIndex)
                val targetDid = cleanTarget

                // 2. Build Nostr kind: 24133 event tagged
                //    ["t", "iyou-sync-delta"], ["d", device_did], ["p", target_home_did]
                val eventJson = cryptoBridge.buildSyncDeltaRelayEvent(
                    rootSeed = seed,
                    deviceDerivationIndex = deviceDerivationIndex,
                    targetHomeDid = targetDid,
                    signedDeltaJson = signedContent.contentJson
                )

                // 3. Attempt delivery across relays; deletion requires a strict
                //    ["OK", event_id, true, ...] relay acknowledgement.
                val delivered = deliverEventAcrossRelays(eventJson, relayEndpoints, timeoutSeconds)
                if (delivered) {
                    outboxStore.markItemDelivered(item.id)
                    sentCount += 1
                } else {
                    failedCount += 1
                    failedContents.add(signedContent)
                }
            } catch (_: Exception) {
                failedCount += 1
            }
        }

        val message = if (failedCount == 0) {
            "Synchronized $sentCount delta(s) via Nostr relay."
        } else {
            "Failed to sync $failedCount mutation(s) (relays unreachable or rejected)"
        }
        return HomeSyncFlushResult(
            flushedCount = sentCount,
            remainingCount = failedCount,
            isOnlineSuccess = failedCount == 0,
            offlinePayloadUri = if (failedCount > 0 && failedContents.isNotEmpty()) {
                buildOfflineSyncUri(failedContents.map { it.contentObject })
            } else {
                null
            },
            message = message
        )
    }

    override suspend fun generateOfflineSyncQrPayload(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long
    ): String? {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) return null
        val signedContents = pendingItems.map { item ->
            signedPendingSyncItemContent(item, seed, deviceDerivationIndex).contentObject
        }
        return buildOfflineSyncUri(signedContents)
    }

    override suspend fun broadcastEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean = deliverEventAcrossRelays(eventJson, relayEndpoints, timeoutSeconds)

    override suspend fun pullLatestManifestSync(
        seed: SecureSeedBuffer,
        deviceDid: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): ManifestPullOutcome {
        val cleanDeviceDid = deviceDid.trim()
        if (cleanDeviceDid.isEmpty()) {
            return ManifestPullOutcome.Failed("Missing device DID for manifest sync")
        }
        if (!seed.isValid) {
            return ManifestPullOutcome.Failed("Enclave locked; cannot decrypt manifest sync")
        }
        val author = try {
            cryptoBridge.derivePersona(seed, 1).nostrPubkeyHex
                ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        } ?: return ManifestPullOutcome.Failed("Failed to derive device nostr pubkey for manifest sync")

        var lastFailure: String? = null
        for (endpoint in relayEndpoints) {
            when (val outcome = pullManifestFromRelay(endpoint, cleanDeviceDid, author, seed, timeoutSeconds)) {
                is ManifestPullOutcome.Applied -> return outcome
                is ManifestPullOutcome.NoManifest -> return outcome
                is ManifestPullOutcome.Failed -> lastFailure = outcome.message
            }
        }
        return ManifestPullOutcome.Failed(lastFailure ?: "Relays unreachable for manifest sync")
    }

    private suspend fun pullManifestFromRelay(
        relayUrl: String,
        deviceDid: String,
        authorHex: String,
        seed: SecureSeedBuffer,
        timeoutSeconds: Double
    ): ManifestPullOutcome = withContext(Dispatchers.IO) {
        val filter = buildJsonObject {
            put("kinds", JsonArray(listOf(JsonPrimitive(30078))))
            put("authors", JsonArray(listOf(JsonPrimitive(authorHex))))
            put("#d", JsonArray(listOf(JsonPrimitive("iyou-home-manifest-sync:$deviceDid"))))
            put("limit", JsonPrimitive(1))
        }
        val reqMsg = json.encodeToString(buildJsonArray {
            add(JsonPrimitive("REQ"))
            add(JsonPrimitive("manifest_sync"))
            add(filter)
        })

        val receipt = CompletableFuture<ManifestReceipt>()
        val bestCreatedAt = java.util.concurrent.atomic.AtomicLong(-1)
        val bestContent = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val frameBuffer = StringBuilder()
        val listener = object : WebSocket.Listener {
            override fun onOpen(webSocket: WebSocket) {
                webSocket.request(1)
            }

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): java.util.concurrent.CompletionStage<*> {
                frameBuffer.append(data)
                if (last) {
                    val text = frameBuffer.toString()
                    frameBuffer.clear()
                    if (text.contains("\"EOSE\"")) {
                        receipt.complete(ManifestReceipt(bestContent.get(), sawEOSE = true))
                    } else {
                        parseManifestSyncEvent(text)?.let { (createdAt, content) ->
                            if (createdAt >= bestCreatedAt.get()) {
                                bestCreatedAt.set(createdAt)
                                bestContent.set(content)
                            }
                        }
                    }
                }
                webSocket.request(1)
                return CompletableFuture.completedFuture(null)
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                receipt.complete(ManifestReceipt(bestContent.get(), sawEOSE = false))
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): java.util.concurrent.CompletionStage<*> {
                receipt.complete(ManifestReceipt(bestContent.get(), sawEOSE = false))
                return CompletableFuture.completedFuture(null)
            }
        }

        val webSocket = try {
            val client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis((timeoutSeconds * 1000).toLong().coerceAtLeast(100)))
                .build()
            client.newWebSocketBuilder().buildAsync(URI.create(relayUrl), listener).join()
        } catch (_: Exception) {
            return@withContext ManifestPullOutcome.Failed("Relay unreachable for manifest sync")
        }

        val envelopeJson: String? = try {
            webSocket.sendText(reqMsg, true)
            val timeoutMs = (timeoutSeconds * 1000).toLong().coerceAtLeast(100)
            receipt.get(timeoutMs, TimeUnit.MILLISECONDS).content
        } catch (_: TimeoutException) {
            // No EOSE before the deadline: keep any EVENT content already received,
            // otherwise this relay simply never answered.
            bestContent.get()
        } catch (_: Exception) {
            bestContent.get()
        }

        try {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }

        if (envelopeJson == null) {
            // EOSE with no matching event means the relay answered and home simply
            // has no manifest for this device yet; a silent timeout is a failure.
            val sawEOSE = try {
                receipt.isDone && !receipt.isCompletedExceptionally && receipt.get().sawEOSE
            } catch (_: Exception) {
                false
            }
            return@withContext if (sawEOSE) {
                ManifestPullOutcome.NoManifest
            } else {
                ManifestPullOutcome.Failed("Manifest sync timed out")
            }
        }
        try {
            val payload = cryptoBridge.decryptManifestSync(seed, envelopeJson)
            ManifestPullOutcome.Applied(payload)
        } catch (e: EnclaveError) {
            ManifestPullOutcome.Failed("Manifest sync decryption failed: ${e.message}")
        } catch (e: Exception) {
            ManifestPullOutcome.Failed("Manifest sync decryption failed: ${e.message}")
        }
    }

    private data class ManifestReceipt(val content: String?, val sawEOSE: Boolean)

    private fun signedPendingSyncItemContent(
        item: PendingSyncItem,
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long
    ): SignedSyncContent {
        val wrappedPayload = wrappedPayload(item)
        // The signature covers the canonical (sorted-keys, compact) wrapped payload,
        // exactly what iyou_home re-serializes from the parsed content object.
        val payloadJson = encodeSortedJson(wrappedPayload)
        val signed = cryptoBridge.signSyncDelta(
            rootSeed = seed,
            deviceDerivationIndex = deviceDerivationIndex,
            itemId = item.id,
            payloadJson = payloadJson,
            timestamp = item.createdAtEpoch
        )
        val contentObject = buildJsonObject {
            put("item_id", item.id)
            put("type", "sync_delta")
            put("device_did", signed.deviceDid)
            put("item_type", "batch")
            put("payload", wrappedPayload)
            put("signature", signed.signatureB58)
            put("timestamp", item.createdAtEpoch)
        }
        return SignedSyncContent(
            deviceDid = signed.deviceDid,
            contentJson = encodeSortedJson(contentObject),
            contentObject = contentObject
        )
    }

    private fun buildOfflineSyncUri(contentObjects: List<JsonObject>): String {
        if (contentObjects.isEmpty()) return "iyouhome://sync?delta="
        val bundleJson = encodeSortedJson(JsonArray(contentObjects))
        val base64url = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(bundleJson.toByteArray(StandardCharsets.UTF_8))
        return "iyouhome://sync?delta=$base64url"
    }

    private suspend fun deliverEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean {
        for (endpoint in relayEndpoints) {
            if (sendEventToRelay(eventJson, endpoint, timeoutSeconds)) return true
        }
        return false
    }

    private suspend fun sendEventToRelay(
        eventJson: String,
        relayUrl: String,
        timeoutSeconds: Double
    ): Boolean = withContext(Dispatchers.IO) {
        val eventId = eventIdFromEventJson(eventJson)
        val verdict = CompletableFuture<Boolean>()
        val frameBuffer = StringBuilder()
        val listener = object : WebSocket.Listener {
            override fun onOpen(webSocket: WebSocket) {
                webSocket.request(1)
            }

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): java.util.concurrent.CompletionStage<*> {
                frameBuffer.append(data)
                if (last) {
                    val text = frameBuffer.toString()
                    frameBuffer.clear()
                    if (eventId != null) {
                        relayOkVerdict(text, eventId)?.let { verdict.complete(it) }
                    }
                }
                webSocket.request(1)
                return CompletableFuture.completedFuture(null)
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                verdict.complete(false)
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): java.util.concurrent.CompletionStage<*> {
                verdict.complete(false)
                return CompletableFuture.completedFuture(null)
            }
        }

        val webSocket = try {
            val client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis((timeoutSeconds * 1000).toLong().coerceAtLeast(100)))
                .build()
            client.newWebSocketBuilder().buildAsync(URI.create(relayUrl), listener).join()
        } catch (_: Exception) {
            return@withContext false
        }

        val accepted = try {
            webSocket.sendText("[\"EVENT\",$eventJson]", true)
            val timeoutMs = (timeoutSeconds * 1000).toLong().coerceAtLeast(100)
            verdict.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        }

        try {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
        accepted
    }

    companion object {
        /**
         * Strict `["OK", event_id, true, ...]` verdict: returns `true`/`false` only for an
         * `OK` frame naming `eventId` with a boolean third element; `null` for any other
         * frame (keep waiting — never delete outbox items on unacknowledged frames).
         */
        fun relayOkVerdict(frameText: String, eventId: String): Boolean? {
            val frame = try {
                Json.parseToJsonElement(frameText.trim()) as? JsonArray
            } catch (_: Exception) {
                return null
            } ?: return null
            if (frame.size < 3) return null
            if ((frame[0] as? JsonPrimitive)?.contentOrNull != "OK") return null
            if ((frame[1] as? JsonPrimitive)?.contentOrNull != eventId) return null
            val accepted = frame[2] as? JsonPrimitive ?: return null
            if (accepted.isString) return null // `"true"` (string) is not a boolean verdict
            return accepted.booleanOrNull
        }

        /** Parses a `["EVENT", sub_id, event]` frame into (created_at, content) for kind 30078. */
        fun parseManifestSyncEvent(frameText: String): Pair<Long, String>? {
            val frame = try {
                Json.parseToJsonElement(frameText.trim()) as? JsonArray
            } catch (_: Exception) {
                return null
            } ?: return null
            if (frame.size < 3) return null
            if ((frame[0] as? JsonPrimitive)?.contentOrNull != "EVENT") return null
            val event = frame[2] as? JsonObject ?: return null
            if ((event["kind"] as? JsonPrimitive)?.longOrNull != 30078L) return null
            val content = (event["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return null
            val createdAt = (event["created_at"] as? JsonPrimitive)?.longOrNull ?: 0L
            return createdAt to content
        }

        /** Extracts the Nostr event id from a serialized event, if present. */
        fun eventIdFromEventJson(eventJson: String): String? {
            val event = try {
                Json.parseToJsonElement(eventJson.trim()) as? JsonObject
            } catch (_: Exception) {
                return null
            }
            return (event?.get("id") as? JsonPrimitive)?.contentOrNull
        }

        /** Wraps a flat outbox payload into iyou_home's `payload` object shape. */
        fun wrappedPayload(item: PendingSyncItem): JsonElement {
            val parsed = try {
                Json.parseToJsonElement(item.payloadJson)
            } catch (_: Exception) {
                null
            }
            val flat = parsed as? JsonObject
            if (flat != null && (flat.containsKey("personas") || flat.containsKey("contacts"))) {
                return flat
            }
            val flatObject = flat ?: JsonObject(emptyMap())
            return when (item.kind) {
                SyncItemKind.PERSONA_UPDATE -> buildJsonObject {
                    put("personas", JsonArray(listOf(flatObject)))
                    put("contacts", JsonArray(emptyList()))
                }
                SyncItemKind.CONTACT_UPSERT, SyncItemKind.CONTACT_DELETE -> buildJsonObject {
                    put("personas", JsonArray(emptyList()))
                    put("contacts", JsonArray(listOf(flatObject)))
                }
                else -> flatObject
            }
        }

        /** Recursively sorts object keys so signed payloads are canonical/sorted-keys. */
        fun sortJsonElement(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(
                element.entries.sortedBy { it.key }.associate { it.key to sortJsonElement(it.value) }
            )
            is JsonArray -> JsonArray(element.map { sortJsonElement(it) })
            else -> element
        }

        fun encodeSortedJson(element: JsonElement): String =
            Json.encodeToString(sortJsonElement(element))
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

        // Mock parity with the live service: never address a delta to self.
        if (targetHomeDid.isBlank()) {
            return HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = pendingItems.size,
                isOnlineSuccess = false,
                message = "Push skipped: no paired iyou_home device"
            )
        }

        val signedDeltas = pendingItems.map {
            cryptoBridge.signSyncDelta(seed, deviceDerivationIndex, it.id, it.payloadJson, it.createdAtEpoch)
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
        val signed = cryptoBridge.signSyncDelta(
            seed, deviceDerivationIndex, pendingItems.first().id,
            pendingItems.first().payloadJson, pendingItems.first().createdAtEpoch
        )
        val encoded = URLEncoder.encode(signed.payloadJson, StandardCharsets.UTF_8.name())
        return "iyouhome://sync?delta=$encoded&v=1"
    }

    override suspend fun broadcastEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean = true
}
