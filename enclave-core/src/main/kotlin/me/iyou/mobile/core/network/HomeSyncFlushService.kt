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
    val message: String,
    /**
     * Items the relay accepted (`["OK", id, true]`) but `iyou_home` has not
     * yet confirmed via `iyou-sync-delta-ack`. Retained in the outbox (never
     * counted as flushed) so they stay retryable and QR-exportable.
     */
    val awaitingAckCount: Int = 0,
    /**
     * Items `iyou_home` explicitly rejected via an `iyou-sync-delta-ack` with
     * `success == false`. Retained in the outbox.
     */
    val rejectedCount: Int = 0,
    /** Error surfaced by the most recent desktop rejection, if any. */
    val rejectionError: String? = null
)

/**
 * Terminal outcome of publishing one sync-delta event to one relay and
 * awaiting `iyou_home`'s two-phase confirmation.
 */
sealed class SyncDeltaDeliveryOutcome {
    /** `iyou_home` acked with `{success: true}` (verified ack author + `["e", eventId]` tag). */
    object Confirmed : SyncDeltaDeliveryOutcome()

    /** Relay sent `OK true`, but no desktop ack arrived before the timeout. Item must be retained. */
    object AwaitingDesktopAck : SyncDeltaDeliveryOutcome()

    /** Desktop acked with `{success: false, error}`. The item must be retained. */
    data class Rejected(val error: String) : SyncDeltaDeliveryOutcome()

    /** Relay answered `["OK", eventId, false, ...]`; another relay may accept it. */
    data class RelayRejected(val message: String) : SyncDeltaDeliveryOutcome()

    /** Relay unreachable / send, receive, or timeout failure before any `OK true`. */
    object Unreachable : SyncDeltaDeliveryOutcome()
}

/** Verdict parsed from a single `iyou-sync-delta-ack` EVENT frame. */
sealed class SyncDeltaAckVerdict {
    object Confirmed : SyncDeltaAckVerdict()
    data class Rejected(val error: String) : SyncDeltaAckVerdict()
}

/**
 * Transport seam for publishing one signed sync-delta event to one relay and
 * awaiting the desktop ack. Production uses the WebSocket implementation in
 * `DefaultHomeSyncFlushService.sendEventToRelay`; tests inject scripted outcomes.
 */
fun interface SyncDeltaRelaySender {
    suspend fun send(
        eventJson: String,
        relayUrl: String,
        timeoutSeconds: Double,
        itemId: String,
        expectedAckAuthorHex: String
    ): SyncDeltaDeliveryOutcome
}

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
        deviceDerivationIndex: Long = 1,
        targetHomeDid: String = ""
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
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val syncDeltaSender: SyncDeltaRelaySender? = null
) : HomeSyncFlushService {

    private val effectiveSyncDeltaSender: SyncDeltaRelaySender by lazy {
        syncDeltaSender ?: SyncDeltaRelaySender { eventJson, relayUrl, timeoutSeconds, itemId, expectedAckAuthorHex ->
            sendEventToRelay(
                eventJson = eventJson,
                relayUrl = relayUrl,
                timeoutSeconds = timeoutSeconds,
                itemId = itemId,
                expectedAckAuthorHex = expectedAckAuthorHex
            )
        }
    }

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

        // The desktop ack is authored by the shared Level 1 nostr keypair
        // (paired iyou_home holds the same root seed; `derivePersona` index 1
        // exposes its BIP-340 pubkey — the same derivation the manifest pull
        // uses for its author filter). Ack frames from any other author are
        // ignored, as are acks not tagged `["e", <delta event id>]`.
        val expectedAckAuthorHex = try {
            cryptoBridge.derivePersona(seed, 1).nostrPubkeyHex
                ?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
        if (expectedAckAuthorHex == null) {
            return HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = pendingItems.size,
                isOnlineSuccess = false,
                message = "Failed to sync ${pendingItems.size} mutation(s) (ack author derivation failed)"
            )
        }

        var sentCount = 0
        var awaitingAckCount = 0
        var rejectedCount = 0
        var relayRejectedCount = 0
        var unreachableCount = 0
        var lastRejectionError: String? = null
        val retainedContents = mutableListOf<SignedSyncContent>()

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

                // 3. Two-phase delivery: subscribe for the desktop
                //    `iyou-sync-delta-ack` BEFORE publishing, then publish.
                //    The outbox item is deleted ONLY on a verified desktop
                //    ack (`success == true`). Relay `OK true` alone leaves
                //    the item queued as awaiting desktop ack.
                val outcome = deliverSyncDeltaAcrossRelays(
                    eventJson = eventJson,
                    itemId = item.id,
                    expectedAckAuthorHex = expectedAckAuthorHex,
                    relayEndpoints = relayEndpoints,
                    timeoutSeconds = timeoutSeconds
                )
                when (outcome) {
                    is SyncDeltaDeliveryOutcome.Confirmed -> {
                        outboxStore.markItemDelivered(item.id)
                        sentCount += 1
                    }
                    is SyncDeltaDeliveryOutcome.AwaitingDesktopAck -> {
                        // Retained in the outbox: retryable on the next Sync Now
                        // and still exportable via Show Offline Sync QR.
                        awaitingAckCount += 1
                        retainedContents.add(signedContent)
                    }
                    is SyncDeltaDeliveryOutcome.Rejected -> {
                        // Retained in the outbox; surface the desktop error.
                        rejectedCount += 1
                        lastRejectionError = outcome.error
                        retainedContents.add(signedContent)
                    }
                    is SyncDeltaDeliveryOutcome.RelayRejected -> {
                        relayRejectedCount += 1
                        retainedContents.add(signedContent)
                    }
                    is SyncDeltaDeliveryOutcome.Unreachable -> {
                        unreachableCount += 1
                        retainedContents.add(signedContent)
                    }
                }
            } catch (_: Exception) {
                unreachableCount += 1
            }
        }

        val failedCount = rejectedCount + relayRejectedCount + unreachableCount
        val messageParts = mutableListOf<String>()
        if (sentCount > 0) {
            messageParts.add("Synchronized $sentCount delta(s) via Nostr relay.")
        }
        if (awaitingAckCount > 0) {
            messageParts.add("Sent to relay — awaiting iyou_home confirmation (keep desktop unlocked or use Offline Sync QR)")
        }
        if (rejectedCount > 0) {
            messageParts.add(
                "iyou_home rejected $rejectedCount mutation(s): ${lastRejectionError ?: "iyou_home rejected sync delta"}"
            )
        }
        if (relayRejectedCount > 0 || unreachableCount > 0) {
            messageParts.add(
                "Failed to sync ${relayRejectedCount + unreachableCount} mutation(s) (relays unreachable or rejected)"
            )
        }
        val message = if (messageParts.isEmpty()) {
            "Outbox empty, already synchronized."
        } else {
            messageParts.joinToString("; ")
        }
        return HomeSyncFlushResult(
            flushedCount = sentCount,
            remainingCount = failedCount,
            isOnlineSuccess = failedCount == 0 && awaitingAckCount == 0,
            offlinePayloadUri = if (retainedContents.isNotEmpty()) {
                buildOfflineSyncUri(retainedContents.map { it.contentObject }, cleanTarget)
            } else {
                null
            },
            message = message,
            awaitingAckCount = awaitingAckCount,
            rejectedCount = rejectedCount,
            rejectionError = lastRejectionError
        )
    }

    override suspend fun generateOfflineSyncQrPayload(
        seed: SecureSeedBuffer,
        deviceDerivationIndex: Long,
        targetHomeDid: String
    ): String? {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) return null
        val signedContents = pendingItems.map { item ->
            signedPendingSyncItemContent(item, seed, deviceDerivationIndex).contentObject
        }
        return buildOfflineSyncUri(signedContents, targetHomeDid.trim())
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

    private fun buildOfflineSyncUri(contentObjects: List<JsonObject>, targetHomeDid: String = ""): String {
        // Preserve the addressed desktop DID alongside the delta bundle so
        // iyou_home can route/validate the QR import against its own device
        // DID even though the signed items themselves carry no `p` tag.
        val cleanTarget = targetHomeDid.trim()
        val targetSuffix = if (cleanTarget.isEmpty()) {
            ""
        } else {
            "&target=${percentEncodedQueryValue(cleanTarget)}"
        }
        if (contentObjects.isEmpty()) return "iyouhome://sync?delta=$targetSuffix"
        val bundleJson = encodeSortedJson(JsonArray(contentObjects))
        val base64url = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(bundleJson.toByteArray(StandardCharsets.UTF_8))
        return "iyouhome://sync?delta=$base64url$targetSuffix"
    }

    /** Generic (non-delta) broadcast: relay `OK true` is sufficient. */
    private suspend fun deliverEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean {
        for (endpoint in relayEndpoints) {
            val outcome = sendEventToRelay(
                eventJson = eventJson,
                relayUrl = endpoint,
                timeoutSeconds = timeoutSeconds,
                itemId = null,
                expectedAckAuthorHex = null
            )
            if (outcome is SyncDeltaDeliveryOutcome.Confirmed) return true
        }
        return false
    }

    /**
     * Two-phase sync-delta delivery across relays. A desktop verdict
     * (confirmed / rejected) is authoritative and stops the fan-out;
     * awaiting-ack is remembered while remaining relays get a chance to
     * deliver an ack, and outranks transport-level failures.
     */
    private suspend fun deliverSyncDeltaAcrossRelays(
        eventJson: String,
        itemId: String,
        expectedAckAuthorHex: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): SyncDeltaDeliveryOutcome {
        var sawAwaitingAck = false
        var lastRelayRejection: String? = null
        for (endpoint in relayEndpoints) {
            val outcome = effectiveSyncDeltaSender.send(
                eventJson,
                endpoint,
                timeoutSeconds,
                itemId,
                expectedAckAuthorHex
            )
            when (outcome) {
                is SyncDeltaDeliveryOutcome.Confirmed,
                is SyncDeltaDeliveryOutcome.Rejected -> return outcome
                is SyncDeltaDeliveryOutcome.AwaitingDesktopAck -> sawAwaitingAck = true
                is SyncDeltaDeliveryOutcome.RelayRejected -> lastRelayRejection = outcome.message
                is SyncDeltaDeliveryOutcome.Unreachable -> continue
            }
        }
        if (sawAwaitingAck) return SyncDeltaDeliveryOutcome.AwaitingDesktopAck
        lastRelayRejection?.let { return SyncDeltaDeliveryOutcome.RelayRejected(it) }
        return SyncDeltaDeliveryOutcome.Unreachable
    }

    /**
     * Publishes one event to one relay.
     *
     * - Generic mode (`itemId`/`expectedAckAuthorHex` null): returns
     *   `Confirmed` on a strict `["OK", eventId, true]` verdict.
     * - Sync-delta mode (both non-null): sends the ack `REQ` *before* the
     *   `["EVENT", …]` publish so a fast desktop ack can never race past the
     *   subscription, then tracks relay acceptance on `OK true` (an `OK false`
     *   fails immediately), and resolves on the first verified desktop ack.
     *   Timeout with relay acceptance yields `AwaitingDesktopAck`.
     */
    private suspend fun sendEventToRelay(
        eventJson: String,
        relayUrl: String,
        timeoutSeconds: Double,
        itemId: String? = null,
        expectedAckAuthorHex: String? = null
    ): SyncDeltaDeliveryOutcome = withContext(Dispatchers.IO) {
        val eventId = eventIdFromEventJson(eventJson)
        val awaitsDesktopAck = itemId != null && expectedAckAuthorHex != null
        // Without an event id the ack subscription cannot name the delta.
        if (eventId.isNullOrEmpty()) {
            return@withContext SyncDeltaDeliveryOutcome.Unreachable
        }
        val subscriptionId = itemId?.let { syncDeltaAckSubscriptionId(it) }
        val relayAccepted = java.util.concurrent.atomic.AtomicBoolean(false)
        val outcome = CompletableFuture<SyncDeltaDeliveryOutcome>()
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
                    val okVerdict = relayOkVerdict(text, eventId)
                    if (okVerdict != null) {
                        if (!okVerdict) {
                            outcome.complete(
                                SyncDeltaDeliveryOutcome.RelayRejected(
                                    relayOkMessage(text, eventId) ?: "relay rejected sync delta"
                                )
                            )
                        } else if (!awaitsDesktopAck) {
                            outcome.complete(SyncDeltaDeliveryOutcome.Confirmed)
                        } else {
                            relayAccepted.set(true)
                        }
                    } else if (awaitsDesktopAck) {
                        // Both are non-null by the awaitsDesktopAck definition above.
                        when (val ackVerdict = syncDeltaAckVerdict(text, subscriptionId!!, eventId, expectedAckAuthorHex!!)) {
                            is SyncDeltaAckVerdict.Confirmed ->
                                outcome.complete(SyncDeltaDeliveryOutcome.Confirmed)
                            is SyncDeltaAckVerdict.Rejected ->
                                outcome.complete(SyncDeltaDeliveryOutcome.Rejected(ackVerdict.error))
                            null -> Unit // Unverified frame: keep waiting for the ack or deadline.
                        }
                    }
                }
                webSocket.request(1)
                return CompletableFuture.completedFuture(null)
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                outcome.complete(
                    if (relayAccepted.get()) SyncDeltaDeliveryOutcome.AwaitingDesktopAck
                    else SyncDeltaDeliveryOutcome.Unreachable
                )
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): java.util.concurrent.CompletionStage<*> {
                outcome.complete(
                    if (relayAccepted.get()) SyncDeltaDeliveryOutcome.AwaitingDesktopAck
                    else SyncDeltaDeliveryOutcome.Unreachable
                )
                return CompletableFuture.completedFuture(null)
            }
        }

        val webSocket = try {
            val client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis((timeoutSeconds * 1000).toLong().coerceAtLeast(100)))
                .build()
            client.newWebSocketBuilder().buildAsync(URI.create(relayUrl), listener).join()
        } catch (_: Exception) {
            return@withContext SyncDeltaDeliveryOutcome.Unreachable
        }

        try {
            // Phase 0: subscribe for the desktop ack BEFORE publishing.
            if (awaitsDesktopAck) {
                val reqMessage = syncDeltaAckRequestMessage(itemId!!, eventId)
                webSocket.sendText(reqMessage, true).join()
            }
            webSocket.sendText("[\"EVENT\",$eventJson]", true).join()

            val timeoutMs = (timeoutSeconds * 1000).toLong().coerceAtLeast(100)
            try {
                outcome.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (relayAccepted.get()) SyncDeltaDeliveryOutcome.AwaitingDesktopAck
                else SyncDeltaDeliveryOutcome.Unreachable
            } catch (_: Exception) {
                if (relayAccepted.get()) SyncDeltaDeliveryOutcome.AwaitingDesktopAck
                else SyncDeltaDeliveryOutcome.Unreachable
            }
        } catch (_: Exception) {
            if (relayAccepted.get()) SyncDeltaDeliveryOutcome.AwaitingDesktopAck
            else SyncDeltaDeliveryOutcome.Unreachable
        } finally {
            try {
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS)
            } catch (_: Exception) {
            }
        }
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

        /** Subscription id for a delta's ack REQ (embeds the outbox item id). */
        fun syncDeltaAckSubscriptionId(itemId: String): String = "ack_$itemId"

        /**
         * Builds the pre-publish ack subscription message:
         * `["REQ", "ack_<item_id>", {"kinds": [24133], "#t": ["iyou-sync-delta-ack"], "#e": [<event_id>], "limit": 1}]`
         */
        fun syncDeltaAckRequestMessage(itemId: String, eventId: String): String {
            val filter = buildJsonObject {
                put("kinds", JsonArray(listOf(JsonPrimitive(24133))))
                put("#t", JsonArray(listOf(JsonPrimitive("iyou-sync-delta-ack"))))
                put("#e", JsonArray(listOf(JsonPrimitive(eventId))))
                put("limit", JsonPrimitive(1))
            }
            return buildJsonArray {
                add(JsonPrimitive("REQ"))
                add(JsonPrimitive(syncDeltaAckSubscriptionId(itemId)))
                add(filter)
            }.toString()
        }

        /**
         * Extracts the relay's human-readable message from an
         * `["OK", eventId, false, "<message>"]` frame, if present.
         */
        fun relayOkMessage(frameText: String, eventId: String): String? {
            val frame = try {
                Json.parseToJsonElement(frameText.trim()) as? JsonArray
            } catch (_: Exception) {
                return null
            } ?: return null
            if (frame.size < 4) return null
            if ((frame[0] as? JsonPrimitive)?.contentOrNull != "OK") return null
            if ((frame[1] as? JsonPrimitive)?.contentOrNull != eventId) return null
            val message = (frame[3] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            return message?.takeIf { it.isNotEmpty() }
        }

        /**
         * Verifies one `["EVENT", sub_id, ackEvent]` frame as an
         * `iyou-sync-delta-ack` for `eventId`. Returns `null` for any frame that
         * is not a fully verified ack (wrong subscription, kind, author pubkey,
         * `["e", eventId]` tag, `["t", "iyou-sync-delta-ack"]` tag, or content
         * without a boolean `success`) — callers keep waiting.
         */
        fun syncDeltaAckVerdict(
            frameText: String,
            subscriptionId: String,
            eventId: String,
            expectedAuthorHex: String
        ): SyncDeltaAckVerdict? {
            val frame = try {
                Json.parseToJsonElement(frameText.trim()) as? JsonArray
            } catch (_: Exception) {
                return null
            } ?: return null
            if (frame.size < 3) return null
            if ((frame[0] as? JsonPrimitive)?.contentOrNull != "EVENT") return null
            if ((frame[1] as? JsonPrimitive)?.contentOrNull != subscriptionId) return null
            val event = frame[2] as? JsonObject ?: return null
            val kindPrim = event["kind"] as? JsonPrimitive ?: return null
            if (kindPrim.isString || kindPrim.longOrNull != 24133L) return null
            val pubkey = (event["pubkey"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return null
            if (pubkey.trim().lowercase() != expectedAuthorHex.trim().lowercase()) return null
            val tags = event["tags"] as? JsonArray ?: return null
            fun hasTag(name: String, value: String): Boolean = tags.any { row ->
                val cells = (row as? JsonArray) ?: return@any false
                cells.size >= 2 &&
                    (cells[0] as? JsonPrimitive)?.contentOrNull == name &&
                    (cells[1] as? JsonPrimitive)?.contentOrNull == value
            }
            if (!hasTag("e", eventId)) return null
            if (!hasTag("t", "iyou-sync-delta-ack")) return null
            val content = (event["content"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return null
            val contentObject = try {
                Json.parseToJsonElement(content) as? JsonObject
            } catch (_: Exception) {
                return null
            } ?: return null
            val successPrim = contentObject["success"] as? JsonPrimitive ?: return null
            if (successPrim.isString) return null
            val success = successPrim.booleanOrNull ?: return null
            if (success) return SyncDeltaAckVerdict.Confirmed
            val error = (contentObject["error"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull?.trim().orEmpty()
            return SyncDeltaAckVerdict.Rejected(
                if (error.isEmpty()) "iyou_home rejected sync delta" else error
            )
        }

        /**
         * RFC 3986 unreserved-only percent-encoding for query values (a DID's
         * `:` separators become `%3A`; `&`/`=` can never corrupt the parameter split).
         */
        fun percentEncodedQueryValue(value: String): String {
            val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".toSet()
            val out = StringBuilder()
            for (byte in value.toByteArray(StandardCharsets.UTF_8)) {
                val unsigned = byte.toInt() and 0xFF
                val ch = unsigned.toChar()
                if (unsigned < 128 && allowed.contains(ch)) {
                    out.append(ch)
                } else {
                    out.append('%').append("%02X".format(unsigned))
                }
            }
            return out.toString()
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
            val offlineUri = "iyouhome://sync?delta=$encoded&v=1" + targetSuffix(targetHomeDid)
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
        deviceDerivationIndex: Long,
        targetHomeDid: String
    ): String? {
        val pendingItems = outboxStore.listPendingItems()
        if (pendingItems.isEmpty()) return null
        val signed = cryptoBridge.signSyncDelta(
            seed, deviceDerivationIndex, pendingItems.first().id,
            pendingItems.first().payloadJson, pendingItems.first().createdAtEpoch
        )
        val encoded = URLEncoder.encode(signed.payloadJson, StandardCharsets.UTF_8.name())
        return "iyouhome://sync?delta=$encoded&v=1" + targetSuffix(targetHomeDid)
    }

    private fun targetSuffix(targetHomeDid: String): String {
        val cleanTarget = targetHomeDid.trim()
        return if (cleanTarget.isEmpty()) {
            ""
        } else {
            "&target=${DefaultHomeSyncFlushService.percentEncodedQueryValue(cleanTarget)}"
        }
    }

    override suspend fun broadcastEventAcrossRelays(
        eventJson: String,
        relayEndpoints: List<String>,
        timeoutSeconds: Double
    ): Boolean = true
}
